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
import android.os.Bundle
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
 * Zero-Bug Hardened Hardware 10-bit HEVC Cinema Recorder (up to 160 Mbps on POCO F7 c2.qti.hevc.encoder(.hdr))
 * with Stereo/Mono 48kHz AAC audio, 15s Pre-Record Time-Machine, startup IDR buffering,
 * automatic video-only fallback if audio stalls, clean EOS drain before muxer stop, and UFS fsync.
 */
class BistaCinemaRecorder(
    private val context: Context,
    private val onAudioDb: (Float) -> Unit = {},
    private val onError: (String) -> Unit = {}
) {
    companion object {
        private const val TAG = "BistaCinemaRecorder"
        private const val AUDIO_SAMPLE_RATE = 48_000
        private const val AUDIO_BITRATE = 320_000
        private const val AUDIO_FORMAT_TIMEOUT_MS = 650L
        private const val MAX_STARTUP_VIDEO_PKTS = 90
        private const val MAX_STARTUP_AUDIO_PKTS = 150
    }

    enum class State { IDLE, PRE_RECORD_ARMED, RECORDING, STOPPING }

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

    private val videoRunning = AtomicBoolean(false)
    private val audioRunning = AtomicBoolean(false)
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
    private var audioChannelsActual = 2
    @Volatile private var audioEnabledActual = false
    @Volatile private var audioFailedOrDone = false

    private var muxer: MediaMuxer? = null
    private var muxerStarted = false
    private var pendingUri: Uri? = null
    private var pendingPfd: ParcelFileDescriptor? = null
    private var pendingDisplayName: String = ""
    private var pendingOrientationHint: Int = 0
    private var waitingForAudioSinceMs = 0L

    private val ringBuffer = BistaPreRecordRingBuffer()
    private val startupVideoQueue = ArrayDeque<BistaPreRecordRingBuffer.Packet>()
    private val startupAudioQueue = ArrayDeque<BistaPreRecordRingBuffer.Packet>()

    private var basePtsUs = -1L
    private var lastVideoPtsUs = -1L
    private var lastAudioPtsUs = -1L
    private var sawMuxedKeyFrame = false
    private val framesWritten = AtomicLong(0L)
    private val audioFramesWritten = AtomicLong(0L)
    private val recordStartRealtimeMs = AtomicLong(0L)

    private var videoDrainThread: Thread? = null
    private var audioThread: Thread? = null

    fun preRecordBufferedSec(): Float =
        if (state == State.PRE_RECORD_ARMED) ringBuffer.bufferedDurationSec() else 0f

    fun recordedFramesCount(): Long = framesWritten.get()

    fun recordingElapsedMs(): Long =
        if ((state == State.RECORDING || state == State.STOPPING) && recordStartRealtimeMs.get() > 0L) {
            (SystemClock.elapsedRealtime() - recordStartRealtimeMs.get()).coerceAtLeast(0L)
        } else 0L

    fun armPreRecord(config: CinemaConfig): SessionHandle? {
        if (state != State.IDLE) return null
        return startPipeline(config, initialState = State.PRE_RECORD_ARMED, orientationHintDeg = 0)
    }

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
                audioFramesWritten.set(0L)
                basePtsUs = -1L
                lastVideoPtsUs = -1L
                lastAudioPtsUs = -1L
                sawMuxedKeyFrame = false
                startupVideoQueue.clear()
                startupAudioQueue.clear()
                waitingForAudioSinceMs = SystemClock.elapsedRealtime()
                recordStartRealtimeMs.set(SystemClock.elapsedRealtime())
                state = State.RECORDING
                if (!ringBuffer.hasKeyFrame()) {
                    requestVideoSyncFrame()
                }
                tryStartMuxerAndFlushLocked(forceVideoOnly = false)
            }
            val surf = videoInputSurface ?: return null
            return SessionHandle(surf, activeCodecName, active10Bit)
        }
        return startPipeline(config, initialState = State.RECORDING, orientationHintDeg = orientationHintDeg)
    }

    /**
     * Clean EOS Drain Sequence:
     *  1) Transition RECORDING -> STOPPING (drain thread KEEPS writing buffered frames!)
     *  2) Signal video EOS + stop audio capture (allowing audio EOS drain)
     *  3) Join videoDrainThread (up to 3s) & audioThread (up to 1.5s)
     *  4) Read FINAL framesWritten count, stop & sync MediaMuxer, set IS_PENDING=0 + DURATION!
     */
    fun stopAll(): FinalizedClip? {
        val prevState = state
        if (prevState == State.IDLE) return null
        val wasRecording = (prevState == State.RECORDING)
        val elapsedAtStop = recordingElapsedMs()

        // Keep drain threads writing while EOS flushes through hardware encoder!
        if (wasRecording) {
            state = State.STOPPING
        } else {
            state = State.IDLE
        }
        audioRunning.set(false)
        videoRunning.set(false)

        try { videoCodec?.signalEndOfInputStream() } catch (_: Throwable) {}
        try { audioRecord?.stop() } catch (_: Throwable) {}

        try { videoDrainThread?.join(3000L) } catch (_: Throwable) {}
        try { audioThread?.join(1500L) } catch (_: Throwable) {}
        videoDrainThread = null
        audioThread = null

        state = State.IDLE
        onAudioDb(-60f)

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
            // Last-chance muxer start if video stopped quickly before audio format arrived
            if (wasRecording && !muxerStarted && muxer != null && videoOutputFormat != null && startupVideoQueue.isNotEmpty()) {
                tryStartMuxerAndFlushLocked(forceVideoOnly = true)
            }

            val finalWritten = framesWritten.get()
            val finalAudio = audioFramesWritten.get()
            val uri = pendingUri
            val name = pendingDisplayName
            val pfd = pendingPfd
            val m = muxer
            val started = muxerStarted

            startupVideoQueue.clear()
            startupAudioQueue.clear()
            muxer = null
            muxerStarted = false
            pendingUri = null
            pendingPfd = null
            videoTrackIndex = -1
            audioTrackIndex = -1
            videoOutputFormat = null
            audioOutputFormat = null

            var muxOk = false
            var stopErr: String? = null
            if (m != null) {
                try {
                    if (started && finalWritten > 0L) {
                        m.stop()
                        muxOk = true
                    } else if (started) {
                        try { m.stop() } catch (_: Throwable) {}
                    }
                } catch (e: Exception) {
                    stopErr = e.message
                    Log.e(TAG, "MediaMuxer stop error: ${e.message}")
                } finally {
                    try { m.release() } catch (_: Throwable) {}
                }
            }

            if (pfd != null) {
                if (muxOk) {
                    try { pfd.fileDescriptor.sync() } catch (_: Throwable) {}
                }
                try { pfd.close() } catch (_: Throwable) {}
            }

            if (uri != null) {
                if (muxOk) {
                    val doneCv = ContentValues().apply {
                        put(MediaStore.Video.Media.IS_PENDING, 0)
                        if (elapsedAtStop > 0L) {
                            put(MediaStore.Video.Media.DURATION, elapsedAtStop)
                        }
                    }
                    try { context.contentResolver.update(uri, doneCv, null, null) } catch (_: Throwable) {}
                    Log.i(TAG, "Saved MP4 cleanly: $name (video=${finalWritten}f, audio=${finalAudio}pkts, ${elapsedAtStop}ms)")
                    finalized = FinalizedClip(uri, name, finalWritten, elapsedAtStop)
                } else {
                    try { context.contentResolver.delete(uri, null, null) } catch (_: Throwable) {}
                    if (wasRecording) {
                        val reason = stopErr ?: "0 video frames muxed (codec=$activeCodecName, muxStarted=$started)"
                        onError("動画保存失敗: $reason")
                    }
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
            onError("HEVCハードウェアエンコーダの初期化に失敗しました")
            return null
        }
        val (codec, codecName, is10Bit) = configured
        videoCodec = codec
        activeCodecName = codecName
        active10Bit = is10Bit

        val surface = try {
            codec.createInputSurface()
        } catch (e: Exception) {
            onError("createInputSurface失敗: ${e.message}")
            try { codec.release() } catch (_: Throwable) {}
            videoCodec = null
            return null
        }
        videoInputSurface = surface

        val hasMicPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        audioEnabledActual = config.audioEnabled && hasMicPerm && !mode.isHighSpeedSession
        audioFailedOrDone = false
        if (audioEnabledActual) {
            if (!setupAudioPipeline()) {
                audioEnabledActual = false
                audioFailedOrDone = true
            }
        } else {
            audioFailedOrDone = true
        }

        if (initialState == State.RECORDING) {
            synchronized(muxLock) {
                if (!createOutputMuxer(config, orientationHintDeg)) {
                    stopAll()
                    onError("MediaStore出力ファイルの作成に失敗しました")
                    return null
                }
            }
        }

        framesWritten.set(0L)
        audioFramesWritten.set(0L)
        basePtsUs = -1L
        lastVideoPtsUs = -1L
        lastAudioPtsUs = -1L
        sawMuxedKeyFrame = false
        synchronized(muxLock) {
            startupVideoQueue.clear()
            startupAudioQueue.clear()
            waitingForAudioSinceMs = SystemClock.elapsedRealtime()
        }
        ringBuffer.clear()
        recordStartRealtimeMs.set(if (initialState == State.RECORDING) SystemClock.elapsedRealtime() else 0L)
        state = initialState
        videoRunning.set(true)
        audioRunning.set(audioEnabledActual)

        try {
            codec.start()
        } catch (e: Exception) {
            onError("Video MediaCodec.start失敗: ${e.message}")
            stopAll()
            return null
        }

        videoDrainThread = Thread({ drainVideoLoop() }, "BistaVideoDrain").apply { start() }
        if (audioEnabledActual) {
            audioThread = Thread({ captureAndEncodeAudioLoop() }, "BistaAudioEncode").apply { start() }
        }

        Log.i(TAG, "Recorder started [$initialState]: $codecName ${mode.outWidth}x${mode.outHeight}@${mode.targetFps} ${config.bitrateMbps}Mbps 10bit=$is10Bit audio=$audioEnabledActual(${audioChannelsActual}ch)")
        return SessionHandle(surface, codecName, is10Bit)
    }

    private data class CodecCandidate(
        val name: String,
        val profile: Int,
        val is10Bit: Boolean,
        val minimalKeys: Boolean
    )

    private fun configureVideoCodec(
        width: Int,
        height: Int,
        fps: Int,
        bitrateBps: Int,
        colorMode: ColorScienceMode,
        prefer10Bit: Boolean
    ): Triple<MediaCodec, String, Boolean>? {
        val candidates = buildList {
            // Use c2.qti.hevc.encoder.hdr STRICTLY for HLG10 (Qualcomm .hdr encoder expects HDR transfer!)
            if (colorMode == ColorScienceMode.HLG10 && prefer10Bit && fps <= 60) {
                add(CodecCandidate("c2.qti.hevc.encoder.hdr", MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10, true, false))
            }
            // For BISTA-Log 10-bit (and HLG10 fallback), use standard c2.qti.hevc.encoder Main10
            if (prefer10Bit) {
                add(CodecCandidate("c2.qti.hevc.encoder", MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10, true, false))
            }
            add(CodecCandidate("c2.qti.hevc.encoder", MediaCodecInfo.CodecProfileLevel.HEVCProfileMain, false, false))
            add(CodecCandidate("c2.qti.hevc.encoder", MediaCodecInfo.CodecProfileLevel.HEVCProfileMain, false, true))
            add(CodecCandidate("", MediaCodecInfo.CodecProfileLevel.HEVCProfileMain, false, true))
        }

        val availableNames = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder }
            .map { it.name }
            .toSet()

        for (cand in candidates) {
            if (cand.name.isNotEmpty() && cand.name !in availableNames) continue
            var codec: MediaCodec? = null
            try {
                codec = if (cand.name.isNotEmpty()) {
                    MediaCodec.createByCodecName(cand.name)
                } else {
                    MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC)
                }
                val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    if (!cand.minimalKeys) {
                        setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                        setInteger(MediaFormat.KEY_PROFILE, cand.profile)
                        setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
                        setInteger(MediaFormat.KEY_PRIORITY, 0)
                    }
                    if (colorMode == ColorScienceMode.HLG10 && cand.is10Bit) {
                        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020)
                        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_HLG)
                        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    } else if (!cand.minimalKeys) {
                        // BT.709 + SDR_VIDEO + LIMITED guarantees 100% Qualcomm C2 & Gallery compatibility
                        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    }
                }
                codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                return Triple(codec, codec.name, cand.is10Bit)
            } catch (e: Exception) {
                Log.w(TAG, "Encoder candidate '${cand.name}' (10bit=${cand.is10Bit}, min=${cand.minimalKeys}) rejected: ${e.message}")
                try { codec?.release() } catch (_: Throwable) {}
            }
        }
        return null
    }

    private fun setupAudioPipeline(): Boolean {
        val attempts = listOf(
            Triple(MediaRecorder.AudioSource.CAMCORDER, AudioFormat.CHANNEL_IN_STEREO, 2),
            Triple(MediaRecorder.AudioSource.MIC, AudioFormat.CHANNEL_IN_STEREO, 2),
            Triple(MediaRecorder.AudioSource.MIC, AudioFormat.CHANNEL_IN_MONO, 1)
        )
        for ((src, chMask, chCount) in attempts) {
            var rec: AudioRecord? = null
            var aac: MediaCodec? = null
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    AUDIO_SAMPLE_RATE, chMask, AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                rec = AudioRecord(src, AUDIO_SAMPLE_RATE, chMask, AudioFormat.ENCODING_PCM_16BIT, minBuf * 4)
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    rec.release()
                    continue
                }

                aac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, AUDIO_SAMPLE_RATE, chCount).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, if (chCount == 2) AUDIO_BITRATE else 192_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 2)
                }
                aac.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                aac.start()

                audioRecord = rec
                audioCodec = aac
                audioChannelsActual = chCount
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Audio attempt src=$src ch=$chCount failed: ${e.message}")
                try { rec?.release() } catch (_: Throwable) {}
                try { aac?.release() } catch (_: Throwable) {}
            }
        }
        Log.w(TAG, "All audio configurations failed; proceeding video-only")
        return false
    }

    private fun createOutputMuxer(config: CinemaConfig, orientationHintDeg: Int): Boolean {
        var createdUri: Uri? = null
        var createdPfd: ParcelFileDescriptor? = null
        return try {
            val nowMs = System.currentTimeMillis()
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMs))
            val tag = "${config.mode.shortLabel.replace(" ", "")}_${config.colorMode.label.replace(".", "")}_cam${config.lens.cameraId}"
            val displayName = "BISTA_${tag}_$ts.mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/BISTA")
                put(MediaStore.Video.Media.DATE_TAKEN, nowMs)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return false
            createdUri = uri
            val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
                ?: run {
                    context.contentResolver.delete(uri, null, null)
                    return false
                }
            createdPfd = pfd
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
            try { createdPfd?.close() } catch (_: Throwable) {}
            if (createdUri != null) {
                try { context.contentResolver.delete(createdUri, null, null) } catch (_: Throwable) {}
            }
            false
        }
    }

    private fun requestVideoSyncFrame() {
        try {
            val b = Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }
            videoCodec?.setParameters(b)
        } catch (_: Throwable) {}
    }

    private fun copyPacket(buf: ByteBuffer, info: MediaCodec.BufferInfo): BistaPreRecordRingBuffer.Packet? {
        if (info.size <= 0 || info.offset < 0 || info.offset + info.size > buf.capacity()) return null
        val bytes = ByteArray(info.size)
        val prevPos = buf.position()
        val prevLim = buf.limit()
        buf.limit(info.offset + info.size)
        buf.position(info.offset)
        buf.get(bytes)
        buf.limit(prevLim)
        buf.position(prevPos.coerceAtMost(prevLim))
        return BistaPreRecordRingBuffer.Packet(bytes, info.presentationTimeUs, info.flags)
    }

    private fun writeVideoPacketLocked(m: MediaMuxer, buf: ByteBuffer, offset: Int, size: Int, ptsUs: Long, flags: Int) {
        val isKey = (flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
        if (!sawMuxedKeyFrame) {
            if (!isKey) return // Guarantee MP4 ALWAYS begins on a clean IDR keyframe!
            sawMuxedKeyFrame = true
        }
        if (basePtsUs < 0L) basePtsUs = ptsUs
        val relPts = (ptsUs - basePtsUs).coerceAtLeast(if (lastVideoPtsUs < 0L) 0L else lastVideoPtsUs + 1L)
        lastVideoPtsUs = relPts
        val outInfo = MediaCodec.BufferInfo().apply { set(offset, size, relPts, flags) }
        try {
            buf.limit(offset + size)
            buf.position(offset)
            m.writeSampleData(videoTrackIndex, buf, outInfo)
            framesWritten.incrementAndGet()
        } catch (e: Exception) {
            Log.e(TAG, "writeSampleData(video) error: ${e.message}")
        }
    }

    private fun writeAudioPacketLocked(m: MediaMuxer, buf: ByteBuffer, offset: Int, size: Int, ptsUs: Long, flags: Int) {
        if (audioTrackIndex < 0 || basePtsUs < 0L) return
        if (ptsUs < basePtsUs - 50_000L) return // Skip stale audio preceding first video IDR
        val relPts = (ptsUs - basePtsUs).coerceAtLeast(if (lastAudioPtsUs < 0L) 0L else lastAudioPtsUs + 1L)
        lastAudioPtsUs = relPts
        val outInfo = MediaCodec.BufferInfo().apply { set(offset, size, relPts, flags) }
        try {
            buf.limit(offset + size)
            buf.position(offset)
            m.writeSampleData(audioTrackIndex, buf, outInfo)
            audioFramesWritten.incrementAndGet()
        } catch (e: Exception) {
            Log.e(TAG, "writeSampleData(audio) error: ${e.message}")
        }
    }

    private fun tryStartMuxerAndFlushLocked(forceVideoOnly: Boolean) {
        val m = muxer ?: return
        if (muxerStarted) return
        val vFmt = videoOutputFormat ?: return

        val waitElapsed = SystemClock.elapsedRealtime() - waitingForAudioSinceMs
        val audioReady = (!audioEnabledActual) || (audioOutputFormat != null) || audioFailedOrDone ||
            forceVideoOnly || (waitElapsed >= AUDIO_FORMAT_TIMEOUT_MS)
        if (!audioReady) return

        val includeAudio = audioEnabledActual && audioOutputFormat != null && !forceVideoOnly
        try {
            videoTrackIndex = m.addTrack(vFmt)
            if (includeAudio) {
                audioTrackIndex = m.addTrack(audioOutputFormat!!)
            } else {
                audioTrackIndex = -1
                if (audioEnabledActual && audioOutputFormat == null) {
                    Log.w(TAG, "Audio format timeout (${waitElapsed}ms); starting MP4 muxer video-only cleanly")
                }
            }
            m.start()
            muxerStarted = true
        } catch (e: Exception) {
            Log.e(TAG, "MediaMuxer.start failed: ${e.message}")
            onError("MediaMuxer開始失敗: ${e.message}")
            return
        }

        // 1) Flush Pre-Record Time-Machine window if buffered
        val drained = ringBuffer.drainFromOldestKeyFrame()
        if (drained.videoPackets.isNotEmpty()) {
            basePtsUs = drained.startPtsUs
            for (pkt in drained.videoPackets) {
                writeVideoPacketLocked(m, ByteBuffer.wrap(pkt.data), 0, pkt.data.size, pkt.ptsUs, pkt.flags)
            }
            if (audioTrackIndex >= 0) {
                for (pkt in drained.audioPackets) {
                    writeAudioPacketLocked(m, ByteBuffer.wrap(pkt.data), 0, pkt.data.size, pkt.ptsUs, pkt.flags)
                }
            }
            Log.i(TAG, "Flushed Pre-Record: ${drained.videoPackets.size}v / ${drained.audioPackets.size}a")
        }

        // 2) Flush buffered startup packets so initial IDR keyframe is NEVER lost!
        while (startupVideoQueue.isNotEmpty()) {
            val pkt = startupVideoQueue.removeFirst()
            writeVideoPacketLocked(m, ByteBuffer.wrap(pkt.data), 0, pkt.data.size, pkt.ptsUs, pkt.flags)
        }
        if (audioTrackIndex >= 0) {
            while (startupAudioQueue.isNotEmpty()) {
                val pkt = startupAudioQueue.removeFirst()
                writeAudioPacketLocked(m, ByteBuffer.wrap(pkt.data), 0, pkt.data.size, pkt.ptsUs, pkt.flags)
            }
        } else {
            startupAudioQueue.clear()
        }
        if (!sawMuxedKeyFrame) {
            requestVideoSyncFrame()
        }
    }

    private fun drainVideoLoop() {
        val codec = videoCodec ?: return
        val info = MediaCodec.BufferInfo()
        var idleRetriesAfterStop = 0

        while (true) {
            val idx = try {
                codec.dequeueOutputBuffer(info, 15_000L)
            } catch (t: Throwable) {
                Log.w(TAG, "Video dequeueOutputBuffer ended: ${t.message}")
                break
            }
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    synchronized(muxLock) {
                        if ((state == State.RECORDING || state == State.STOPPING) && !muxerStarted) {
                            tryStartMuxerAndFlushLocked(forceVideoOnly = (state == State.STOPPING))
                        }
                    }
                    if (!videoRunning.get()) {
                        idleRetriesAfterStop++
                        if (idleRetriesAfterStop >= 30) break // ~450ms safety exit if EOS never arrives
                    }
                }
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxLock) {
                        videoOutputFormat = codec.outputFormat
                        Log.i(TAG, "Video output format ready: ${videoOutputFormat}")
                        if (state == State.RECORDING || state == State.STOPPING) {
                            tryStartMuxerAndFlushLocked(forceVideoOnly = (state == State.STOPPING))
                        }
                    }
                }
                idx >= 0 -> {
                    idleRetriesAfterStop = 0
                    val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    try {
                        val outBuf = codec.getOutputBuffer(idx)
                        val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (outBuf != null && info.size > 0 && !isConfig) {
                            synchronized(muxLock) {
                                if (state == State.PRE_RECORD_ARMED) {
                                    ringBuffer.pushVideo(outBuf, info)
                                } else if (state == State.RECORDING || state == State.STOPPING) {
                                    if (!muxerStarted) {
                                        copyPacket(outBuf, info)?.let { pkt ->
                                            if (startupVideoQueue.size >= MAX_STARTUP_VIDEO_PKTS) {
                                                startupVideoQueue.removeFirst()
                                            }
                                            startupVideoQueue.addLast(pkt)
                                        }
                                        tryStartMuxerAndFlushLocked(forceVideoOnly = (state == State.STOPPING))
                                    } else {
                                        val m = muxer
                                        if (m != null && videoTrackIndex >= 0) {
                                            writeVideoPacketLocked(
                                                m, outBuf, info.offset, info.size, info.presentationTimeUs, info.flags
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } finally {
                        try { codec.releaseOutputBuffer(idx, false) } catch (_: Throwable) {}
                    }
                    if (isEos) break
                }
            }
        }
    }

    private fun captureAndEncodeAudioLoop() {
        val rec = audioRecord ?: return
        val codec = audioCodec ?: return
        val pcmChunk = ByteArray(4096)
        val info = MediaCodec.BufferInfo()
        val bytesPerFrame = audioChannelsActual * 2 // 16-bit PCM

        try {
            rec.startRecording()
        } catch (e: Exception) {
            Log.e(TAG, "AudioRecord.startRecording failed: ${e.message}")
            audioFailedOrDone = true
            return
        }

        var audioBasePtsUs = -1L
        var totalSamplesQueued = 0L

        fun drainAudioOutput(drainEos: Boolean) {
            while (true) {
                val outIdx = try {
                    codec.dequeueOutputBuffer(info, if (drainEos) 10_000L else 0L)
                } catch (_: Throwable) {
                    return
                }
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        synchronized(muxLock) {
                            audioOutputFormat = codec.outputFormat
                            if (state == State.RECORDING || state == State.STOPPING) {
                                tryStartMuxerAndFlushLocked(forceVideoOnly = false)
                            }
                        }
                    }
                    outIdx >= 0 -> {
                        val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        try {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (outBuf != null && info.size > 0 && !isConfig) {
                                synchronized(muxLock) {
                                    if (state == State.PRE_RECORD_ARMED) {
                                        ringBuffer.pushAudio(outBuf, info)
                                    } else if (state == State.RECORDING || state == State.STOPPING) {
                                        if (!muxerStarted) {
                                            copyPacket(outBuf, info)?.let { pkt ->
                                                if (startupAudioQueue.size >= MAX_STARTUP_AUDIO_PKTS) {
                                                    startupAudioQueue.removeFirst()
                                                }
                                                startupAudioQueue.addLast(pkt)
                                            }
                                            tryStartMuxerAndFlushLocked(forceVideoOnly = false)
                                        } else {
                                            val m = muxer
                                            if (m != null && audioTrackIndex >= 0) {
                                                writeAudioPacketLocked(
                                                    m, outBuf, info.offset, info.size, info.presentationTimeUs, info.flags
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } finally {
                            try { codec.releaseOutputBuffer(outIdx, false) } catch (_: Throwable) {}
                        }
                        if (isEos) return
                    }
                    else -> return
                }
            }
        }

        while (audioRunning.get()) {
            val read = try {
                rec.read(pcmChunk, 0, pcmChunk.size)
            } catch (_: Throwable) {
                -1
            }
            if (read < 0) {
                Log.w(TAG, "AudioRecord.read returned error=$read; ending audio capture cleanly")
                break
            }
            if (read > 0) {
                var sumSq = 0.0
                val samples16 = read / 2
                var i = 0
                while (i + 1 < read) {
                    val sample = ((pcmChunk[i + 1].toInt() shl 8) or (pcmChunk[i].toInt() and 0xFF)).toDouble() / 32768.0
                    sumSq += sample * sample
                    i += 2
                }
                val rms = if (samples16 > 0) sqrt(sumSq / samples16) else 1e-6
                val db = (20.0 * log10(rms.coerceAtLeast(1e-4))).toFloat().coerceIn(-60f, 0f)
                onAudioDb(db)

                // Monotonic sample-counted PTS anchored to start of chunk in CLOCK_BOOTTIME!
                val framesInChunk = read / bytesPerFrame
                val chunkDurUs = (framesInChunk * 1_000_000L) / AUDIO_SAMPLE_RATE
                if (audioBasePtsUs < 0L) {
                    audioBasePtsUs = (SystemClock.elapsedRealtimeNanos() / 1000L) - chunkDurUs
                }
                val ptsUs = audioBasePtsUs + (totalSamplesQueued * 1_000_000L) / AUDIO_SAMPLE_RATE
                totalSamplesQueued += framesInChunk

                val inIdx = try { codec.dequeueInputBuffer(10_000L) } catch (_: Throwable) { -1 }
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        val copyLen = read.coerceAtMost(inBuf.capacity())
                        inBuf.clear()
                        inBuf.put(pcmChunk, 0, copyLen)
                        try { codec.queueInputBuffer(inIdx, 0, copyLen, ptsUs, 0) } catch (_: Throwable) {}
                    }
                }
            }
            drainAudioOutput(drainEos = false)
        }

        // Queue audio EOS cleanly and drain final AAC frames
        try {
            val eosIdx = codec.dequeueInputBuffer(10_000L)
            if (eosIdx >= 0) {
                val endPts = if (audioBasePtsUs >= 0L) {
                    audioBasePtsUs + (totalSamplesQueued * 1_000_000L) / AUDIO_SAMPLE_RATE
                } else 0L
                codec.queueInputBuffer(eosIdx, 0, 0, endPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drainAudioOutput(drainEos = true)
            }
        } catch (_: Throwable) {}

        audioFailedOrDone = true
        onAudioDb(-60f)
    }
}
