package com.vobich.bluestar.visionarena

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class YoloOnnxRunner(private val context: Context) {
    private val env = OrtEnvironment.getEnvironment()

    fun run(spec: ModelSpec, modelFile: File): ModelResult {
        val started = SystemClock.elapsedRealtime()
        val modelSha = ReportWriter.sha256(modelFile)
        val labels = ModelCatalog.labels(context, spec)
        require(labels.isNotEmpty()) { "缺少模型类别词表资产：${spec.labelsAsset}" }
        if (spec.classCount > 0) require(labels.size == spec.classCount) {
            "类别词表数量不匹配：expected=${spec.classCount}, actual=${labels.size}"
        }

        val loadStarted = SystemClock.elapsedRealtime()
        val options = OrtSession.SessionOptions()
        val session = env.createSession(modelFile.absolutePath, options)
        val loadMs = SystemClock.elapsedRealtime() - loadStarted
        val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(modelFile.parentFile!!.let { File(it.parentFile, "images/scene-current.img") })) {
            decoder, _, _ -> decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }

        var preprocessMs = 0L
        var inferenceMs = 0L
        var postprocessMs = 0L
        try {
            val prepStarted = SystemClock.elapsedRealtime()
            val sourceWidth = image.width
            val sourceHeight = image.height
            val scale = min(640f / sourceWidth, 640f / sourceHeight)
            val resizedWidth = (sourceWidth * scale).roundToInt()
            val resizedHeight = (sourceHeight * scale).roundToInt()
            val padLeft = ((640 - resizedWidth) / 2.0f - 0.1f).roundToInt()
            val padTop = ((640 - resizedHeight) / 2.0f - 0.1f).roundToInt()
            val inputBitmap = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(inputBitmap)
            canvas.drawColor(Color.rgb(114, 114, 114))
            canvas.drawBitmap(image, null, Rect(padLeft, padTop, padLeft + resizedWidth, padTop + resizedHeight), Paint(Paint.FILTER_BITMAP_FLAG))
            val pixels = IntArray(640 * 640)
            inputBitmap.getPixels(pixels, 0, 640, 0, 0, 640, 640)
            inputBitmap.recycle()
            val plane = 640 * 640
            val input = FloatArray(3 * plane)
            for (i in pixels.indices) {
                val p = pixels[i]
                input[i] = (p shr 16 and 0xFF) / 255.0f
                input[plane + i] = (p shr 8 and 0xFF) / 255.0f
                input[2 * plane + i] = (p and 0xFF) / 255.0f
            }
            preprocessMs = SystemClock.elapsedRealtime() - prepStarted

            val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, 640, 640))
            try {
                val inferStarted = SystemClock.elapsedRealtime()
                val outputs = session.run(mapOf(session.inputNames.first() to tensor))
                inferenceMs = SystemClock.elapsedRealtime() - inferStarted
                outputs.use { result ->
                    val prediction = result[0] as OnnxTensor
                    val shape = prediction.info.shape
                    require(shape.size == 3 && shape[0] == 1L) { "ONNX 输出形状异常：${shape.contentToString()}" }
                    val channelFirst = shape[1] < shape[2]
                    val channelCount = (if (channelFirst) shape[1] else shape[2]).toInt()
                    val anchorCount = (if (channelFirst) shape[2] else shape[1]).toInt()
                    val classCount = labels.size
                    require(channelCount >= 4 + classCount) {
                        "输出通道数不足：channels=$channelCount, classes=$classCount"
                    }
                    val raw = prediction.floatBuffer.duplicate()
                    val postStarted = SystemClock.elapsedRealtime()
                    val candidates = ArrayList<Detection>()
                    fun value(channel: Int, anchor: Int): Float {
                        val index = if (channelFirst) channel * anchorCount + anchor else anchor * channelCount + channel
                        return raw.get(index)
                    }
                    for (anchor in 0 until anchorCount) {
                        var bestClass = -1
                        var bestScore = 0f
                        for (classId in 0 until classCount) {
                            val score = value(4 + classId, anchor)
                            if (score > bestScore) {
                                bestScore = score
                                bestClass = classId
                            }
                        }
                        if (bestClass < 0 || bestScore < 0.25f) continue
                        val cx = value(0, anchor)
                        val cy = value(1, anchor)
                        val w = value(2, anchor)
                        val h = value(3, anchor)
                        val x1 = ((cx - w / 2f - padLeft) / scale).coerceIn(0f, sourceWidth.toFloat())
                        val y1 = ((cy - h / 2f - padTop) / scale).coerceIn(0f, sourceHeight.toFloat())
                        val x2 = ((cx + w / 2f - padLeft) / scale).coerceIn(0f, sourceWidth.toFloat())
                        val y2 = ((cy + h / 2f - padTop) / scale).coerceIn(0f, sourceHeight.toFloat())
                        if (x2 > x1 && y2 > y1) candidates.add(Detection(bestClass, labels[bestClass], bestScore, x1, y1, x2, y2))
                    }
                    val sorted = candidates.sortedByDescending { it.confidence }
                    val kept = ArrayList<Detection>()
                    for (candidate in sorted) {
                        var suppressed = false
                        for (prior in kept) {
                            if (prior.classId == candidate.classId && iou(prior, candidate) > 0.70f) {
                                suppressed = true
                                break
                            }
                        }
                        if (!suppressed) kept.add(candidate)
                        if (kept.size >= 300) break
                    }
                    postprocessMs = SystemClock.elapsedRealtime() - postStarted
                    val text = buildString {
                        append("检测数量：").append(kept.size).append('\n')
                        kept.take(100).forEachIndexed { index, d ->
                            append(index + 1).append(". ").append(d.label)
                                .append(" ").append((d.confidence * 100).roundToInt()).append("%")
                                .append(" box=[")
                                .append(d.x1.roundToInt()).append(",")
                                .append(d.y1.roundToInt()).append(",")
                                .append(d.x2.roundToInt()).append(",")
                                .append(d.y2.roundToInt()).append("]\n")
                        }
                    }
                    return ModelResult(
                        spec = spec,
                        modelFile = modelFile,
                        modelSha256 = modelSha,
                        modelBytes = modelFile.length(),
                        loadMs = loadMs,
                        preprocessMs = preprocessMs,
                        inferenceMs = inferenceMs,
                        postprocessMs = postprocessMs,
                        backend = "ONNX Runtime Android / default provider",
                        rawText = text,
                        detections = kept
                    )
                }
            } finally {
                tensor.close()
            }
        } finally {
            image.recycle()
            session.close()
            options.close()
        }
    }

    private fun iou(a: Detection, b: Detection): Float {
        val left = max(a.x1, b.x1)
        val top = max(a.y1, b.y1)
        val right = min(a.x2, b.x2)
        val bottom = min(a.y2, b.y2)
        val intersection = max(0f, right - left) * max(0f, bottom - top)
        val areaA = max(0f, a.x2 - a.x1) * max(0f, a.y2 - a.y1)
        val areaB = max(0f, b.x2 - b.x1) * max(0f, b.y2 - b.y1)
        return intersection / (areaA + areaB - intersection + 1e-6f)
    }
}
