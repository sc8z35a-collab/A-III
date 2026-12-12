package com.bista.lab

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.DynamicRangeProfiles
import android.media.MediaActionSound
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.hardware.display.DisplayManager
import android.util.Size
import android.view.Display
import com.bista.camera.ndk.BistaNativeBridge
import com.bista.fgs.BistaCaptureForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import kotlin.math.log2
import kotlin.math.sqrt

/**
 * Phase 0 APEX Hardware Lab Suite executing Exp-01 through Exp-14 on real POCO F7 hardware.
 */
class Android17LabSuite(private val context: Context) {

    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val powerManager = context.getSystemService(PowerManager::class.java)

    suspend fun runExperiment(
        id: ExperimentId,
        profile: PerformanceProfile
    ): ExperimentResult = withContext(Dispatchers.Default) {
        val t0 = SystemClock.elapsedRealtime()
        try {
            val (status, headline, json) = when (id) {
                ExperimentId.EXP_01 -> runExp01SilentCapture()
                ExperimentId.EXP_02 -> runExp02HiddenLensAnd50mp()
                ExperimentId.EXP_03 -> runExp03RawFormatAndSkew()
                ExperimentId.EXP_04 -> runExp04ZeroCopyAhbVulkan()
                ExperimentId.EXP_05 -> runExp05UfsAndNeon(profile)
                ExperimentId.EXP_06 -> runExp06CodecAndAndroid17Video()
                ExperimentId.EXP_07 -> runExp07AdrenoAndAdpf(profile)
                ExperimentId.EXP_08 -> runExp08HexagonNpu()
                ExperimentId.EXP_09 -> runExp09HighFpsAnd8kRoi()
                ExperimentId.EXP_10 -> runExp10PixelShiftLraOis()
                ExperimentId.EXP_11 -> runExp11HyperGimbalSync()
                ExperimentId.EXP_12 -> runExp12Radiance32AndBxr()
                ExperimentId.EXP_13 -> runExp13ConcurrentDualCamAndFgs()
                ExperimentId.EXP_14 -> runExp14FrontOv20bExtreme()
            }
            val elapsed = SystemClock.elapsedRealtime() - t0
            ExperimentResult(
                id = id,
                status = status,
                headline = headline,
                durationMs = elapsed,
                rawJson = json.toString(2),
                timestampIso = Instant.now().toString()
            )
        } catch (t: Throwable) {
            val elapsed = SystemClock.elapsedRealtime() - t0
            val errObj = JSONObject().apply {
                put("ok", false)
                put("exception", t.javaClass.simpleName)
                put("message", t.message ?: "unknown")
            }
            ExperimentResult(
                id = id,
                status = ExperimentStatus.FAIL,
                headline = "Error: ${t.javaClass.simpleName}: ${t.message}",
                durationMs = elapsed,
                rawJson = errObj.toString(2),
                timestampIso = Instant.now().toString()
            )
        }
    }

    /** Direct one-tap silent still trigger for auditory Exp-01 verification. */
    suspend fun fireSilentStillShot(frontCamera: Boolean): JSONObject = withContext(Dispatchers.Default) {
        val camId = findCameraByFacing(
            if (frontCamera) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        ) ?: "0"
        val (fmt, sz) = pickBestRawOrYuvStream(camId)
        val rawStr = BistaNativeBridge.fireSilentNdkStill(camId, fmt, sz.width, sz.height)
        JSONObject(rawStr)
    }

    private fun runExp01SilentCapture(): Triple<ExperimentStatus, String, JSONObject> {
        val mustPlay = MediaActionSound.mustPlayShutterSound()
        val rearId = findCameraByFacing(CameraCharacteristics.LENS_FACING_BACK) ?: "0"
        val frontId = findCameraByFacing(CameraCharacteristics.LENS_FACING_FRONT)

        val (rearFmt, rearSz) = pickBestRawOrYuvStream(rearId)
        val rearStill = JSONObject(BistaNativeBridge.fireSilentNdkStill(rearId, rearFmt, rearSz.width, rearSz.height))

        val frontStill = if (frontId != null) {
            val (fFmt, fSz) = pickBestRawOrYuvStream(frontId)
            JSONObject(BistaNativeBridge.fireSilentNdkStill(frontId, fFmt, fSz.width, fSz.height))
        } else {
            JSONObject().put("skipped", true)
        }

        // Probe available Camera Extensions (may play vendor sound when invoked)
        val extList = JSONArray()
        try {
            val extChars = cameraManager.getCameraExtensionCharacteristics(rearId)
            for (ext in extChars.supportedExtensions) {
                extList.put(extensionName(ext))
            }
        } catch (_: Throwable) {}

        val json = JSONObject().apply {
            put("mediaActionSoundMustPlayFlag", mustPlay)
            put("pureNdkRearStill", rearStill)
            put("pureNdkFrontStill", frontStill)
            put("rearSupportedExtensions", extList)
            put("note", "Listen during test & mark Confirmed Silent / Sound Heard in UI for final Exp-01 sign-off")
        }
        val ok = rearStill.optBoolean("ok", false)
        val headline = "NDK無音実行=${if (ok) "OK" else "FAIL"} | mustPlayFlag=$mustPlay | Ext=${extList.length()}種"
        return Triple(if (ok) ExperimentStatus.PASS else ExperimentStatus.FAIL, headline, json)
    }

