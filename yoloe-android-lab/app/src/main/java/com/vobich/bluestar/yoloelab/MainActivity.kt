package com.vobich.bluestar.yoloelab

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val INPUT_SIZE = 640
private const val CLASS_COUNT = 4585
private const val LOW_THRESHOLD = 0.30f
private const val HIGH_THRESHOLD = 0.60f
private const val SAME_CLASS_NMS_IOU = 0.70f
private const val CROSS_CLASS_GROUP_IOU = 0.50f
private const val MAX_CLASSES_PER_ANCHOR = 5
private const val MAX_PRE_NMS_CANDIDATES = 20000
private const val MAX_POST_NMS_CANDIDATES = 1000
private const val MAX_PER_CLASS = 100

data class Detection(
    val classId: Int,
    val name: String,
    val confidence: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val anchorIndex: Int
)

data class DetectionGroup(
    val candidates: List<Detection>,
    val classCandidates: List<Detection>,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val state: String,
    val label: String
)

data class InferenceOutput(
    val annotated: Bitmap,
    val candidates: List<Detection>,
    val groups: List<DetectionGroup>,
    val rawCandidateCount: Long,
    val candidateTruncated: Boolean,
    val onnxMs: Long,
    val postprocessMs: Long,
    val rawShape: LongArray,
    val summary: String,
    val json: String
)

