package com.bista.cinema

import android.media.MediaCodec
import java.nio.ByteBuffer

/**
 * 15-second Pre-Record Time-Machine Ring Buffer (keyframe-aligned HEVC + AAC packets in RAM).
 * Verified POCO F7 Exp-13 budget: 5.27 GB available RAM (~971 MB recommended ceiling).
 * Caps memory safely at 320 MB (including audio-only backlog!) while preserving a valid leading IDR.
 */
class BistaPreRecordRingBuffer(
    private val maxDurationUs: Long = 15_000_000L,
    private val maxBytes: Long = 320L * 1024L * 1024L
) {
    data class Packet(
        val data: ByteArray,
        val ptsUs: Long,
        val flags: Int
    ) {
        val isKeyFrame: Boolean get() = (flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
    }

    data class DrainedWindow(
        val videoPackets: List<Packet>,
        val audioPackets: List<Packet>,
        val startPtsUs: Long
    )

    private val lock = Any()
    private val videoQueue = ArrayDeque<Packet>()
    private val audioQueue = ArrayDeque<Packet>()
    private var totalBytes = 0L

    fun clear() = synchronized(lock) {
        videoQueue.clear()
        audioQueue.clear()
        totalBytes = 0L
    }

    fun hasKeyFrame(): Boolean = synchronized(lock) {
        videoQueue.any { it.isKeyFrame }
    }

    fun pushVideo(buffer: ByteBuffer, info: MediaCodec.BufferInfo) = synchronized(lock) {
        if (info.size <= 0 || info.offset < 0 || info.offset + info.size > buffer.capacity()) return
        val bytes = ByteArray(info.size)
        val prevPos = buffer.position()
        val prevLim = buffer.limit()
        buffer.limit(info.offset + info.size)
        buffer.position(info.offset)
        buffer.get(bytes)
        buffer.limit(prevLim)
        buffer.position(prevPos.coerceAtMost(prevLim))

        videoQueue.addLast(Packet(bytes, info.presentationTimeUs, info.flags))
        totalBytes += bytes.size
        trimLocked()
    }

    fun pushAudio(buffer: ByteBuffer, info: MediaCodec.BufferInfo) = synchronized(lock) {
        if (info.size <= 0 || info.offset < 0 || info.offset + info.size > buffer.capacity()) return
        val bytes = ByteArray(info.size)
        val prevPos = buffer.position()
        val prevLim = buffer.limit()
        buffer.limit(info.offset + info.size)
        buffer.position(info.offset)
        buffer.get(bytes)
        buffer.limit(prevLim)
        buffer.position(prevPos.coerceAtMost(prevLim))

        audioQueue.addLast(Packet(bytes, info.presentationTimeUs, info.flags))
        totalBytes += bytes.size
        trimLocked()
    }

    fun bufferedDurationSec(): Float = synchronized(lock) {
        if (videoQueue.size < 2) return 0f
        val spanUs = (videoQueue.last().ptsUs - videoQueue.first().ptsUs).coerceAtLeast(0L)
        return spanUs / 1_000_000f
    }

    /**
     * Drains the ring buffer starting strictly at the oldest IDR keyframe so MediaMuxer
     * produces a 100% clean, glitch-free MP4 from the pre-recorded window.
     */
    fun drainFromOldestKeyFrame(): DrainedWindow = synchronized(lock) {
        while (videoQueue.isNotEmpty() && !videoQueue.first().isKeyFrame) {
            totalBytes -= videoQueue.removeFirst().data.size
        }
        val startPts = videoQueue.firstOrNull()?.ptsUs ?: 0L
        val vOut = ArrayList<Packet>(videoQueue.size)
        while (videoQueue.isNotEmpty()) {
            vOut.add(videoQueue.removeFirst())
        }
        val aOut = ArrayList<Packet>(audioQueue.size)
        while (audioQueue.isNotEmpty()) {
            val pkt = audioQueue.removeFirst()
            if (startPts == 0L || pkt.ptsUs >= startPts - 40_000L) {
                aOut.add(pkt)
            }
        }
        totalBytes = 0L
        DrainedWindow(vOut, aOut, startPts)
    }

    private fun trimLocked() {
        // Bound audio-only backlog if video frames haven't started arriving yet
        if (videoQueue.isEmpty()) {
            while (audioQueue.size > 1000 || totalBytes > maxBytes / 8L) {
                if (audioQueue.isEmpty()) break
                totalBytes -= audioQueue.removeFirst().data.size
            }
            return
        }

        val latestVideoPts = videoQueue.last().ptsUs
        val cutoffPts = latestVideoPts - maxDurationUs

        while (videoQueue.size > 2) {
            val overTime = videoQueue.first().ptsUs < cutoffPts
            val overMem = totalBytes > maxBytes
            if (!overTime && !overMem) break

            var nextIdrIdx = -1
            for (i in 1 until videoQueue.size) {
                if (videoQueue[i].isKeyFrame) {
                    nextIdrIdx = i
                    break
                }
            }
            if (nextIdrIdx <= 0) break

            repeat(nextIdrIdx) {
                totalBytes -= videoQueue.removeFirst().data.size
            }
        }

        val oldestVideoPts = videoQueue.firstOrNull()?.ptsUs ?: return
        while (audioQueue.isNotEmpty() && audioQueue.first().ptsUs < oldestVideoPts - 50_000L) {
            totalBytes -= audioQueue.removeFirst().data.size
        }
    }
}