    private fun runExp02HiddenLensAnd50mp(): Triple<ExperimentStatus, String, JSONObject> {
        val ndkProbe = JSONObject(BistaNativeBridge.probeNdkCameras())
        val javaCameras = JSONArray()
        var any50mpUnlocked = false
        val discoveredIds = LinkedHashSet<String>()
        cameraManager.cameraIdList.forEach { discoveredIds.add(it) }
        for (i in 0..31) {
            val id = i.toString()
            if (discoveredIds.contains(id)) continue
            try {
                cameraManager.getCameraCharacteristics(id)
                discoveredIds.add(id)
            } catch (_: Throwable) {}
        }

        for (id in discoveredIds) {
            try {
                val cc = cameraManager.getCameraCharacteristics(id)
                val facing = cc.get(CameraCharacteristics.LENS_FACING) ?: -1
                val activeRect = cc.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                val maxResPixelSize = cc.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)
                val maxResMap = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
                val stdMap = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val deviceType = cc.get(CameraCharacteristics.INFO_DEVICE_TYPE)

                val maxStdJpeg = stdMap?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { it.width * it.height }
                val maxStdRaw = stdMap?.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width * it.height }
                val maxHighResJpeg = maxResMap?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { it.width * it.height }
                val maxHighResRaw = maxResMap?.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width * it.height }
                val maxHighResRaw10 = maxResMap?.getOutputSizes(ImageFormat.RAW10)?.maxByOrNull { it.width * it.height }

                val mpHigh = maxOf(
                    (maxHighResJpeg?.let { it.width * it.height } ?: 0),
                    (maxHighResRaw?.let { it.width * it.height } ?: 0),
                    (maxHighResRaw10?.let { it.width * it.height } ?: 0),
                    (maxStdJpeg?.let { it.width * it.height } ?: 0)
                ) / 1_000_000.0
                if (mpHigh >= 40.0) any50mpUnlocked = true

                val vendorKeys = JSONArray()
                cc.keys.filter { !it.name.startsWith("android.") }.take(40).forEach { vendorKeys.put(it.name) }

                val physIds = JSONArray()
                cc.physicalCameraIds.forEach { physIds.put(it) }