class YoloeRunner(private val context: Context) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions()
    private val session: OrtSession
    private val labels: Map<Int, String>
    private val inputName: String

    init {
        val modelFile = File(context.filesDir, "yoloe-26n-seg-pf-raw-multicandidate.onnx")
        if (!modelFile.exists() || modelFile.length() == 0L) {
            context.assets.open("yoloe-26n-seg-pf-raw-multicandidate.onnx").use { input ->
                FileOutputStream(modelFile).use { output -> input.copyTo(output) }
            }
        }
        val labelJson = context.assets.open("labels.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        val json = JSONObject(labelJson)
        val map = HashMap<Int, String>(json.length())
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            map[key.toInt()] = json.getString(key)
        }
        labels = map
        require(labels.size == CLASS_COUNT) { "类别词表数量异常：" + labels.size }
        session = environment.createSession(modelFile.absolutePath, options)
        inputName = session.inputNames.first()
    }

    fun infer(bitmap: Bitmap): InferenceOutput {
        val sourceWidth = bitmap.width
        val sourceHeight = bitmap.height
        val scale = min(INPUT_SIZE.toFloat() / sourceWidth, INPUT_SIZE.toFloat() / sourceHeight)
        val resizedWidth = (sourceWidth * scale).roundToInt()
        val resizedHeight = (sourceHeight * scale).roundToInt()
        val padLeft = ((INPUT_SIZE - resizedWidth) / 2.0f - 0.1f).roundToInt()
        val padTop = ((INPUT_SIZE - resizedHeight) / 2.0f - 0.1f).roundToInt()

        val inputBitmap = Bitmap.createBitmap(INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(inputBitmap)
        canvas.drawColor(Color.rgb(114, 114, 114))
        canvas.drawBitmap(
            bitmap,
            null,
            Rect(padLeft, padTop, padLeft + resizedWidth, padTop + resizedHeight),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        inputBitmap.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        inputBitmap.recycle()

        val planeSize = INPUT_SIZE * INPUT_SIZE
        val input = FloatArray(3 * planeSize)
        for (index in pixels.indices) {
            val color = pixels[index]
            input[index] = (color shr 16 and 0xFF) / 255.0f
            input[planeSize + index] = (color shr 8 and 0xFF) / 255.0f
            input[2 * planeSize + index] = (color and 0xFF) / 255.0f
        }

        val tensor = OnnxTensor.createTensor(
            environment,
            FloatBuffer.wrap(input),
            longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
        )

        var onnxMs = 0L
        var postprocessMs = 0L
        var rawShape = longArrayOf()
        var rawCandidateCount = 0L
        var candidateTruncated = false
        var finalCandidates: List<Detection> = emptyList()
        var groups: List<DetectionGroup> = emptyList()

        try {
            val inferenceStarted = SystemClock.elapsedRealtime()
            val result = session.run(mapOf(inputName to tensor))
            onnxMs = SystemClock.elapsedRealtime() - inferenceStarted
            result.use { outputs ->
                require(outputs.size() >= 2) {
                    "原始分割模型应输出预测张量和 mask prototype，实际输出数：" + outputs.size()
                }
                val prediction = outputs[0] as OnnxTensor
                rawShape = prediction.info.shape
                require(
                    rawShape.size == 3 &&
                        rawShape[0] == 1L &&
                        rawShape[1] >= (4 + CLASS_COUNT).toLong() &&
                        rawShape[2] > 0L
                ) {
                    "原始 YOLOE 输出形状异常：" + rawShape.contentToString()
                }
                val postStarted = SystemClock.elapsedRealtime()
                val extracted = extractMultiLabelCandidates(
                    prediction.floatBuffer.duplicate(),
                    rawShape,
                    sourceWidth,
                    sourceHeight,
                    scale,
                    padLeft,
                    padTop
                )
                rawCandidateCount = extracted.first
                candidateTruncated = extracted.second
                val nmsResult = classAwareNms(extracted.third)
                if (nmsResult.second) candidateTruncated = true
                val classAware = nmsResult.first
                if (classAware.size > MAX_POST_NMS_CANDIDATES) {
                    candidateTruncated = true
                    finalCandidates = classAware.sortedByDescending { it.confidence }
                        .take(MAX_POST_NMS_CANDIDATES)
                } else {
                    finalCandidates = classAware
                }
                groups = groupCandidates(finalCandidates)
                postprocessMs = SystemClock.elapsedRealtime() - postStarted
            }
        } finally {
            tensor.close()
        }

        val annotated = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        drawGroups(annotated, groups)
        val summary = buildSummary(
            sourceWidth,
            sourceHeight,
            rawShape,
            rawCandidateCount,
            candidateTruncated,
            finalCandidates,
            groups,
            onnxMs,
            postprocessMs
        )
        val jsonText = buildJson(
            sourceWidth,
            sourceHeight,
            rawShape,
            rawCandidateCount,
            candidateTruncated,
            finalCandidates,
            groups,
            onnxMs,
            postprocessMs
        )
        return InferenceOutput(
            annotated = annotated,
            candidates = finalCandidates,
            groups = groups,
            rawCandidateCount = rawCandidateCount,
            candidateTruncated = candidateTruncated,
            onnxMs = onnxMs,
            postprocessMs = postprocessMs,
            rawShape = rawShape,
            summary = summary,
            json = jsonText
        )
    }

    private fun extractMultiLabelCandidates(
        values: FloatBuffer,
        shape: LongArray,
        sourceWidth: Int,
        sourceHeight: Int,
        scale: Float,
        padLeft: Int,
        padTop: Int
    ): Triple<Long, Boolean, List<Detection>> {
        val channelCount = shape[1].toInt()
        val anchorCount = shape[2].toInt()
        val classStart = 4
        val candidateBuffer = ArrayList<Detection>()
        var rawCandidateCount = 0L
        var truncated = false

        for (anchor in 0 until anchorCount) {
            val centerX = values.get(anchor)
            val centerY = values.get(anchorCount + anchor)
            val width = values.get(2 * anchorCount + anchor)
            val height = values.get(3 * anchorCount + anchor)
            if (!centerX.isFinite() || !centerY.isFinite() ||
                !width.isFinite() || !height.isFinite() ||
                width <= 0f || height <= 0f) continue

            val topScores = FloatArray(MAX_CLASSES_PER_ANCHOR) { LOW_THRESHOLD - 0.0001f }
            val topIds = IntArray(MAX_CLASSES_PER_ANCHOR) { -1 }
            var aboveThreshold = 0

            for (classId in 0 until CLASS_COUNT) {
                val channel = classStart + classId
                if (channel >= channelCount) break
                val score = values.get(channel * anchorCount + anchor)
                if (!score.isFinite() || score < LOW_THRESHOLD) continue
                aboveThreshold++
                for (slot in 0 until MAX_CLASSES_PER_ANCHOR) {
                    if (score > topScores[slot]) {
                        for (move in MAX_CLASSES_PER_ANCHOR - 1 downTo slot + 1) {
                            topScores[move] = topScores[move - 1]
                            topIds[move] = topIds[move - 1]
                        }
                        topScores[slot] = score
                        topIds[slot] = classId
                        break
                    }
                }
            }

            rawCandidateCount += aboveThreshold.toLong()
            if (aboveThreshold > MAX_CLASSES_PER_ANCHOR) truncated = true

            for (slot in 0 until MAX_CLASSES_PER_ANCHOR) {
                val classId = topIds[slot]
                val score = topScores[slot]
                if (classId < 0 || score < LOW_THRESHOLD) continue

                val modelLeft = centerX - width / 2f
                val modelTop = centerY - height / 2f
                val modelRight = centerX + width / 2f
                val modelBottom = centerY + height / 2f
                val left = ((modelLeft - padLeft) / scale).coerceIn(0f, sourceWidth.toFloat())
                val top = ((modelTop - padTop) / scale).coerceIn(0f, sourceHeight.toFloat())
                val right = ((modelRight - padLeft) / scale).coerceIn(0f, sourceWidth.toFloat())
                val bottom = ((modelBottom - padTop) / scale).coerceIn(0f, sourceHeight.toFloat())
                if (right <= left || bottom <= top) continue

                candidateBuffer += Detection(
                    classId = classId,
                    name = labels[classId] ?: "class_" + classId,
                    confidence = score,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    anchorIndex = anchor
                )
            }
        }

        if (candidateBuffer.size > MAX_PRE_NMS_CANDIDATES) {
            truncated = true
            val bounded = candidateBuffer.sortedByDescending { it.confidence }
                .take(MAX_PRE_NMS_CANDIDATES)
            return Triple(rawCandidateCount, truncated, bounded)
        }
        return Triple(rawCandidateCount, truncated, candidateBuffer)
    }

    private fun classAwareNms(candidates: List<Detection>): Pair<List<Detection>, Boolean> {
        val kept = ArrayList<Detection>()
        var truncated = false
        val byClass = candidates.groupBy { it.classId }
        for (classCandidates in byClass.values) {
            val ordered = classCandidates.sortedByDescending { it.confidence }
            val classKept = ArrayList<Detection>()
            for (candidate in ordered) {
                var suppressed = false
                for (existing in classKept) {
                    if (intersectionOverUnion(candidate, existing) > SAME_CLASS_NMS_IOU) {
                        suppressed = true
                        break
                    }
                }
                if (!suppressed) {
                    classKept += candidate
                    if (classKept.size >= MAX_PER_CLASS) {
                        if (ordered.size > classKept.size) truncated = true
                        break
                    }
                }
            }
            kept.addAll(classKept)
        }
        return Pair(kept.sortedByDescending { it.confidence }, truncated)
    }

    private fun groupCandidates(candidates: List<Detection>): List<DetectionGroup> {
        if (candidates.isEmpty()) return emptyList()
        val parent = IntArray(candidates.size) { it }

        fun find(value: Int): Int {
            var current = value
            while (parent[current] != current) {
                parent[current] = parent[parent[current]]
                current = parent[current]
            }
            return current
        }

        fun union(first: Int, second: Int) {
            val rootA = find(first)
            val rootB = find(second)
            if (rootA != rootB) parent[rootB] = rootA
        }

        for (first in candidates.indices) {
            for (second in first + 1 until candidates.size) {
                if (intersectionOverUnion(candidates[first], candidates[second]) > CROSS_CLASS_GROUP_IOU) {
                    union(first, second)
                }
            }
        }

        val components = LinkedHashMap<Int, MutableList<Detection>>()
        for (index in candidates.indices) {
            components.getOrPut(find(index)) { ArrayList() }.add(candidates[index])
        }

        return components.values.map { members ->
            val byClass = members.groupBy { it.classId }
                .values
                .map { sameClass -> sameClass.maxBy { it.confidence } }
                .sortedByDescending { it.confidence }
            val state = when {
                byClass.size > 1 -> "AMBIGUOUS"
                byClass.first().confidence >= HIGH_THRESHOLD -> "HIGH_SINGLE"
                else -> "LOW_SINGLE"
            }
            val label = when (state) {
                "HIGH_SINGLE" -> "高置信候选：" + byClass.first().name + " " + percent(byClass.first().confidence)
                "LOW_SINGLE" -> "疑似目标：" + byClass.first().name + " " + percent(byClass.first().confidence)
                else -> "识别有歧义：" + byClass.take(4).joinToString(" / ") {
                    it.name + " " + percent(it.confidence)
                }
            }
            DetectionGroup(
                candidates = members.sortedByDescending { it.confidence },
                classCandidates = byClass,
                left = members.minOf { it.left },
                top = members.minOf { it.top },
                right = members.maxOf { it.right },
                bottom = members.maxOf { it.bottom },
                state = state,
                label = label
            )
        }.sortedByDescending { group -> group.classCandidates.first().confidence }
    }

    private fun intersectionOverUnion(first: Detection, second: Detection): Float {
        val left = max(first.left, second.left)
        val top = max(first.top, second.top)
        val right = min(first.right, second.right)
        val bottom = min(first.bottom, second.bottom)
        val intersection = max(0f, right - left) * max(0f, bottom - top)
        val areaFirst = max(0f, first.right - first.left) * max(0f, first.bottom - first.top)
        val areaSecond = max(0f, second.right - second.left) * max(0f, second.bottom - second.top)
        val union = areaFirst + areaSecond - intersection
        return if (union > 0f) intersection / union else 0f
    }

    private fun percent(value: Float): String = (value * 100f).roundToInt().toString() + "%"

    private fun drawGroups(bitmap: Bitmap, groups: List<DetectionGroup>) {
        val canvas = Canvas(bitmap)
        val scale = max(bitmap.width, bitmap.height) / 900f
        val stroke = max(2f, 3f * scale)
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = max(22f, 26f * scale)
            style = Paint.Style.FILL
            setShadowLayer(3f, 1f, 1f, Color.BLACK)
        }
        val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        for (group in groups) {
            val color = when (group.state) {
                "HIGH_SINGLE" -> Color.rgb(0, 160, 85)
                "LOW_SINGLE" -> Color.rgb(20, 110, 190)
                else -> Color.rgb(220, 135, 0)
            }
            boxPaint.color = color
            backgroundPaint.color = color
            canvas.drawRect(
                RectF(group.left, group.top, group.right, group.bottom),
                boxPaint
            )
            val label = group.label
            val baseline = max(textPaint.textSize, group.top - 7f)
            val desiredWidth = textPaint.measureText(label) + 16f
            val labelWidth = min(desiredWidth, max(1f, bitmap.width - group.left))
            val labelTop = max(0f, baseline - textPaint.textSize - 8f)
            canvas.drawRect(
                group.left,
                labelTop,
                group.left + labelWidth,
                baseline + 5f,
                backgroundPaint
            )
            canvas.save()
            canvas.clipRect(group.left, labelTop, group.left + labelWidth, baseline + 8f)
            canvas.drawText(label, group.left + 8f, baseline, textPaint)
            canvas.restore()
        }
    }

    private fun buildSummary(
        sourceWidth: Int,
        sourceHeight: Int,
        rawShape: LongArray,
        rawCandidateCount: Long,
        candidateTruncated: Boolean,
        candidates: List<Detection>,
        groups: List<DetectionGroup>,
        onnxMs: Long,
        postprocessMs: Long
    ): String {
        return buildString {
            appendLine("模型：yoloe-26n-seg-pf.pt（官方原版导出）")
            appendLine("输出：raw one-to-many / nms=None / Android 多类别候选解码")
            appendLine("阈值：low=0.30 / high=0.60")
            appendLine("同类 NMS IoU=0.70；跨类别候选分组 IoU>0.50（不互相删除）")
            appendLine("输入： " + sourceWidth + " × " + sourceHeight)
            appendLine("原始输出形状： " + rawShape.contentToString())
            appendLine("ONNX 推理： " + onnxMs + " ms")
            appendLine("手机端后处理： " + postprocessMs + " ms")
            appendLine("阈值以上原始类别候选： " + rawCandidateCount)
            appendLine("同类 NMS 后保留候选： " + candidates.size)
            appendLine("物体候选组： " + groups.size)
            if (candidateTruncated) {
                appendLine("注意：候选数量触发安全上限，JSON 中标记 candidate_truncated=true。")
            }
            appendLine()
            if (groups.isEmpty()) {
                appendLine("未检出置信度达到 0.30 的类别候选。")
            } else {
                groups.forEachIndexed { index, group ->
                    appendLine((index + 1).toString() + ". " + group.label)
                    group.classCandidates.take(5).forEach { candidate ->
                        appendLine(
                            "   - " + candidate.name + " " + percent(candidate.confidence) +
                                "  box=[" + formatBox(candidate) + "]"
                        )
                    }
                }
            }
            appendLine()
            appendLine("说明：分数是模型置信度，不等同于校准后的真实概率；多类别组不强行选最高分。")
        }
    }

    private fun formatBox(detection: Detection): String {
        return String.format(
            Locale.US,
            "%.1f,%.1f,%.1f,%.1f",
            detection.left,
            detection.top,
            detection.right,
            detection.bottom
        )
    }

    private fun buildJson(
        sourceWidth: Int,
        sourceHeight: Int,
        rawShape: LongArray,
        rawCandidateCount: Long,
        candidateTruncated: Boolean,
        candidates: List<Detection>,
        groups: List<DetectionGroup>,
        onnxMs: Long,
        postprocessMs: Long
    ): String {
        val root = JSONObject()
        root.put("schema_version", "bluestar-yoloe-multicandidate-0.0.3")
        root.put("model", "yoloe-26n-seg-pf.pt")
        root.put("export_mode", "raw_one_to_many_nms_none")
        root.put("image_width", sourceWidth)
        root.put("image_height", sourceHeight)
        root.put("raw_output_shape", JSONArray(rawShape.toList()))
        root.put("onnx_inference_ms", onnxMs)
        root.put("mobile_postprocess_ms", postprocessMs)
        root.put("low_threshold", LOW_THRESHOLD.toDouble())
        root.put("high_threshold", HIGH_THRESHOLD.toDouble())
        root.put("same_class_nms_iou", SAME_CLASS_NMS_IOU.toDouble())
        root.put("cross_class_group_iou", CROSS_CLASS_GROUP_IOU.toDouble())
        root.put("max_classes_per_anchor", MAX_CLASSES_PER_ANCHOR)
        root.put("raw_candidate_count_ge_low_threshold", rawCandidateCount)
        root.put("retained_candidate_count", candidates.size)
        root.put("object_group_count", groups.size)
        root.put("candidate_truncated", candidateTruncated)

        val candidateArray = JSONArray()
        for (candidate in candidates) {
            candidateArray.put(
                JSONObject()
                    .put("class_id", candidate.classId)
                    .put("name", candidate.name)
                    .put("confidence", candidate.confidence.toDouble())
                    .put("anchor_index", candidate.anchorIndex)
                    .put("xyxy", JSONArray(listOf(
                        candidate.left.toDouble(),
                        candidate.top.toDouble(),
                        candidate.right.toDouble(),
                        candidate.bottom.toDouble()
                    )))
            )
        }
        root.put("candidates_after_same_class_nms", candidateArray)

        val groupArray = JSONArray()
        for (group in groups) {
            val classArray = JSONArray()
            for (candidate in group.classCandidates) {
                classArray.put(
                    JSONObject()
                        .put("class_id", candidate.classId)
                        .put("name", candidate.name)
                        .put("confidence", candidate.confidence.toDouble())
                        .put("anchor_index", candidate.anchorIndex)
                        .put("xyxy", JSONArray(listOf(
                            candidate.left.toDouble(),
                            candidate.top.toDouble(),
                            candidate.right.toDouble(),
                            candidate.bottom.toDouble()
                        )))
                )
            }
            groupArray.put(
                JSONObject()
                    .put("state", group.state)
                    .put("label", group.label)
                    .put("group_xyxy", JSONArray(listOf(
                        group.left.toDouble(),
                        group.top.toDouble(),
                        group.right.toDouble(),
                        group.bottom.toDouble()
                    )))
                    .put("class_hypotheses", classArray)
                    .put("box_count", group.candidates.size)
            )
        }
        root.put("object_groups", groupArray)
        return root.toString(2)
    }

    override fun close() {
        runCatching { session.close() }
        runCatching { options.close() }
    }
}

