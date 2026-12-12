package com.bista.lab

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class ExportedLabReport(
    val uri: Uri?,
    val displayName: String,
    val jsonText: String
)

/**
 * Exports all Phase 0 real-device measurements (Exp-01..Exp-14) to Downloads/BISTA_Lab/
 * via MediaStore.Downloads (zero legacy storage permissions required on Android 17).
 */
object LabReportExporter {

    fun buildReportJson(
        results: Map<ExperimentId, ExperimentResult>,
        profile: PerformanceProfile,
        silentAudit: SilentAuditMark
    ): String {
        val root = JSONObject()
        root.put("schema", "bista.apex.lab.report.v1")
        root.put("generatedAtUtc", Instant.now().toString())
        root.put("performanceProfile", profile.name)
        root.put("exp01UserAuditoryVerdict", silentAudit.name)

        root.put("device", JSONObject().apply {
            put("manufacturer", Build.MANUFACTURER)
            put("brand", Build.BRAND)
            put("model", Build.MODEL)
            put("device", Build.DEVICE)
            put("board", Build.BOARD)
            put("hardware", Build.HARDWARE)
            put("socModel", Build.SOC_MODEL)
            put("socManufacturer", Build.SOC_MANUFACTURER)
            put("androidRelease", Build.VERSION.RELEASE)
            put("sdkInt", Build.VERSION.SDK_INT)
            put("sdkIntFull", Build.VERSION.SDK_INT_FULL)
            put("securityPatch", Build.VERSION.SECURITY_PATCH)
            put("buildDisplay", Build.DISPLAY)
            put("buildFingerprint", Build.FINGERPRINT)
            put("abis", Build.SUPPORTED_ABIS.joinToString(","))
        })

        val expObj = JSONObject()
        for (id in ExperimentId.entries) {
            val r = results[id]
            expObj.put(id.code, JSONObject().apply {
                put("title", id.title)
                put("status", r?.status?.name ?: ExperimentStatus.PENDING.name)
                put("headline", r?.headline ?: "PENDING")
                put("durationMs", r?.durationMs ?: 0L)
                put("timestampIso", r?.timestampIso ?: "")
                val parsed = try { JSONObject(r?.rawJson ?: "{}") } catch (_: Throwable) { JSONObject().put("raw", r?.rawJson) }
                put("data", parsed)
            })
        }
        root.put("experiments", expObj)
        return root.toString(2)
    }

    fun saveToDownloads(
        context: Context,
        results: Map<ExperimentId, ExperimentResult>,
        profile: PerformanceProfile,
        silentAudit: SilentAuditMark
    ): ExportedLabReport {
        val json = buildReportJson(results, profile, silentAudit)
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
            .withZone(ZoneOffset.UTC)
            .format(Instant.now())
        val filename = "bista_poco_f7_lab_$stamp.json"

        val cv = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, filename)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/BISTA_Lab")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
        if (uri != null) {
            resolver.openOutputStream(uri)?.use { os ->
                os.write(json.toByteArray(Charsets.UTF_8))
            }
            cv.clear()
            cv.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, cv, null, null)
        }
        return ExportedLabReport(uri = uri, displayName = filename, jsonText = json)
    }
}
