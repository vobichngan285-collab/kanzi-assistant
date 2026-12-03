package com.vobich.bluestar.visionarena

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

object ReportWriter {
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes)
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    fun write(
        context: Context,
        sceneId: String,
        groundTruth: String,
        imageFile: File,
        results: List<ModelResult>
    ): File {
        val date = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val reportDir = File(context.filesDir, "reports").apply { mkdirs() }
        val report = File(reportDir, "BlueStar_Arena_${date}.txt")
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memory)
        val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "unknown"
        val text = buildString {
            appendLine("BLUESTAR VISION ARENA REPORT")
            appendLine("schema_version=bluestar-vision-arena-report-0.1")
            appendLine("timestamp=${SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date())}")
            appendLine("scene_id=${sceneId.ifBlank { "UNSET" }}")
            appendLine("device_manufacturer=${Build.MANUFACTURER}")
            appendLine("device_model=${Build.MODEL}")
            appendLine("device_soc=$soc")
            appendLine("device_hardware=${Build.HARDWARE}")
            appendLine("android_release=${Build.VERSION.RELEASE}")
            appendLine("android_sdk=${Build.VERSION.SDK_INT}")
            appendLine("total_ram_mb=${memory.totalMem / (1024 * 1024)}")
            appendLine("available_ram_mb=${memory.availMem / (1024 * 1024)}")
            appendLine("image_file=${imageFile.name}")
            appendLine("image_bytes=${imageFile.length()}")
            appendLine("image_sha256=${sha256(imageFile)}")
            appendLine("ground_truth=${groundTruth.ifBlank { "NOT_PROVIDED" }}")
            appendLine("selected_model_count=${results.size}")
            val provenanceBytes = runCatching {
                context.assets.open("model_provenance.json").use { it.readBytes() }
            }.getOrNull()
            if (provenanceBytes != null) {
                appendLine("model_export_provenance_sha256=${sha256(provenanceBytes)}")
                appendLine("-- MODEL_EXPORT_PROVENANCE_JSON --")
                appendLine(String(provenanceBytes, Charsets.UTF_8))
                appendLine("-- END_MODEL_EXPORT_PROVENANCE_JSON --")
            }
            val provenanceModels = runCatching {
                provenanceBytes?.let { JSONObject(String(it, Charsets.UTF_8)).optJSONArray("models") }
            }.getOrNull()
            appendLine()
            results.forEachIndexed { index, result ->
                appendLine("===== MODEL_RESULT_${index + 1} =====")
                appendLine("model_id=${result.spec.id}")
                appendLine("model_name=${result.spec.displayName}")
                appendLine("runtime=${result.spec.runtime}")
                appendLine("model_file=${result.modelFile.name}")
                appendLine("model_bytes=${result.modelBytes}")
                appendLine("model_sha256=${result.modelSha256}")
                val expectedExportSha = (0 until (provenanceModels?.length() ?: 0))
                    .mapNotNull { provenanceModels?.optJSONObject(it) }
                    .firstOrNull { it.optString("file") == result.modelFile.name }
                    ?.optString("sha256").orEmpty()
                appendLine("expected_export_sha256=${expectedExportSha.ifBlank { "UNAVAILABLE" }}")
                val provenanceMatch = if (expectedExportSha.isBlank() || result.modelSha256.isBlank()) {
                    "UNAVAILABLE"
                } else {
                    expectedExportSha.equals(result.modelSha256, ignoreCase = true).toString()
                }
                appendLine("provenance_sha256_match=$provenanceMatch")
                appendLine("official_or_runtime_config=${result.spec.defaultConfig}")
                result.spec.labelsAsset?.let { assetName ->
                    val labelBytes = context.assets.open(assetName).use { it.readBytes() }
                    appendLine("labels_asset=$assetName")
                    appendLine("labels_sha256=${sha256(labelBytes)}")
                }
                if (result.spec.runtime == RuntimeKind.LITERT_LM) {
                    appendLine("vlm_prompt=${LiteRtLmRunner.ARENA_PROMPT}")
                }
                appendLine("backend=${result.backend}")
                appendLine("load_ms=${result.loadMs}")
                appendLine("preprocess_ms=${result.preprocessMs}")
                appendLine("inference_ms=${result.inferenceMs}")
                appendLine("postprocess_ms=${result.postprocessMs}")
                appendLine("first_text_ms=${result.firstTextMs}")
                appendLine("error=${result.error ?: "NONE"}")
                appendLine("-- RAW_MODEL_OUTPUT --")
                appendLine(result.rawText.ifBlank { "(empty)" })
                if (result.detections.isNotEmpty()) {
                    appendLine("-- DETECTIONS_STRUCTURED --")
                    result.detections.forEachIndexed { detectionIndex, detection ->
                        appendLine(
                            "${detectionIndex + 1}. class_id=${detection.classId}; label=${detection.label}; " +
                                "score=${detection.confidence}; box=[${detection.x1},${detection.y1},${detection.x2},${detection.y2}]"
                        )
                    }
                }
                appendLine("===== END_MODEL_RESULT =====")
                appendLine()
            }
            appendLine("END_OF_REPORT")
        }
        report.writeText(text, Charsets.UTF_8)
        return report
    }
}