class MainActivity : ComponentActivity() {
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var resultsText: TextView
    private lateinit var captureButton: Button
    private lateinit var galleryButton: Button
    private lateinit var cameraButton: Button
    private lateinit var copyJsonButton: Button
    private lateinit var root: LinearLayout
    private var resultImage: ImageView? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null
    private var lastJson: String = ""
    @Volatile private var runner: YoloeRunner? = null
    @Volatile private var modelReady = false
    @Volatile private var cameraReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        status.text = "正在加载官方 YOLOE-26n 多候选模型…"
        worker.execute {
            try {
                runner = YoloeRunner(this)
                modelReady = true
                runOnUiThread {
                    status.text = "官方原版模型已加载（4,585 类）\n多类别候选模式已启用。"
                    refreshButtons()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    status.text = "模型加载失败：" + t.message
                    resultsText.text = android.util.Log.getStackTraceString(t)
                    refreshButtons()
                }
            }
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 101)
        }
    }

    private fun buildUi() {
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 28, 20, 24)
        }
        scroll.addView(root)
        setContentView(scroll)

        fun label(text: String, size: Float = 16f): TextView {
            return TextView(this).apply {
                this.text = text
                textSize = size
                setTextColor(Color.BLACK)
                setPadding(0, 8, 0, 8)
                root.addView(this)
            }
        }

        label("蓝星 YOLOE-26n 多候选视觉实验 v0.0.3", 21f)
        label("官方原版 prompt-free · 4,585 类 · 本地离线推理", 14f)
        preview = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.widthPixels * 1.15f).roundToInt()
            )
            root.addView(this)
        }
        cameraButton = Button(this).apply {
            text = "启动后置摄像头"
            setOnClickListener { startCamera() }
            root.addView(this)
        }
        captureButton = Button(this).apply {
            text = "拍照识别"
            isEnabled = false
            setOnClickListener { captureAndInfer() }
            root.addView(this)
        }
        galleryButton = Button(this).apply {
            text = "从相册选择图片识别"
            isEnabled = false
            setOnClickListener { openGallery() }
            root.addView(this)
        }
        status = label("初始化中…", 15f)
        resultsText = label("识别结果会显示在这里。", 15f).apply {
            setTextIsSelectable(true)
            gravity = Gravity.START
        }
        Button(this).apply {
            text = "复制识别摘要"
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("YOLOE summary", resultsText.text))
                Toast.makeText(this@MainActivity, "识别摘要已复制", Toast.LENGTH_SHORT).show()
            }
            root.addView(this)
        }
        copyJsonButton = Button(this).apply {
            text = "复制完整候选 JSON（含坐标）"
            isEnabled = false
            setOnClickListener {
                if (lastJson.isNotBlank()) {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("YOLOE candidate JSON", lastJson))
                    Toast.makeText(this@MainActivity, "候选 JSON 已复制", Toast.LENGTH_SHORT).show()
                }
            }
            root.addView(this)
        }
    }

    private fun refreshButtons() {
        captureButton.isEnabled = modelReady && cameraReady
        galleryButton.isEnabled = modelReady
        cameraButton.isEnabled = !cameraReady
        copyJsonButton.isEnabled = lastJson.isNotBlank()
    }

    private fun startCamera() {
        if (cameraReady) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 101)
            return
        }
        status.text = "正在启动手机后置摄像头…"
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                val rotation = preview.display?.rotation ?: android.view.Surface.ROTATION_0
                val previewUseCase = Preview.Builder()
                    .setTargetRotation(rotation)
                    .build()
                    .also { it.setSurfaceProvider(preview.surfaceProvider) }
                val capture = ImageCapture.Builder()
                    .setTargetRotation(rotation)
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                provider.unbindAll()
                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    previewUseCase,
                    capture
                )
                imageCapture = capture
                cameraReady = true
                status.text = if (modelReady) "摄像头已就绪，可以拍照识别。" else "摄像头已就绪，模型仍在加载…"
                refreshButtons()
            } catch (t: Throwable) {
                status.text = "摄像头启动失败：" + t.message
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun decodeImage(uri: Uri): Bitmap {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    private fun captureAndInfer() {
        val capture = imageCapture ?: return
        captureButton.isEnabled = false
        status.text = "正在拍照…"
        val file = File(cacheDir, "yoloe-v003-capture-" + SystemClock.elapsedRealtime() + ".jpg")
        val output = ImageCapture.OutputFileOptions.Builder(file).build()
        capture.takePicture(
            output,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                    worker.execute {
                        try {
                            val bitmap = decodeImage(Uri.fromFile(file))
                            file.delete()
                            runOnUiThread { runInference(bitmap) }
                        } catch (t: Throwable) {
                            file.delete()
                            runOnUiThread {
                                status.text = "照片读取失败：" + t.message
                                refreshButtons()
                            }
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    status.text = "拍照失败：" + exception.message
                    refreshButtons()
                }
            }
        )
    }

    private fun openGallery() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, 102)
    }

    @Deprecated("Deprecated by Android; retained for document picker compatibility.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 102 || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        worker.execute {
            try {
                val bitmap = decodeImage(uri)
                runOnUiThread { runInference(bitmap) }
            } catch (t: Throwable) {
                runOnUiThread { status.text = "图片读取失败：" + t.message }
            }
        }
    }

    private fun runInference(bitmap: Bitmap) {
        captureButton.isEnabled = false
        galleryButton.isEnabled = false
        status.text = "YOLOE-26n 原始多类别候选推理中…"
        worker.execute {
            try {
                val model = runner ?: error("模型尚未加载")
                val output = model.infer(bitmap)
                runOnUiThread {
                    resultImage?.let { root.removeView(it) }
                    val imageView = ImageView(this).apply {
                        adjustViewBounds = true
                        setImageBitmap(output.annotated)
                    }
                    val imageIndex = root.indexOfChild(resultsText)
                    root.addView(imageView, imageIndex)
                    resultImage = imageView
                    lastJson = output.json
                    status.text = "识别完成：" + output.groups.size + " 组物体候选，ONNX " +
                        output.onnxMs + " ms，后处理 " + output.postprocessMs + " ms。"
                    resultsText.text = output.summary
                    refreshButtons()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    status.text = "推理失败：" + t.message
                    resultsText.text = android.util.Log.getStackTraceString(t)
                    refreshButtons()
                }
            } finally {
                bitmap.recycle()
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else if (requestCode == 101) {
            status.text = "未授予相机权限，仍可从相册选择图片测试。"
            refreshButtons()
        }
    }

    override fun onDestroy() {
        cameraProvider?.unbindAll()
        worker.execute { runCatching { runner?.close() } }
        worker.shutdown()
        super.onDestroy()
    }
}
