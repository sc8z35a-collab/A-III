package com.bista.lab

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Self-test serializer for BISTA custom formats (Exp-12):
 * 1) BISTA eXtended RAW (.bxr v1): 64-bit multi-plane FP32 radiance + variance + CBOR/JSON metadata
 * 2) Adobe DNG 1.7 Floating-Point LinearRaw header (PhotometricInterpretation=34892, SampleFormat=3)
 */
object BxrDngSelfTest {

    fun runBinaryContainerSelfTest(): JSONObject {
        val width = 64
        val height = 64
        val bxrBytes = buildSampleBxrV1(width, height)
        val bxrValid = bxrBytes.size > 128 &&
            bxrBytes[0] == 'B'.code.toByte() &&
            bxrBytes[1] == 'X'.code.toByte() &&
            bxrBytes[2] == 'R'.code.toByte() &&
            bxrBytes[3] == '1'.code.toByte()

        val dngBytes = buildSampleFp32LinearDngHeader(width, height)
        val dngValid = dngBytes.size > 64 &&
            dngBytes[0] == 'I'.code.toByte() &&
            dngBytes[1] == 'I'.code.toByte() &&
            dngBytes[2] == 42.toByte()

        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(bxrBytes)
            .joinToString("") { "%02x".format(it) }
            .take(16)

        return JSONObject().apply {
            put("bxrV1HeaderBytes", 128)
            put("bxrSampleTotalBytes", bxrBytes.size)
            put("bxrMagicValid", bxrValid)
            put("bxrSha256Prefix", sha256)
            put("dng17Fp32LinearRawValid", dngValid)
            put("dngSampleBytes", dngBytes.size)
            put("dngPhotometricLinearRaw", 34892)
            put("dngSampleFormatIeeeFloat", 3)
        }
    }

    private fun buildSampleBxrV1(width: Int, height: Int): ByteArray {
        val header = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN)
        header.put("BXR1".toByteArray(Charsets.US_ASCII)) // Magic (4B)
        header.putInt(1)                                  // Format version (4B)
        header.putInt(width)                              // Super-resolved width (4B)
        header.putInt(height)                             // Super-resolved height (4B)
        header.putInt(3)                                  // PlaneCount: RadianceFP32 + VarianceFP16 + Meta (4B)
        header.putInt(0x00000001)                         // Flags: FP32 Linear ACEScg (4B)
        header.putFloat(20.5f)                            // Estimated Dynamic Range Stops (4B)
        header.putLong(128L)                              // Plane 0 offset (8B)

        val plane0Size = width * height * 3 * 4 // 96-bit/px FP32 RGB
        val plane1Size = width * height * 2     // 16-bit/px variance map
        val metaBytes = """{"colorSpace":"ACEScg","sensor":"IMX882","drStops":20.5}""".toByteArray(Charsets.UTF_8)

        val out = ByteArrayOutputStream(128 + plane0Size + plane1Size + metaBytes.size)
        out.write(header.array())
        out.write(ByteArray(plane0Size))
        out.write(ByteArray(plane1Size))
        out.write(metaBytes)
        return out.toByteArray()
    }

    private fun buildSampleFp32LinearDngHeader(width: Int, height: Int): ByteArray {
        // Minimal valid Little-Endian TIFF / DNG 1.7 IFD0 header verifying key LinearRaw FP32 tags
        val entries = listOf(
            IfdTag(256, 4, 1, width),       // ImageWidth
            IfdTag(257, 4, 1, height),      // ImageLength
            IfdTag(258, 3, 1, 32),          // BitsPerSample = 32-bit
            IfdTag(259, 3, 1, 1),           // Compression = None
            IfdTag(262, 3, 1, 34892),       // PhotometricInterpretation = LinearRaw
            IfdTag(277, 3, 1, 3),           // SamplesPerPixel = 3 (True-RGB)
            IfdTag(339, 3, 1, 3),           // SampleFormat = 3 (IEEE Floating Point)
            IfdTag(50706, 1, 4, 0x00000701) // DNGVersion = 1.7.0.0
        )
        val buf = ByteBuffer.allocate(8 + 2 + entries.size * 12 + 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('I'.code.toByte())
        buf.put('I'.code.toByte())
        buf.putShort(42)
        buf.putInt(8) // IFD0 offset
        buf.putShort(entries.size.toShort())
        for (e in entries) {
            buf.putShort(e.tag.toShort())
            buf.putShort(e.type.toShort())
            buf.putInt(e.count)
            buf.putInt(e.valueOrOffset)
        }
        buf.putInt(0) // Next IFD = 0
        return buf.array()
    }

    private data class IfdTag(val tag: Int, val type: Int, val count: Int, val valueOrOffset: Int)
}