                javaCameras.put(JSONObject().apply {
                    put("id", id)
                    put("facing", facingLabel(facing))
                    put("android17DeviceType", deviceType ?: -1)
                    put("activeArray", activeRect?.let { "${it.width()}x${it.height()}" } ?: "null")
                    put("maxResPixelArray", maxResPixelSize?.let { "${it.width}x${it.height}" } ?: "null")
                    put("stdMaxJpeg", maxStdJpeg?.toString() ?: "none")
                    put("stdMaxRaw16", maxStdRaw?.toString() ?: "none")
                    put("maxResJpeg", maxHighResJpeg?.toString() ?: "none")
                    put("maxResRaw16", maxHighResRaw?.toString() ?: "none")
                    put("maxResRaw10", maxHighResRaw10?.toString() ?: "none")
                    put("physicalCameraIds", physIds)
                    put("vendorKeySampleCount", cc.keys.count { !it.name.startsWith("android.") })
                    put("vendorKeySamples", vendorKeys)
                })
            } catch (_: Throwable) {}
        }

        val json = JSONObject().apply {
            put("totalDiscoveredCameras", discoveredIds.size)
            put("any50mpMaxResolutionUnlocked", any50mpUnlocked)
            put("ndkProbe", ndkProbe)
            put("javaDeepDump", javaCameras)
        }
        val hiddenCount = ndkProbe.optJSONArray("hiddenDiscovered")?.length() ?: 0
        val headline = "総カメラ=${discoveredIds.size} (隠し=$hiddenCount) | 50MP開放=${if (any50mpUnlocked) "YES" else "NO(MFSR主軸)"}"
        return Triple(if (any50mpUnlocked) ExperimentStatus.PASS else ExperimentStatus.LIMITED, headline, json)
    }

    private fun runExp03RawFormatAndSkew(): Triple<ExperimentStatus, String, JSONObject> {
        val rearId = findCameraByFacing(CameraCharacteristics.LENS_FACING_BACK) ?: "0"
        val cc = cameraManager.getCameraCharacteristics(rearId)
        val map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val maxMap = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)

        val formatsToCheck = mapOf(
            "RAW14(API37)" to ImageFormat.RAW14,
            "RAW12" to ImageFormat.RAW12,
            "RAW10" to ImageFormat.RAW10,
            "RAW_SENSOR(16)" to ImageFormat.RAW_SENSOR,
            "JPEG_R(UltraHDR)" to ImageFormat.JPEG_R,
            "HEIC_ULTRAHDR" to ImageFormat.HEIC_ULTRAHDR,
            "HEIC" to ImageFormat.HEIC
        )

        val fmtReport = JSONObject()
        for ((name, fmt) in formatsToCheck) {
            val stdSizes = map?.getOutputSizes(fmt)
            val maxSizes = maxMap?.getOutputSizes(fmt)
            val arr = JSONArray()
            stdSizes?.forEach { sz ->
                val minDurNs = map.getOutputMinFrameDuration(fmt, sz)
                val maxFps = if (minDurNs > 0) 1e9 / minDurNs else 0.0
                arr.put("${sz.width}x${sz.height}@%.1ffps".format(maxFps))
            }
            val maxArr = JSONArray()
            maxSizes?.forEach { sz -> maxArr.put("${sz.width}x${sz.height}") }
            fmtReport.put(name, JSONObject().apply {
                put("supportedStd", stdSizes != null && stdSizes.isNotEmpty())
                put("stdSizes", arr)
                put("maxResSizes", maxArr)
            })
        }

        // Live 2-second RAW stream benchmark via Camera2 NDK
        val (liveFmt, liveSz) = pickBestRawOrYuvStream(rearId)
        val liveBench = JSONObject(
            BistaNativeBridge.runNdkStreamBenchmark(rearId, liveFmt, liveSz.width, liveSz.height, 2000, false)
        )

        val hasRaw14 = fmtReport.getJSONObject("RAW14(API37)").optBoolean("supportedStd")
        val hasRaw10 = fmtReport.getJSONObject("RAW10").optBoolean("supportedStd")
        val hasRaw16 = fmtReport.getJSONObject("RAW_SENSOR(16)").optBoolean("supportedStd")

        // Phase 0.5 extra probe: check whether 4096x2304 RAW10 runs at 60fps when AE target range is [60, 60]
        val raw10At60Probe = if (hasRaw10) {
            JSONObject(
                BistaNativeBridge.runNdkStreamBenchmarkFps(rearId, ImageFormat.RAW10, 4096, 2304, 1400, false, 60)
            )
        } else {
            JSONObject().put("ok", false).put("note", "RAW10 unsupported")
        }

        val fps = liveBench.optDouble("measuredFps", 0.0)
        val raw10Fps = raw10At60Probe.optDouble("measuredFps", 0.0)
        val skew = liveBench.optDouble("rollingShutterSkewMs", 0.0)

        val json = JSONObject().apply {
            put("rearCameraId", rearId)
            put("colorFilterArrangement", cc.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) ?: -1)
            put("formats", fmtReport)
            put("liveRawStreamBenchmark", liveBench)
            put("raw10_4096x2304_at60fpsProbe", raw10At60Probe)
        }
        val headline = "RAW10=$hasRaw10(60狙い=%.1ffps) RAW16=$hasRaw16(%.1ffps) | RS=%.2f ms".format(raw10Fps, fps, skew)
        val status = if (liveBench.optBoolean("ok") && (hasRaw16 || hasRaw10 || hasRaw14)) {
            ExperimentStatus.PASS
        } else {
            ExperimentStatus.LIMITED
        }
        return Triple(status, headline, json)
    }

    private fun runExp04ZeroCopyAhbVulkan(): Triple<ExperimentStatus, String, JSONObject> {
        val vkJson = JSONObject(BistaNativeBridge.probeVulkanAndZeroCopy())
        val rearId = findCameraByFacing(CameraCharacteristics.LENS_FACING_BACK) ?: "0"
        val (fmt, sz) = pickBestRawOrYuvStream(rearId)
        val streamAhb = JSONObject(
            BistaNativeBridge.runNdkStreamBenchmark(rearId, fmt, sz.width, sz.height, 1000, false)
        )
        val tests = vkJson.optJSONObject("zeroCopyTests")
        val rgbaOk = tests?.optBoolean("rgbaOk") ?: false
        val yuvOk = tests?.optBoolean("yuvCameraOk") ?: false
        val blobOk = tests?.optBoolean("rawBlobBufferOk") ?: false
        val camAhb = streamAhb.optInt("ahbZeroCopyAcquired", 0)

        val json = JSONObject().apply {
            put("vulkanProbe", vkJson)
            put("cameraNdkAhbStreamTest", streamAhb)
        }
        val headline = "VK ${vkJson.optString("apiVersion")} | RGBA=$rgbaOk YUV=$yuvOk RAW_BLOB=$blobOk | CamAHB=${camAhb}f"
        val status = if (vkJson.optBoolean("ok") && rgbaOk && yuvOk && camAhb > 0) {
            ExperimentStatus.PASS
        } else {
            ExperimentStatus.LIMITED
        }
        return Triple(status, headline, json)
    }

    private fun runExp05UfsAndNeon(profile: PerformanceProfile): Triple<ExperimentStatus, String, JSONObject> {
        val totalMb = when (profile) {
            PerformanceProfile.BALANCED -> 256
            PerformanceProfile.OVERDRIVE -> 512
            PerformanceProfile.COOLER_MAX -> 1024
        }
        val neon4k = JSONObject(BistaNativeBridge.runNeonRawCompressionBenchmark(3840, 2160, 20))
        val neon8k = JSONObject(BistaNativeBridge.runNeonRawCompressionBenchmark(7680, 4320, 6))
        val ufs = JSONObject(BistaNativeBridge.runUfsStorageStressTest(context.cacheDir.absolutePath, totalMb, 16))

        val ufsMBs = ufs.optDouble("sustainedWriteWithSyncMBs", 0.0)
        val neon4kFps = neon4k.optDouble("maxSustainableFps", 0.0)
        val ratio = neon4k.optDouble("compressionRatioPct", 100.0)

        val json = JSONObject().apply {
            put("profile", profile.name)
            put("neon4kCompression", neon4k)
            put("neon8kCompression", neon8k)
            put("ufs41WriteStress", ufs)
        }
        val headline = "UFS %.0f MB/s | NEON 4K %.0f fps (圧縮%.0f%%)".format(ufsMBs, neon4kFps, ratio)
        val status = if (ufsMBs >= 380.0 && neon4kFps >= 60.0) ExperimentStatus.PASS else ExperimentStatus.LIMITED
        return Triple(status, headline, json)
    }

    private fun runExp06CodecAndAndroid17Video(): Triple<ExperimentStatus, String, JSONObject> {
        val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
        val targetMimes = listOf(
            MediaFormat.MIMETYPE_VIDEO_HEVC,
            MediaFormat.MIMETYPE_VIDEO_AVC,
            MediaFormat.MIMETYPE_VIDEO_AV1,
            MediaFormat.MIMETYPE_VIDEO_VVC
        )
        val encoders = JSONArray()
        var hevcMaxW = 0
        var hevcMaxH = 0
        var hevcSupportsCq = false
        var hasVvcEncoder = false
        var hasVvcDecoder = false

        for (info in codecList.codecInfos) {
            for (mime in info.supportedTypes) {
                if (mime.equals(MediaFormat.MIMETYPE_VIDEO_VVC, ignoreCase = true)) {
                    if (info.isEncoder) hasVvcEncoder = true else hasVvcDecoder = true
                }
                if (!info.isEncoder || targetMimes.none { it.equals(mime, ignoreCase = true) }) continue
                try {
                    val caps = info.getCapabilitiesForType(mime)
                    val vCaps = caps.videoCapabilities ?: continue
                    val eCaps = caps.encoderCapabilities
                    val cq = eCaps?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ) ?: false
                    val wRange = vCaps.supportedWidths
                    val hRange = vCaps.supportedHeights
                    val fps4k = try {
                        if (vCaps.isSizeSupported(3840, 2160)) vCaps.getSupportedFrameRatesFor(3840, 2160).upper else 0.0
                    } catch (_: Throwable) { 0.0 }
                    val fps8k = try {
                        if (vCaps.isSizeSupported(7680, 4320)) vCaps.getSupportedFrameRatesFor(7680, 4320).upper else 0.0
                    } catch (_: Throwable) { 0.0 }

                    if (mime.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) && info.isHardwareAccelerated) {
                        if (wRange.upper > hevcMaxW) {
                            hevcMaxW = wRange.upper
                            hevcMaxH = hRange.upper
                        }
                        if (cq) hevcSupportsCq = true
                    }

                    encoders.put(JSONObject().apply {
                        put("name", info.name)
                        put("mime", mime)
                        put("hwAccelerated", info.isHardwareAccelerated)
                        put("maxWidth", wRange.upper)
                        put("maxHeight", hRange.upper)
                        put("maxBitrateMbps", vCaps.bitrateRange.upper / 1_000_000.0)
                        put("max4kFps", fps4k)
                        put("max8kFps", fps8k)
                        put("supportsCQ", cq)
                    })
                } catch (_: Throwable) {}
            }
        }

        // Android 17 Eclipsa Video (SMPTE 2094-50) DynamicRangeProfiles check
        val rearId = findCameraByFacing(CameraCharacteristics.LENS_FACING_BACK) ?: "0"
        val cc = cameraManager.getCameraCharacteristics(rearId)
        val drProfiles = cc.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)
        val supportedDr = JSONArray()
        var hasEclipsa = false
        drProfiles?.supportedProfiles?.forEach { p ->
            val label = drProfileName(p)
            supportedDr.put(label)
            if (p == DynamicRangeProfiles.HLG10_SMPTE_2094_50 ||
                p == DynamicRangeProfiles.HDR10_SMPTE_2094_50 ||
                p == DynamicRangeProfiles.HDR10_PLUS_SMPTE_2094_50
            ) {
                hasEclipsa = true
            }
        }

        val json = JSONObject().apply {
            put("hevcHwMaxSize", "${hevcMaxW}x${hevcMaxH}")
            put("hevcHwSupportsCQ", hevcSupportsCq)
            put("vvcEncoder", hasVvcEncoder)
            put("vvcDecoder", hasVvcDecoder)
            put("eclipsaSmpte2094_50Supported", hasEclipsa)
            put("rearDynamicRangeProfiles", supportedDr)
            put("recommended10BitProfile", cc.get(CameraCharacteristics.REQUEST_RECOMMENDED_TEN_BIT_DYNAMIC_RANGE_PROFILE)?.let { drProfileName(it) } ?: "none")
            put("encoders", encoders)
        }
        val headline = "HEVC上限 ${hevcMaxW}x${hevcMaxH} | CQ=$hevcSupportsCq | Eclipsa=$hasEclipsa | VVC(Dec=$hasVvcDecoder/Enc=$hasVvcEncoder)"
        return Triple(ExperimentStatus.PASS, headline, json)
    }

    private fun runExp07AdrenoAndAdpf(profile: PerformanceProfile): Triple<ExperimentStatus, String, JSONObject> {
        val iters = when (profile) {
            PerformanceProfile.BALANCED -> 20
            PerformanceProfile.OVERDRIVE -> 40
            PerformanceProfile.COOLER_MAX -> 60
        }
        val thermBefore = powerManager.currentThermalStatus
        val headroomBefore = try { powerManager.getThermalHeadroom(10) } catch (_: Throwable) { -1f }

        val adpf = JSONObject(BistaNativeBridge.probeAdpfAndCpu())
        val gpu4k = JSONObject(BistaNativeBridge.runVulkanComputeBenchmark(3840, 2160, iters))

        val thermAfter = powerManager.currentThermalStatus
        val headroomAfter = try { powerManager.getThermalHeadroom(10) } catch (_: Throwable) { -1f }

        val gpuMs = gpu4k.optJSONObject("gpuTimestampMs")?.optDouble("avg", 0.0) ?: 0.0
        val wallMs = gpu4k.optJSONObject("wallClockMs")?.optDouble("avg", 0.0) ?: 0.0
        val effectiveMs = if (gpuMs > 0.01) gpuMs else wallMs
        val maxFps = gpu4k.optDouble("theoreticalMaxFps", 0.0)

        val json = JSONObject().apply {
            put("adpfAndCpu", adpf)
            put("vulkan4kDirectLogWarpBench", gpu4k)
            put("thermalBefore", thermBefore)
            put("thermalAfter", thermAfter)
            put("thermalHeadroom10sBefore", headroomBefore)
            put("thermalHeadroom10sAfter", headroomAfter)
        }
        val headline = "${gpu4k.optString("gpuName")} | 4K DirectLog %.2f ms (%.0f fps) | ADPF=${adpf.optBoolean("adpfSessionCreated")}".format(effectiveMs, maxFps)
        val status = if (gpu4k.optBoolean("ok") && effectiveMs < 16.6) ExperimentStatus.PASS else ExperimentStatus.LIMITED
        return Triple(status, headline, json)
    }

    private fun runExp08HexagonNpu(): Triple<ExperimentStatus, String, JSONObject> {
        val pm = context.packageManager
        val hasNpuFeature = pm.hasSystemFeature(PackageManager.FEATURE_NEURAL_PROCESSING_UNIT)

        val probePaths = listOf(
            "/vendor/lib64/libQnnHtp.so",
            "/vendor/lib64/libQnnHtpPrepare.so",
            "/vendor/lib64/libQnnSystem.so",
            "/vendor/lib64/libcdsprpc.so",
            "/vendor/lib64/libadsprpc.so",
            "/dev/fastrpc-cdsp",
            "/dev/fastrpc-cdsp-secure"
        )
        val artifacts = JSONObject()
        var foundCount = 0
        for (p in probePaths) {
            val f = File(p)
            val exists = f.exists()
            if (exists) foundCount++
            artifacts.put(p, JSONObject().apply {
                put("exists", exists)
                put("canRead", f.canRead())
            })
        }

        val json = JSONObject().apply {
            put("android17FeatureNpu", hasNpuFeature)
            put("socModel", Build.SOC_MODEL)
            put("socManufacturer", Build.SOC_MANUFACTURER)
            put("qnnAndFastRpcNodes", artifacts)
        }
        val headline = "FEATURE_NPU=$hasNpuFeature | SoC=${Build.SOC_MODEL} | QNN/CDSP検出=$foundCount/${probePaths.size}"
        val status = if (hasNpuFeature || foundCount > 0) ExperimentStatus.PASS else ExperimentStatus.LIMITED
        return Triple(status, headline, json)
    }

    private fun runExp09HighFpsAnd8kRoi(): Triple<ExperimentStatus, String, JSONObject> {
        val rearId = findCameraByFacing(CameraCharacteristics.LENS_FACING_BACK) ?: "0"
        val cc = cameraManager.getCameraCharacteristics(rearId)
        val map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val maxMap = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)

        val hfrEntries = JSONArray()
        var max1080Fps = 0
        var max4kFps = 0
        map?.highSpeedVideoSizes?.forEach { sz ->
            val ranges = map.getHighSpeedVideoFpsRangesFor(sz)
            val rangeStrs = JSONArray()
            ranges.forEach { r ->
                rangeStrs.put("${r.lower}-${r.upper}")
                if (sz.width >= 1920 && sz.height >= 1080 && r.upper > max1080Fps) max1080Fps = r.upper
                if (sz.width >= 3840 && sz.height >= 2160 && r.upper > max4kFps) max4kFps = r.upper
            }
            hfrEntries.put(JSONObject().apply {
                put("size", "${sz.width}x${sz.height}")
                put("fpsRanges", rangeStrs)
            })
        }

        // Check standard video fps ranges + 8K/50MP min frame duration
        val stdFpsRanges = JSONArray()
        cc.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.forEach { r ->
            stdFpsRanges.put("${r.lower}-${r.upper}")
        }

        val has239Roi = map?.getOutputSizes(ImageFormat.YUV_420_888)?.any { it.width >= 3840 && it.height in 1400..1700 } ?: false
        val maxResSizes = maxMap?.getOutputSizes(ImageFormat.RAW_SENSOR) ?: maxMap?.getOutputSizes(ImageFormat.YUV_420_888)
        val native8kCapableSize = maxResSizes?.firstOrNull { it.width >= 7680 && it.height >= 4320 }
        val native8kFps = if (native8kCapableSize != null && maxMap != null) {
            val dur = maxMap.getOutputMinFrameDuration(ImageFormat.YUV_420_888, native8kCapableSize)
            if (dur > 0) 1e9 / dur else 0.0
        } else 0.0

        val json = JSONObject().apply {
            put("rearId", rearId)
            put("maxHfr1080pFps", max1080Fps)
            put("maxHfr4kFps", max4kFps)
            put("highSpeedVideoConfigs", hfrEntries)
            put("standardTargetFpsRanges", stdFpsRanges)
            put("has239CinemascopeSize", has239Roi)
            put("native8kSensorStream", native8kCapableSize?.toString() ?: "none(Use Path B: 4K60 RAW Temporal VSR -> 8K)")
            put("native8kMaxFps", native8kFps)
        }
        val headline = "HFR 1080p=${max1080Fps}fps | HFR 4K=${max4kFps}fps | 8K生ストリーム=${native8kCapableSize ?: "VSR経路"}"
        return Triple(if (max1080Fps >= 120) ExperimentStatus.PASS else ExperimentStatus.LIMITED, headline, json)
    }

    private suspend fun runExp10PixelShiftLraOis(): Triple<ExperimentStatus, String, JSONObject> {
        val vibMgr = context.getSystemService(VibratorManager::class.java)
        val vib = vibMgr.defaultVibrator
        val hasAmp = vib.hasAmplitudeControl()
        val resonantHz = vib.resonantFrequency
        val qFactor = vib.qFactor
        val primSupport = vib.arePrimitivesSupported(
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
            VibrationEffect.Composition.PRIMITIVE_TICK,
            VibrationEffect.Composition.PRIMITIVE_CLICK
        )

        val rearId = findCameraByFacing(CameraCharacteristics.LENS_FACING_BACK) ?: "0"
        val cc = cameraManager.getCameraCharacteristics(rearId)
        val oisDataModes = cc.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_OIS_DATA_MODES)?.toList() ?: emptyList()
        val oisDataSupported = oisDataModes.contains(CameraMetadata.STATISTICS_OIS_DATA_MODE_ON)

        // Fire 5 ultra-low-amplitude micro-pulses while sampling high-rate IMU to measure micro-displacement & settle time
        val sm = context.getSystemService(SensorManager::class.java)
        val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val accel = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        val pulseResults = JSONArray()
        val scales = listOf(0.05f, 0.10f, 0.15f, 0.20f, 0.25f)
        if (vib.hasVibrator() && gyro != null) {
            for (scale in scales) {
                var peakGyro = 0.0
                var peakAccel = 0.0
                var lastExcitedNs = 0L
                val startNs = SystemClock.elapsedRealtimeNanos()
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(ev: SensorEvent) {
                        val mag = sqrt(
                            (ev.values[0] * ev.values[0] + ev.values[1] * ev.values[1] + ev.values[2] * ev.values[2]).toDouble()
                        )
                        if (ev.sensor.type == Sensor.TYPE_GYROSCOPE) {
                            if (mag > peakGyro) peakGyro = mag
                            if (mag > 0.015) lastExcitedNs = SystemClock.elapsedRealtimeNanos()
                        } else {
                            if (mag > peakAccel) peakAccel = mag
                        }
                    }
                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
                }
                sm.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_FASTEST)
                if (accel != null) sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_FASTEST)
                delay(40)
                if (primSupport[0]) {
                    val eff = VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, scale)
                        .compose()
                    vib.vibrate(eff)
                } else if (hasAmp) {
                    val amp = (scale * 255).toInt().coerceIn(1, 255)
                    vib.vibrate(VibrationEffect.createOneShot(4, amp))
                }
                delay(140)
                sm.unregisterListener(listener)
                val settleMs = if (lastExcitedNs > startNs) (lastExcitedNs - startNs) / 1e6 else 0.0
                pulseResults.put(JSONObject().apply {
                    put("amplitudeScale", scale)
                    put("peakGyroRadS", "%.4f".format(peakGyro).toDouble())
                    put("peakAccelMS2", "%.4f".format(peakAccel).toDouble())
                    put("settleMs", "%.1f".format(settleMs).toDouble())
                })
                delay(60)
            }
        }

        val safeResonantHz: Any = if (resonantHz.isFinite()) resonantHz.toDouble() else JSONObject.NULL
        val safeQFactor: Any = if (qFactor.isFinite()) qFactor.toDouble() else JSONObject.NULL
        val json = JSONObject().apply {
            put("hasVibrator", vib.hasVibrator())
            put("hasAmplitudeControl", hasAmp)
            put("resonantFrequencyHz", safeResonantHz)
            put("qFactor", safeQFactor)
            put("primitivesSupported", JSONObject().apply {
                put("LOW_TICK", primSupport[0])
                put("TICK", primSupport[1])
                put("CLICK", primSupport[2])
            })
            put("oisDataModeOnSupported", oisDataSupported)
            put("lraMicroDitheringSweep", pulseResults)
        }
        val resLabel = if (resonantHz.isFinite()) "%.0fHz".format(resonantHz) else "N/A"
        val headline = "LRA共振=$resLabel Amp=$hasAmp LOW_TICK=${primSupport[0]} | OIS_DATA=$oisDataSupported"
        return Triple(if (vib.hasVibrator()) ExperimentStatus.PASS else ExperimentStatus.LIMITED, headline, json)
    }

    private suspend fun runExp11HyperGimbalSync(): Triple<ExperimentStatus, String, JSONObject> = coroutineScope {
        val rearId = findCameraByFacing(CameraCharacteristics.LENS_FACING_BACK) ?: "0"
        val cc = cameraManager.getCameraCharacteristics(rearId)
        val tsSource = cc.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ?: -1

        // 1) Standalone IMU rate
        val imuStandalone = JSONObject(BistaNativeBridge.runImuRateBenchmark(1200))

        // 2) Concurrent IMU rate WHILE Camera2 NDK stream is actively open (tests 800-1000Hz sensor-hub boost!)
        val (fmt, sz) = pickBestRawOrYuvStream(rearId)
        val camDeferred = async(Dispatchers.IO) {
            JSONObject(BistaNativeBridge.runNdkStreamBenchmark(rearId, fmt, sz.width, sz.height, 1800, false))
        }
        delay(250)
        val imuDuringCam = JSONObject(BistaNativeBridge.runImuRateBenchmark(1200))
        val camRes = camDeferred.await()

        val hzStandalone = imuStandalone.optDouble("measuredGyroHz", 0.0)
        val hzDuringCam = imuDuringCam.optDouble("measuredGyroHz", 0.0)
        val oisBatches = camRes.optInt("oisBatchesObserved", 0)
        val tsSourceName = if (tsSource == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME) "REALTIME(CLOCK_BOOTTIME_SYNC)" else "UNKNOWN($tsSource)"

        val json = JSONObject().apply {
            put("sensorTimestampSource", tsSourceName)
            put("imuStandalone", imuStandalone)
            put("imuDuringCamera2", imuDuringCam)
            put("cameraStreamDuringSync", camRes)
        }
        val headline = "Gyro単体=%.0fHz → Cam稼働=%.0fHz | OISバッチ=$oisBatches | $tsSourceName".format(hzStandalone, hzDuringCam)
        val status = if (hzDuringCam >= 380.0) ExperimentStatus.PASS else ExperimentStatus.LIMITED
        Triple(status, headline, json)
    }

    private fun runExp12Radiance32AndBxr(): Triple<ExperimentStatus, String, JSONObject> {
        val rearId = findCameraByFacing(CameraCharacteristics.LENS_FACING_BACK) ?: "0"
        val cc = cameraManager.getCameraCharacteristics(rearId)
        val expRange = cc.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val isoRange = cc.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val maxAnalogIso = cc.get(CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY) ?: 0
        val illum1 = cc.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1) ?: -1
        val illum2 = cc.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2) ?: -1
        val hasFwd1 = cc.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX1) != null
        val hasFwd2 = cc.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX2) != null

        val bracketSpanStops = if (expRange != null && expRange.lower > 0) {
            log2(expRange.upper.toDouble() / expRange.lower.toDouble())
        } else 0.0
        val bxrSelfTest = BxrDngSelfTest.runBinaryContainerSelfTest()

        val json = JSONObject().apply {
            put("exposureRangeNs", expRange?.let { "${it.lower}..${it.upper}" } ?: "null")
            put("exposureMinUs", expRange?.lower?.div(1000.0) ?: 0.0)
            put("exposureMaxSec", expRange?.upper?.div(1e9) ?: 0.0)
            put("exposureBracketSpanStops", "%.2f".format(bracketSpanStops).toDouble())
            put("isoRange", isoRange?.let { "${it.lower}..${it.upper}" } ?: "null")
            put("maxAnalogIso", maxAnalogIso)
            put("dualIlluminants", "$illum1 / $illum2")
            put("hasForwardMatrices", "$hasFwd1 / $hasFwd2")
            put("bxrAndDng17SelfTest", bxrSelfTest)
        }
        val ok = bxrSelfTest.optBoolean("bxrMagicValid") && bxrSelfTest.optBoolean("dng17Fp32LinearRawValid")
        val headline = "露出幅 %.1f stop (ISO %s) | .bxr & DNG1.7 FP32=%s".format(
            bracketSpanStops,
            isoRange?.toString() ?: "?",
            if (ok) "VALID" else "FAIL"
        )
        return Triple(if (ok) ExperimentStatus.PASS else ExperimentStatus.FAIL, headline, json)
    }

    private fun runExp13ConcurrentDualCamAndFgs(): Triple<ExperimentStatus, String, JSONObject> {
        val concurrentSets = cameraManager.concurrentCameraIds
        val concurrentArr = JSONArray()
        concurrentSets.forEach { set ->
            val inner = JSONArray()
            set.forEach { inner.put(it) }
            concurrentArr.put(inner)
        }

        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val totalRamGb = memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
        val availRamGb = memInfo.availMem / (1024.0 * 1024.0 * 1024.0)

        val fgsStats = BistaCaptureForegroundService.telemetry.value
        val json = JSONObject().apply {
            put("concurrentCameraCombinations", concurrentArr)
            put("supportsConcurrentMultiCam", concurrentSets.isNotEmpty())
            put("totalRamGB", "%.2f".format(totalRamGb).toDouble())
            put("availableRamGB", "%.2f".format(availRamGb).toDouble())
            put("recommendedPreRecordBufferMB", ((availRamGb * 1024) * 0.18).toInt().coerceIn(256, 1536))
            put("fgsLiveTelemetry", JSONObject().apply {
                put("isRunning", fgsStats.isRunning)
                put("elapsedSec", fgsStats.elapsedSec)
                put("totalFrames", fgsStats.totalFrames)
                put("screenOffFrames", fgsStats.screenOffFrames)
                put("silentSnapshotsTaken", fgsStats.silentSnapshotsTaken)
                put("measuredFps", fgsStats.measuredFps)
                put("thermalStatus", fgsStats.thermalStatus)
                put("thermalHeadroom10s", fgsStats.thermalHeadroom10s)
            })
        }
        val headline = "同時マルチカム=${concurrentSets.size}組 | 空きRAM %.1f/%.1fGB | 画面オフFGS=${fgsStats.screenOffFrames}f".format(
            availRamGb, totalRamGb
        )
        return Triple(if (concurrentSets.isNotEmpty()) ExperimentStatus.PASS else ExperimentStatus.LIMITED, headline, json)
    }

    private fun runExp14FrontOv20bExtreme(): Triple<ExperimentStatus, String, JSONObject> {
        val frontId = findCameraByFacing(CameraCharacteristics.LENS_FACING_FRONT)
            ?: return Triple(ExperimentStatus.FAIL, "フロントカメラ未検出", JSONObject().put("ok", false))

        val cc = cameraManager.getCameraCharacteristics(frontId)
        val map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val maxMap = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
        val active = cc.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)

        val yuvSizes = map?.getOutputSizes(ImageFormat.YUV_420_888) ?: emptyArray()
        val raw16Sizes = map?.getOutputSizes(ImageFormat.RAW_SENSOR) ?: emptyArray()
        val raw10Sizes = map?.getOutputSizes(ImageFormat.RAW10) ?: emptyArray()
        val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()
        val maxResRaw = maxMap?.getOutputSizes(ImageFormat.RAW_SENSOR) ?: emptyArray()

        val hasNative4kYuv = yuvSizes.any { it.width >= 3840 && it.height >= 2160 }
        val hasNative4kRaw = raw16Sizes.any { it.width >= 3840 && it.height >= 2160 } ||
            raw10Sizes.any { it.width >= 3840 && it.height >= 2160 }

        val (liveFmt, liveSz) = pickBestRawOrYuvStream(frontId)
        val frontLiveBench = JSONObject(
            BistaNativeBridge.runNdkStreamBenchmark(frontId, liveFmt, liveSz.width, liveSz.height, 1500, false)
        )

        // Inspect 3200 nits 12-bit pOLED display capabilities for Studio Softbox
        val dm = context.getSystemService(DisplayManager::class.java)
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val hdrCaps = display?.hdrCapabilities
        val maxLumNits = hdrCaps?.desiredMaxLuminance ?: -1f
        val hdrSdrRatio = display?.hdrSdrRatio ?: -1f
        val maxRefreshHz = display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f

        val json = JSONObject().apply {
            put("frontCameraId", frontId)
            put("activeArray", active?.let { "${it.width()}x${it.height()}" } ?: "null")
            put("hasNative4kYuv", hasNative4kYuv)
            put("hasNative4kRaw", hasNative4kRaw)
            put("maxYuvSize", yuvSizes.maxByOrNull { it.width * it.height }?.toString() ?: "none")
            put("maxJpegSize", jpegSizes.maxByOrNull { it.width * it.height }?.toString() ?: "none")
            put("maxRaw16Size", raw16Sizes.maxByOrNull { it.width * it.height }?.toString() ?: "none")
            put("maxRaw10Size", raw10Sizes.maxByOrNull { it.width * it.height }?.toString() ?: "none")
            put("maxResRawSizes", JSONArray(maxResRaw.map { it.toString() }))
            put("frontLiveStreamBench", frontLiveBench)
            put("displayStudioSoftbox", JSONObject().apply {
                put("desiredMaxLuminanceNits", maxLumNits)
                put("hdrSdrRatio", hdrSdrRatio)
                put("maxRefreshHz", maxRefreshHz)
                put("isHdr", display?.isHdr ?: false)
            })
        }
        val pathLabel = when {
            hasNative4kRaw -> "Path A: ネイティブ4K RAW"
            hasNative4kYuv -> "Path A: ネイティブ4K YUV"
            else -> "Path B: TAA-SR 4K超解像"
        }
        val headline = "OV20B(ID=$frontId) $pathLabel | 実測 %.1f fps | Display=%.0fHz HDR=%.1fx".format(
            frontLiveBench.optDouble("measuredFps", 0.0), maxRefreshHz, hdrSdrRatio
        )
        return Triple(
            if (frontLiveBench.optBoolean("ok")) ExperimentStatus.PASS else ExperimentStatus.LIMITED,
            headline,
            json
        )
    }

    private fun findCameraByFacing(facing: Int): String? {
        for (id in cameraManager.cameraIdList) {
            val cc = cameraManager.getCameraCharacteristics(id)
            if (cc.get(CameraCharacteristics.LENS_FACING) == facing) return id
        }
        return null
    }

    private fun pickBestRawOrYuvStream(cameraId: String): Pair<Int, Size> {
        val cc = cameraManager.getCameraCharacteristics(cameraId)
        val map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        if (map != null) {
            for (fmt in listOf(ImageFormat.RAW14, ImageFormat.RAW_SENSOR, ImageFormat.RAW10, ImageFormat.YUV_420_888)) {
                val sizes = map.getOutputSizes(fmt)
                if (!sizes.isNullOrEmpty()) {
                    val best = if (fmt == ImageFormat.YUV_420_888) {
                        sizes.firstOrNull { it.width == 3840 && it.height == 2160 }
                            ?: sizes.firstOrNull { it.width == 1920 && it.height == 1080 }
                            ?: sizes.maxBy { it.width * it.height }
                    } else {
                        sizes.maxBy { it.width * it.height }
                    }
                    return fmt to best
                }
            }
        }
        return ImageFormat.YUV_420_888 to Size(1920, 1080)
    }

    private fun facingLabel(facing: Int) = when (facing) {
        CameraCharacteristics.LENS_FACING_BACK -> "BACK"
        CameraCharacteristics.LENS_FACING_FRONT -> "FRONT"
        CameraCharacteristics.LENS_FACING_EXTERNAL -> "EXTERNAL"
        else -> "UNKNOWN($facing)"
    }

    private fun extensionName(ext: Int) = when (ext) {
        CameraExtensionCharacteristics.EXTENSION_AUTOMATIC -> "AUTOMATIC"
        CameraExtensionCharacteristics.EXTENSION_BOKEH -> "BOKEH"
        CameraExtensionCharacteristics.EXTENSION_FACE_RETOUCH -> "FACE_RETOUCH"
        CameraExtensionCharacteristics.EXTENSION_HDR -> "HDR"
        CameraExtensionCharacteristics.EXTENSION_NIGHT -> "NIGHT"
        else -> "VENDOR_EXT_$ext"
    }

    private fun drProfileName(profile: Long) = when (profile) {
        DynamicRangeProfiles.STANDARD -> "STANDARD"
        DynamicRangeProfiles.HLG10 -> "HLG10"
        DynamicRangeProfiles.HDR10 -> "HDR10"
        DynamicRangeProfiles.HDR10_PLUS -> "HDR10_PLUS"
        DynamicRangeProfiles.DOLBY_VISION_10B_HDR_OEM -> "DOLBY_VISION_10B_OEM"
        DynamicRangeProfiles.HLG10_SMPTE_2094_50 -> "ECLIPSA_HLG10_SMPTE_2094_50"
        DynamicRangeProfiles.HDR10_SMPTE_2094_50 -> "ECLIPSA_HDR10_SMPTE_2094_50"
        DynamicRangeProfiles.HDR10_PLUS_SMPTE_2094_50 -> "ECLIPSA_HDR10_PLUS_SMPTE_2094_50"
        DynamicRangeProfiles.DOLBY_VISION_10B_HDR_OEM_SMPTE_2094_50 -> "ECLIPSA_DV10_OEM_SMPTE_2094_50"
        else -> "PROFILE_$profile"
    }
}
