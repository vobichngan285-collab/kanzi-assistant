package com.vobich.bluestar.visionarena

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class RuntimeKind { ONNX_DETECTOR, LITERT_LM }

data class ModelSpec(
    val id: String,
    val displayName: String,
    val fileName: String,
    val runtime: RuntimeKind,
    val sourceUrl: String,
    val defaultConfig: String,
    val classCount: Int = 0,
    val labelsAsset: String? = null
)

data class Detection(
    val classId: Int,
    val label: String,
    val confidence: Float,
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float
)

data class ModelResult(
    val spec: ModelSpec,
    val modelFile: File,
    val modelSha256: String,
    val modelBytes: Long,
    val loadMs: Long = 0L,
    val preprocessMs: Long = 0L,
    val inferenceMs: Long = 0L,
    val postprocessMs: Long = 0L,
    val firstTextMs: Long = -1L,
    val backend: String = "",
    val rawText: String = "",
    val detections: List<Detection> = emptyList(),
    val error: String? = null
)

object ModelCatalog {
    const val RELEASE_URL = "https://github.com/vobichngan285-collab/kanzi-assistant/actions/workflows/bluestar-vision-arena-v001.yml?query=branch%3Aexp%2Fbluestar-vision-arena-v001-20261203"

    val specs = listOf(
        ModelSpec(
            id = "yoloe26n",
            displayName = "YOLOE-26n-seg-pf",
            fileName = "yoloe-26n-seg-pf.onnx",
            runtime = RuntimeKind.ONNX_DETECTOR,
            sourceUrl = RELEASE_URL,
            defaultConfig = "ONNX FP32 ≈14.9MiB; Ultralytics predict defaults: imgsz=640, conf=0.25, IoU=0.50, max_det=300; prompt-free"
            ,classCount = 4585,
            labelsAsset = "yoloe_labels.json"
        ),
        ModelSpec(
            id = "yolov8sworldv2",
            displayName = "YOLOv8s-Worldv2",
            fileName = "yolov8s-worldv2-arena.onnx",
            runtime = RuntimeKind.ONNX_DETECTOR,
            sourceUrl = RELEASE_URL,
            defaultConfig = "ONNX FP32 ≈48.1MiB; official checkpoint; baseline 86 prompts; Ultralytics defaults: conf=0.25, IoU=0.50, max_det=300",
            labelsAsset = "world_classes.json"
        ),
        ModelSpec(
            id = "yolov8sworldv2promptfix",
            displayName = "YOLOv8s-Worldv2（扩展90类）",
            fileName = "yolov8s-worldv2-arena-promptfix.onnx",
            runtime = RuntimeKind.ONNX_DETECTOR,
            sourceUrl = RELEASE_URL,
            defaultConfig = "ONNX FP32 ≈48.1MiB; same official checkpoint; 90 prompts (86 + 4 added); imgsz=640, conf=0.25, IoU=0.50, max_det=300",
            labelsAsset = "world_classes_expanded.json"
        ),
        ModelSpec(
            id = "fastvlm05b",
            displayName = "FastVLM-0.5B",
            fileName = "FastVLM-0.5B.litertlm",
            runtime = RuntimeKind.LITERT_LM,
            sourceUrl = "https://huggingface.co/litert-community/FastVLM-0.5B",
            defaultConfig = "LiteRT-LM weight ≈1.1GB; model-card Android example: backend=CPU, visionBackend=GPU; shared Arena prompt"
        ),
        ModelSpec(
            id = "gemma4e2b",
            displayName = "Gemma 4 E2B-it",
            fileName = "gemma-4-E2B-it.litertlm",
            runtime = RuntimeKind.LITERT_LM,
            sourceUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm",
            defaultConfig = "LiteRT-LM weight ≈2.58GB; EngineConfig defaults: backend=CPU, visionBackend unset; shared Arena prompt"
        )
    )

    fun modelFile(context: Context, spec: ModelSpec): File =
        File(File(context.filesDir, "models").apply { mkdirs() }, spec.fileName)

    fun labels(context: Context, spec: ModelSpec): List<String> {
        val asset = spec.labelsAsset ?: return emptyList()
        val text = context.assets.open(asset).bufferedReader(Charsets.UTF_8).use { it.readText() }
        return if (asset.endsWith(".json")) {
            val trimmed = text.trim()
            if (trimmed.startsWith("[")) {
                val array = JSONArray(trimmed)
                (0 until array.length()).map { array.getString(it) }
            } else {
                val obj = JSONObject(trimmed)
                (0 until obj.length()).map { index -> obj.optString(index.toString(), "class_$index") }
            }
        } else emptyList()
    }
}
