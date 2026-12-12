package com.bista.cinema

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.core.content.ContextCompat
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Hardware 10-bit HEVC Cinema Recorder (up to 160 Mbps on POCO F7 c2.qti.hevc.encoder(.hdr))
 * with Stereo 48kHz 320kbps AAC audio and seamless 15-second Pre-Record Time-Machine ring buffer.
 */
class BistaCinemaRecorder(
    private val context: Context,
    private val onAudioDb: (Float) -> Unit = {},
    private val onError: (String) -> Unit = {}
) {
    companion object {
        private const val TAG = "BistaCinemaRecorder"
        private const val AUDIO_SAMPLE_RATE = 48_000
        private const val AUDIO_CHANNELS = 2
        private const val AUDIO_BITRATE = 320_000
    }

    enum class State { IDLE, PRE_RECORD_ARMED, RECORDING }

    data class SessionHandle(
        val inputSurface: Surface,
        val codecName: String,
        val is10Bit: Boolean
    )

    data class FinalizedClip(
        val uri: Uri?,
        val displayName: String,
        val framesWritten: Long,
        val durationMs: Long
    )

    @Volatile var state: State = State.IDLE
        private set

    private val running = AtomicBoolean(false)
    private val muxLock = Any()

    private var videoCodec: MediaCodec? = null
    private var videoInputSurface: Surface? = null
    private var videoOutputFormat: MediaFormat? = null
    private var videoTrackIndex = -1
    private var activeCodecName = ""
    private var active10Bit = false

    private var audioCodec: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var audioOutputFormat: MediaFormat? = null
    private var audioTrackIndex = -1
    private var audioEnabledActual = false

    private var muxer: MediaMuxer? = null
    private var muxerStarted = false
    private var pendingUri: Uri? = null
    private var pendingPfd: ParcelFileDescriptor? = null
    private var pendingDisplayName: String = ""
    private var pendingOrientationHint: Int = 0

    private val ringBuffer = BistaPreRecordRingBuffer()

    private var basePtsUs = -1L
    private var lastVideoPtsUs = -1L
    private var lastAudioPtsUs = -1L
    private val framesWritten = AtomicLong(0L)
    private val recordStartRealtimeMs = AtomicLong(0L)

    private var videoDrainThread: Thread? = null
    private var audioThread: Thread? = null

    fun preRecordBufferedSec(): Float =
        if (state == State.PRE_RECORD_ARMED) ringBuffer.bufferedDurationSec() else 0f

    fun recordedFramesCount(): Long = framesWritten.get()

    fun recordingElapsedMs(): Long =
        if (state == State.RECORDING && recordStartRealtimeMs.get() > 0L) {
            (SystemClock.elapsedRealtime() - recordStartRealtimeMs.get()).coerceAtLeast(0L)
        } else 0L

    /**
     * Starts encoder pipeline in PRE_RECORD_ARMED mode (no disk writes yet, buffers last 15s in RAM).
     */
    fun armPreRecord(config: CinemaConfig): SessionHandle? {
        if (state != State.IDLE) return null
        return startPipeline(config, initialState = State.PRE_RECORD_ARMED, orientationHintDeg = 0)
    }

    /**
     * Starts recording to Movies/BISTA/. If PRE_RECORD_ARMED, flushes the buffered 15s window
     * from its oldest IDR keyframe seamlessly into the MP4 before continuing live capture.
     */
    fun startRecording(config: CinemaConfig, orientationHintDeg: Int): SessionHandle? {
        if (state == State.RECORDING) {
            val surf = videoInputSurface ?: return null
            return SessionHandle(surf, activeCodecName, active10Bit)
        }
        if (state == State.PRE_RECORD_ARMED) {
            synchronized(muxLock) {
                val created = createOutputMuxer(config, orientationHintDeg)
                if (!created) {
                    onError("Failed to create MediaStore MP4 file")
                    return null
                }
                framesWritten.set(0L)
                basePtsUs = -1L
                lastVideoPtsUs = -1L
                lastAudioPtsUs = -1L
                recordStartRealtimeMs.set(SystemClock.elapsedRealtime())
                state = State.RECORDING
                tryStartMuxerAndFlushPreRecordLocked()
            }
            val surf = videoInputSurface ?: return null
            return SessionHandle(surf, activeCodecName, active10Bit)
        }
        return startPipeline(config, initialState = State.RECORDING, orientationHintDeg = orientationHintDeg)
    }

    /**
     * Stops recording and finalizes the MP4 in MediaStore. If keepPreRecordArmed is true,
     * returns seamlessly to PRE_RECORD_ARMED (Wait: for cleanest MediaMuxer & IDR state,
     * we stop cleanly and caller may re-arm if desired).
     */
    fun stopAll(): FinalizedClip? {
        val wasRecording = (state == State.RECORDING)
        val elapsed = recordingElapsedMs()
        val written = framesWritten.get()

        running.set(false)
        state = State.IDLE

        try { videoCodec?.signalEndOfInputStream() } catch (_: Throwable) {}

        try { videoDrainThread?.join(1500) } catch (_: Throwable) {}
        try { audioThread?.join(1000) } catch (_: Throwable) {}
        videoDrainThread = null
        audioThread = null

        try { audioRecord?.stop() } catch (_: Throwable) {}
        try { audioRecord?.release() } catch (_: Throwable) {}
        audioRecord = null

        try { audioCodec?.stop() } catch (_: Throwable) {}
        try { audioCodec?.release() } catch (_: Throwable) {}
        audioCodec = null

        try { videoCodec?.stop() } catch (_: Throwable) {}
        try { videoCodec?.release() } catch (_: Throwable) {}
        videoCodec = null

        try { videoInputSurface?.release() } catch (_: Throwable) {}
        videoInputSurface = null

        ringBuffer.clear()

        var finalized: FinalizedClip? = null
        synchronized(muxLock) {
            val uri = pendingUri
            val name = pendingDisplayName
            val pfd = pendingPfd
            val m = muxer
            val started = muxerStarted

            muxer = null
            muxerStarted = false
            pendingUri = null
            pendingPfd = null
            videoTrackIndex = -1
            audioTrackIndex = -1
            videoOutputFormat = null
            audioOutputFormat = null

            var muxOk = false
            if (m != null) {
                try {
                    if (started) m.stop()
                    muxOk = started && written > 0L
                } catch (e: Exception) {
                    Log.e(TAG, "MediaMuxer stop error: ${e.message}")
                } finally {
                    try { m.release() } catch (_: Throwable) {}
                }
            }
            try { pfd?.close() } catch (_: Throwable) {}

            if (uri != null) {
                if (muxOk) {
                    val doneCv = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    try { context.contentResolver.update(uri, doneCv, null, null) } catch (_: Throwable) {}
                    finalized = FinalizedClip(uri, name, written, elapsed)
                } else {
                    try { context.contentResolver.delete(uri, null, null) } catch (_: Throwable) {}
                }
            }
        }
        return if (wasRecording) finalized else null
    }

    private fun startPipeline(
        config: CinemaConfig,
        initialState: State,
        orientationHintDeg: Int
    ): SessionHandle? {
        val mode = config.mode
        val want10Bit = config.colorMode.prefer10Bit && !mode.isHighSpeedSession
        val bitrateBps = config.bitrateMbps.coerceIn(20, 160) * 1_000_000

        val configured = configureVideoCodec(
            width = mode.outWidth,
            height = mode.outHeight,
            fps = mode.targetFps,
            bitrateBps = bitrateBps,
            colorMode = config.colorMode,
            prefer10Bit = want10Bit
        )
        if (configured == null) {
            onError("Failed to configure HEVC hardware encoder")
            return null
        }
        val (codec, codecName, is10Bit) = configured
        videoCodec = codec
        activeCodecName = codecName
        active10Bit = is10Bit

        val surface = try {
            codec.createInputSurface()
        } catch (e: Exception) {
            onError("createInputSurface failed: ${e.message}")
            try { codec.release() } catch (_: Throwable) {}
            videoCodec = null
            return null
        }
        videoInputSurface = surface

        // Audio setup (skip gracefully in HFR 120/240fps slow-mo or if permission missing)
        val hasMicPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        audioEnabledActual = config.audioEnabled && hasMicPerm && !mode.isHighSpeedSession
        if (audioEnabledActual) {
            if (!setupAudioPipeline()) {
                audioEnabledActual = false
            }
        }

        if (initialState == State.RECORDING) {
            synchronized(muxLock) {
                if (!createOutputMuxer(config, orientationHintDeg)) {
                    stopAll()
                    onError("Failed to allocate MediaStore output MP4")
                    return null
                }
            }
        }

        framesWritten.set(0L)
        basePtsUs = -1L
        lastVideoPtsUs = -1L
        lastAudioPtsUs = -1L
        ringBuffer.clear()
        recordStartRealtimeMs.set(if (initialState == State.RECORDING) SystemClock.elapsedRealtime() else 0L)
        state = initialState
        running.set(true)

        try {
            codec.start()
        } catch (e: Exception) {
            onError("Video MediaCodec.start failed: ${e.message}")
            stopAll()
            return null
        }

        videoDrainThread = Thread({ drainVideoLoop() }, "BistaVideoDrain").apply { start() }
        if (audioEnabledActual) {
            audioThread = Thread({ captureAndEncodeAudioLoop() }, "BistaAudioEncode").apply { start() }
        }

        Log.i(TAG, "Recorder started [$initialState]: $codecName ${mode.outWidth}x${mode.outHeight}@${mode.targetFps} ${config.bitrateMbps}Mbps 10bit=$is10Bit audio=$audioEnabledActual")
        return SessionHandle(surface, codecName, is10Bit)
    }

    private fun configureVideoCodec(
        width: Int,
        height: Int,
        fps: Int,
        bitrateBps: Int,
        colorMode: ColorScienceMode,
        prefer10Bit: Boolean
    ): Triple<MediaCodec, String, Boolean>? {
        val candidates = buildList {
            if (prefer10Bit && fps <= 60) {
                add(Triple("c2.qti.hevc.encoder.hdr", MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10, true))
            }
            if (prefer10Bit) {
                add(Triple("c2.qti.hevc.encoder", MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10, true))
            }
            add(Triple("c2.qti.hevc.encoder", MediaCodecInfo.CodecProfileLevel.HEVCProfileMain, false))
            add(Triple("", MediaCodecInfo.CodecProfileLevel.HEVCProfileMain, false))
        }

        val availableNames = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder }
            .map { it.name }
            .toSet()

        for ((name, profile, is10Bit) in candidates) {
            if (name.isNotEmpty() && name !in availableNames) continue
            var codec: MediaCodec? = null
            try {
                codec = if (name.isNotEmpty()) {
                    MediaCodec.createByCodecName(name)
                } else {
                    MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC)
                }
                val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1) // 1s GOP for crisp Pre-Record & seeking
                    setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                    setInteger(MediaFormat.KEY_PROFILE, profile)
                    setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
                    setInteger(MediaFormat.KEY_PRIORITY, 0) // real-time priority
                    if (colorMode == ColorScienceMode.HLG10 && is10Bit) {
                        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020)
                        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_HLG)
                        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    } else {
                        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_FULL)
                    }
                }
                codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                return Triple(codec, codec.name, is10Bit)
            } catch (e: Exception) {
                Log.w(TAG, "Encoder candidate '$name' (10bit=$is10Bit) rejected: ${e.message}")
                try { codec?.release() } catch (_: Throwable) {}
            }
        }
        return null
    }

    private fun setupAudioPipeline(): Boolean {
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(8192)

            val rec = try {
                AudioRecord(
                    MediaRecorder.AudioSource.CAMCORDER,
                    AUDIO_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 4
                )
            } catch (_: SecurityException) {
                return false
            }
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return false
            }

            val aac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, AUDIO_SAMPLE_RATE, AUDIO_CHANNELS).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 2)
            }
            aac.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aac.start()

            audioRecord = rec
            audioCodec = aac
            true
        } catch (e: Exception) {
            Log.w(TAG, "Audio setup fallback to video-only: ${e.message}")
            try { audioRecord?.release() } catch (_: Throwable) {}
            try { audioCodec?.release() } catch (_: Throwable) {}
            audioRecord = null
            audioCodec = null
            false
        }
    }

    private fun createOutputMuxer(config: CinemaConfig, orientationHintDeg: Int): Boolean {
        return try {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val tag = "${config.mode.shortLabel.replace(" ", "")}_${config.colorMode.label.replace(".", "")}_${config.lens.cameraId}"
            val displayName = "BISTA_${tag}_$ts.mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/BISTA")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return false
            val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
                ?: run {
                    context.contentResolver.delete(uri, null, null)
                    return false
                }
            val m = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            m.setOrientationHint(((orientationHintDeg % 360) + 360) % 360)

            pendingUri = uri
            pendingPfd = pfd
            pendingDisplayName = displayName
            pendingOrientationHint = orientationHintDeg
            muxer = m
            muxerStarted = false
            videoTrackIndex = -1
            audioTrackIndex = -1
            true
        } catch (e: Exception) {
            Log.e(TAG, "createOutputMuxer failed: ${e.message}")
            false
        }
    }

    private fun tryStartMuxerAndFlushPreRecordLocked() {
        val m = muxer ?: return
        if (muxerStarted) return
        val vFmt = videoOutputFormat ?: return
        if (audioEnabledActual && audioOutputFormat == null) return

        videoTrackIndex = m.addTrack(vFmt)
        if (audioEnabledActual && audioOutputFormat != null) {
            audioTrackIndex = m.addTrack(audioOutputFormat!!)
        }
        m.start()
        muxerStarted = true

        // Flush Pre-Record Time-Machine window if buffered!
        val drained = ringBuffer.drainFromOldestKeyFrame()
        if (drained.videoPackets.isNotEmpty()) {
            basePtsUs = drained.startPtsUs
            val info = MediaCodec.BufferInfo()
            for (pkt in drained.videoPackets) {
                val relPts = (pkt.ptsUs - basePtsUs).coerceAtLeast(lastVideoPtsUs + 1L)
                lastVideoPtsUs = relPts
                info.set(0, pkt.data.size, relPts, pkt.flags)
                m.writeSampleData(videoTrackIndex, ByteBuffer.wrap(pkt.data), info)
                framesWritten.incrementAndGet()
            }
            if (audioTrackIndex >= 0) {
                for (pkt in drained.audioPackets) {
                    val relPts = (pkt.ptsUs - basePtsUs).coerceAtLeast(lastAudioPtsUs + 1L)
                    lastAudioPtsUs = relPts
                    info.set(0, pkt.data.size, relPts, pkt.flags)
                    m.writeSampleData(audioTrackIndex, ByteBuffer.wrap(pkt.data), info)
                }
            }
            Log.i(TAG, "Flushed Pre-Record Time-Machine: ${drained.videoPackets.size} video + ${drained.audioPackets.size} audio packets")
        }
    }

    private fun drainVideoLoop() {
        val codec = videoCodec ?: return
        val info = MediaCodec.BufferInfo()
        while (running.get() || state == State.RECORDING) {
            val idx = try {
                codec.dequeueOutputBuffer(info, 12_000L)
            } catch (_: Throwable) {
                break
            }
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!running.get()) break
                }
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxLock) {
                        videoOutputFormat = codec.outputFormat
                        if (state == State.RECORDING) {
                            tryStartMuxerAndFlushPreRecordLocked()
                        }
                    }
                }
                idx >= 0 -> {
                    try {
                        val outBuf = codec.getOutputBuffer(idx)
                        val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (outBuf != null && info.size > 0 && !isConfig) {
                            synchronized(muxLock) {
                                if (state == State.PRE_RECORD_ARMED) {
                                    ringBuffer.pushVideo(outBuf, info)
                                } else if (state == State.RECORDING) {
                                    if (!muxerStarted) {
                                        tryStartMuxerAndFlushPreRecordLocked()
                                    }
                                    if (muxerStarted && videoTrackIndex >= 0) {
                                        if (basePtsUs < 0L) basePtsUs = info.presentationTimeUs
                                        val relPts = (info.presentationTimeUs - basePtsUs)
                                            .coerceAtLeast(lastVideoPtsUs + 1L)
                                        lastVideoPtsUs = relPts
                                        val outInfo = MediaCodec.BufferInfo().apply {
                                            set(info.offset, info.size, relPts, info.flags)
                                        }
                                        outBuf.position(info.offset)
                                        outBuf.limit(info.offset + info.size)
                                        muxer?.writeSampleData(videoTrackIndex, outBuf, outInfo)
                                        framesWritten.incrementAndGet()
                                    }
                                }
                            }
                        }
                    } finally {
                        try { codec.releaseOutputBuffer(idx, false) } catch (_: Throwable) {}
                    }
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }
    }

    private fun captureAndEncodeAudioLoop() {
        val rec = audioRecord ?: return
        val codec = audioCodec ?: return
        val pcmChunk = ByteArray(4096)
        val info = MediaCodec.BufferInfo()

        try {
            rec.startRecording()
        } catch (e: Exception) {
            Log.e(TAG, "AudioRecord.startRecording failed: ${e.message}")
            return
        }

        while (running.get()) {
            val read = rec.read(pcmChunk, 0, pcmChunk.size)
            if (read > 0) {
                // Compute RMS dBFS for live Audio VU meter
                var sumSq = 0.0
                val samples = read / 2
                var i = 0
                while (i + 1 < read) {
                    val sample = ((pcmChunk[i + 1].toInt() shl 8) or (pcmChunk[i].toInt() and 0xFF)).toDouble() / 32768.0
                    sumSq += sample * sample
                    i += 2
                }
                val rms = if (samples > 0) sqrt(sumSq / samples) else 1e-6
                val db = (20.0 * log10(rms.coerceAtLeast(1e-4))).toFloat().coerceIn(-60f, 0f)
                onAudioDb(db)

                // Match Camera2 CLOCK_BOOTTIME domain via elapsedRealtimeNanos()!
                val ptsUs = SystemClock.elapsedRealtimeNanos() / 1000L
                val inIdx = try { codec.dequeueInputBuffer(10_000L) } catch (_: Throwable) { -1 }
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)
                    inBuf?.clear()
                    inBuf?.put(pcmChunk, 0, read)
                    codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                }
            }

            // Drain encoded AAC packets
            while (true) {
                val outIdx = try { codec.dequeueOutputBuffer(info, 0L) } catch (_: Throwable) { -1 }
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        synchronized(muxLock) {
                            audioOutputFormat = codec.outputFormat
                            if (state == State.RECORDING) {
                                tryStartMuxerAndFlushPreRecordLocked()
                            }
                        }
                    }
                    outIdx >= 0 -> {
                        try {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (outBuf != null && info.size > 0 && !isConfig) {
                                synchronized(muxLock) {
                                    if (state == State.PRE_RECORD_ARMED) {
                                        ringBuffer.pushAudio(outBuf, info)
                                    } else if (state == State.RECORDING && muxerStarted && audioTrackIndex >= 0 && basePtsUs >= 0L) {
                                        val relPts = (info.presentationTimeUs - basePtsUs)
                                            .coerceAtLeast(lastAudioPtsUs + 1L)
                                        lastAudioPtsUs = relPts
                                        val outInfo = MediaCodec.BufferInfo().apply {
                                            set(info.offset, info.size, relPts, info.flags)
                                        }
                                        outBuf.position(info.offset)
                                        outBuf.limit(info.offset + info.size)
                                        muxer?.writeSampleData(audioTrackIndex, outBuf, outInfo)
                                    }
                                }
                            }
                        } finally {
                            try { codec.releaseOutputBuffer(outIdx, false) } catch (_: Throwable) {}
                        }
                    }
                    else -> break
                }
            }
        }
    }
}
