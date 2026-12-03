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
import android.speech.tts.TextToSpeech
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
private const val MIN_TTS_GROUP_CONFIDENCE = 0.45f
private const val SAME_CLASS_NMS_IOU = 0.70f
private const val MAX_PRE_NMS_CANDIDATES = 20000
private const val MAX_POST_NMS_CANDIDATES = 1000
private const val MAX_PER_CLASS = 100

data class InferenceOutput(
    val annotated: Bitmap,
    val candidates: List<Detection>,
    val groups: List<DetectionGroup>,
    val sceneContextCandidates: List<Detection>,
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
        var sceneContextCandidates: List<Detection> = emptyList()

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
                val grouping = CandidatePolicy.groupCandidates(finalCandidates, sourceWidth, sourceHeight)
                groups = grouping.objectGroups
                sceneContextCandidates = grouping.sceneContextCandidates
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
            sceneContextCandidates,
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
            sceneContextCandidates,
            onnxMs,
            postprocessMs
        )
        return InferenceOutput(
            annotated = annotated,
            candidates = finalCandidates,
            groups = groups,
            sceneContextCandidates = sceneContextCandidates,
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
        val candidateBuffer = ArrayList<Detection>(1024)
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

            val modelLeft = centerX - width / 2f
            val modelTop = centerY - height / 2f
            val modelRight = centerX + width / 2f
            val modelBottom = centerY + height / 2f
            val left = ((modelLeft - padLeft) / scale).coerceIn(0f, sourceWidth.toFloat())
            val top = ((modelTop - padTop) / scale).coerceIn(0f, sourceHeight.toFloat())
            val right = ((modelRight - padLeft) / scale).coerceIn(0f, sourceWidth.toFloat())
            val bottom = ((modelBottom - padTop) / scale).coerceIn(0f, sourceHeight.toFloat())
            if (right <= left || bottom <= top) continue

            for (classId in 0 until CLASS_COUNT) {
                val channel = classStart + classId
                if (channel >= channelCount) break
                val score = values.get(channel * anchorCount + anchor)
                if (!score.isFinite() || score < LOW_THRESHOLD) continue
                rawCandidateCount++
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

        // 568 candidates were observed on the reference photo. Keep all normal
        // candidates; this cap is only an emergency memory guard for pathological frames.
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
                    if (CandidatePolicy.intersectionOverUnion(candidate, existing) > SAME_CLASS_NMS_IOU) {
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
                "VISUAL_SINGLE_HIGH" -> Color.rgb(0, 160, 85)
                "VISUAL_SINGLE_LOW" -> Color.rgb(20, 110, 190)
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
        sceneContextCandidates: List<Detection>,
        onnxMs: Long,
        postprocessMs: Long
    ): String {
        return buildString {
            appendLine("模型：yoloe-26n-seg-pf.pt（官方原版权重）")
            appendLine("输出：raw one-to-many / nms=None / Android 多类别候选解码")
            appendLine("阈值：low=0.30 / high=0.60")
            appendLine("同类 NMS IoU=0.70；物体分组 IoU>=0.50（seed-based，避免传递链合并）")
            appendLine("每个物体主候选上限：5 个不同类别；OCR 保留内部候选储备")
            appendLine("输入： " + sourceWidth + " × " + sourceHeight)
            appendLine("原始输出形状： " + rawShape.contentToString())
            appendLine("ONNX 推理： " + onnxMs + " ms")
            appendLine("YOLOE 手机端后处理： " + postprocessMs + " ms")
            appendLine("阈值以上原始类别候选： " + rawCandidateCount)
            appendLine("同类 NMS 后保留候选： " + candidates.size)
            appendLine("物体候选组： " + groups.size)
            appendLine("场景/大区域候选（不进入物体 OCR）： " + sceneContextCandidates.size)
            if (candidateTruncated) {
                appendLine("注意：候选数量触发安全上限，JSON 中标记 candidate_truncated=true。")
            }
            appendLine()
            if (groups.isEmpty()) {
                appendLine("未检出置信度达到 0.30 的具体物体候选。")
            } else {
                groups.forEachIndexed { index, group ->
                    appendLine((index + 1).toString() + ". " + group.label)
                    group.classCandidates.forEach { candidate ->
                        appendLine(
                            "   - " + candidate.name + " " + percent(candidate.confidence) +
                                "  box=[" + formatBox(candidate) + "]"
                        )
                    }
                    val reserveCount = (group.allClassCandidates.size - group.classCandidates.size).coerceAtLeast(0)
                    if (reserveCount > 0) appendLine("   OCR 备用类别：" + reserveCount + " 个（不直接播报）")
                }
            }
            if (sceneContextCandidates.isNotEmpty()) {
                appendLine()
                appendLine("场景/大区域候选（保留诊断，不作为独立物体）：")
                sceneContextCandidates.take(8).forEach {
                    appendLine("   - " + it.name + " " + percent(it.confidence))
                }
            }
            appendLine()
            appendLine("说明：模型分数不等同于校准后的真实概率；本阶段不在 YOLOE 层强行决定最终身份。")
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
        sceneContextCandidates: List<Detection>,
        onnxMs: Long,
        postprocessMs: Long
    ): String {
        val root = JSONObject()
        root.put("schema_version", "bluestar-yoloe-ocr-arbitration-0.0.6")
        root.put("model", "yoloe-26n-seg-pf.pt")
        root.put("export_mode", "raw_one_to_many_nms_none")
        root.put("image_width", sourceWidth)
        root.put("image_height", sourceHeight)
        root.put("raw_output_shape", JSONArray(rawShape.toList()))
        root.put("onnx_inference_ms", onnxMs)
        root.put("yoloe_postprocess_ms", postprocessMs)
        root.put("low_threshold", LOW_THRESHOLD.toDouble())
        root.put("high_threshold", HIGH_THRESHOLD.toDouble())
        root.put("same_class_nms_iou", SAME_CLASS_NMS_IOU.toDouble())
        root.put("object_group_iou", CandidatePolicy.GROUP_IOU.toDouble())
        root.put("max_primary_classes_per_object", CandidatePolicy.MAX_PRIMARY_CLASSES_PER_OBJECT)
        root.put("raw_candidate_count_ge_low_threshold", rawCandidateCount)
        root.put("retained_candidate_count", candidates.size)
        root.put("object_group_count", groups.size)
        root.put("scene_context_candidate_count", sceneContextCandidates.size)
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

        fun candidateJson(candidate: Detection): JSONObject =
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

        val groupArray = JSONArray()
        for (group in groups) {
            val primary = JSONArray()
            group.classCandidates.forEach { primary.put(candidateJson(it)) }
            val reserve = JSONArray()
            group.allClassCandidates.drop(group.classCandidates.size).forEach { reserve.put(candidateJson(it)) }
            groupArray.put(
                JSONObject()
                    .put("state", group.state)
                    .put("label", group.label)
                    .put("roi_xyxy", JSONArray(listOf(
                        group.left.toDouble(),
                        group.top.toDouble(),
                        group.right.toDouble(),
                        group.bottom.toDouble()
                    )))
                    .put("primary_candidates_top5", primary)
                    .put("ocr_reserve_candidates_not_broadcast", reserve)
                    .put("box_count", group.candidates.size)
            )
        }
        root.put("object_groups", groupArray)

        val sceneArray = JSONArray()
        sceneContextCandidates.forEach { sceneArray.put(candidateJson(it)) }
        root.put("scene_context_candidates", sceneArray)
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
    @Volatile private var ocrVerifier: OcrVerifier? = null
    @Volatile private var ocrInitError: String? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null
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
        initializeSpeech()
        status.text = "正在加载 YOLOE-26n 和冻结 OpenOCR 模型…"
        worker.execute {
            try {
                runner = YoloeRunner(this)
                runOnUiThread { status.text = "YOLOE 已加载，正在初始化 OpenOCR 文字检测与识别…" }
                try {
                    ocrVerifier = OcrVerifier(this, dbLongSide = 1600, threads = 4)
                } catch (ocrFailure: Throwable) {
                    ocrInitError = ocrFailure.message ?: ocrFailure.javaClass.simpleName
                }
                modelReady = true
                runOnUiThread {
                    status.text = if (ocrInitError == null) {
                        "YOLOE 和 OpenOCR 均已就绪（离线模式）。\n每个物体最多显示五个视觉类别候选。"
                    } else {
                        "YOLOE 已就绪，但 OpenOCR 初始化失败：" + ocrInitError + "\n仍可测试视觉候选。"
                    }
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

        label("蓝星 YOLOE-26n + OpenOCR 仲裁实验 v0.0.5", 21f)
        label("官方原版 prompt-free · 4,585 类 · OpenOCR v0.1.11 · 本地离线", 14f)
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
        val file = File(cacheDir, "yoloe-v005-capture-" + SystemClock.elapsedRealtime() + ".jpg")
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
        status.text = "YOLOE 目标检测与 OpenOCR 文字验证中…"
        worker.execute {
            try {
                val model = runner ?: error("YOLOE 模型尚未加载")
                val yoloOutput = model.infer(bitmap)
                val ocrOutput = try {
                    (ocrVerifier ?: error(ocrInitError ?: "OpenOCR 尚未初始化"))
                        .recognize(bitmap, yoloOutput.groups)
                } catch (t: Throwable) {
                    OcrRunResult(
                        groupEvidence = List(yoloOutput.groups.size) { GroupOcrEvidence(emptyList(), 0) },
                        detectorBoxCount = 0,
                        dbMs = 0,
                        recognitionMs = 0,
                        totalMs = 0,
                        error = t.message ?: t.javaClass.simpleName
                    )
                }
                val decisions = yoloOutput.groups.mapIndexed { index, group ->
                    if (ocrOutput.error != null) {
                        OcrArbitrator.unavailable(group)
                    } else {
                        OcrArbitrator.decide(
                            group,
                            ocrOutput.groupEvidence.getOrNull(index) ?: GroupOcrEvidence(emptyList(), 0)
                        )
                    }
                }
                val summary = buildIntegratedSummary(yoloOutput, ocrOutput, decisions)
                val json = buildIntegratedJson(yoloOutput, ocrOutput, decisions, summary)
                val speakable = decisions.filterIndexed { index, _ ->
                    (yoloOutput.groups[index].classCandidates.firstOrNull()?.confidence ?: 0f) >=
                        MIN_TTS_GROUP_CONFIDENCE
                }
                val speech = if (speakable.isEmpty()) {
                    "当前只有低置信度物体候选，暂不自动播报，请调整镜头后重新识别。"
                } else {
                    speakable.take(5).joinToString("") { it.speechText }
                }
                runOnUiThread {
                    resultImage?.let { root.removeView(it) }
                    val imageView = ImageView(this).apply {
                        adjustViewBounds = true
                        setImageBitmap(yoloOutput.annotated)
                    }
                    val imageIndex = root.indexOfChild(resultsText)
                    root.addView(imageView, imageIndex)
                    resultImage = imageView
                    lastJson = json
                    status.text = "完成：物体组 " + yoloOutput.groups.size +
                        "，OCR 文字框 " + ocrOutput.detectorBoxCount +
                        "；YOLOE " + yoloOutput.onnxMs + " ms，后处理 " +
                        yoloOutput.postprocessMs + " ms，OCR " + ocrOutput.totalMs + " ms。"
                    resultsText.text = summary
                    refreshButtons()
                    speakResult(speech)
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

    private fun percent(value: Float): String = (value * 100f).roundToInt().toString() + "%"

    private fun buildIntegratedSummary(
        output: InferenceOutput,
        ocr: OcrRunResult,
        decisions: List<ArbitrationResult>
    ): String = buildString {
        appendLine(output.summary)
        appendLine()
        appendLine("===== OpenOCR 文字验证 =====")
        appendLine("OCR 基线：蓝星 OpenOCR v0.1.11 冻结模型资产；CPU ONNX Runtime")
        appendLine("DB 检测长边：1600；文字框：" + ocr.detectorBoxCount)
        appendLine("整图文字检测耗时：" + ocr.dbMs + " ms；整图文字识别耗时：" +
            ocr.recognitionMs + " ms")
        appendLine("高清物体 ROI 复核：" + ocr.cropPassCount + " 个区域；新增文字框 " +
            ocr.cropDetectorBoxCount + "；耗时 " + ocr.cropMs + " ms")
        appendLine("OCR 总耗时：" + ocr.totalMs + " ms")
        if (ocr.cropError != null) appendLine("ROI 复核错误：" + ocr.cropError)
        if (ocr.error != null) appendLine("OCR 错误：" + ocr.error)
        if (decisions.isEmpty()) {
            appendLine("没有可供 OCR 验证的具体物体候选。")
        } else {
            decisions.forEachIndexed { index, decision ->
                val evidence = ocr.groupEvidence.getOrNull(index) ?: GroupOcrEvidence(emptyList(), 0)
                appendLine()
                appendLine("物体 " + (index + 1) + "：")
                appendLine("  视觉 Top " + output.groups[index].classCandidates.size + "：")
                output.groups[index].classCandidates.forEach {
                    appendLine("    - " + it.name + " " + percent(it.confidence))
                }
                val reliableText = evidence.lines
                    .filter { it.confidence >= OcrArbitrator.RELIABLE_LINE_CONFIDENCE }
                    .joinToString(" ") { it.text.trim() }.trim()
                val ttsEligible = (output.groups[index].classCandidates.firstOrNull()?.confidence ?: 0f) >=
                    MIN_TTS_GROUP_CONFIDENCE
                appendLine("  OCR 原始文字：" + evidence.text.ifBlank { "未读到可用文字" })
                appendLine("  OCR 可靠文字：" + reliableText.ifBlank { "无（低于 0.50 门槛）" })
                if (evidence.lines.isNotEmpty()) {
                    appendLine("  OCR 平均行置信度（含诊断行）：" + percent(evidence.meanConfidence))
                }
                appendLine("  仲裁状态：" + decision.state)
                appendLine("  最终判断：" + decision.displayLabel.ifBlank { "暂不确认" })
                if (decision.matchKind != "NONE") {
                    val matchDetail = if (decision.matchedAlias.isNotBlank()) {
                        "；匹配片段：" + decision.matchedAlias + "；覆盖率：" + percent(decision.matchCoverage)
                    } else ""
                    appendLine("  匹配方式：" + decision.matchKind + matchDetail)
                }
                if (decision.promotedFromReserve) appendLine("  说明：OCR 从视觉备用类别中找到了匹配项。")
                appendLine("  TTS 资格：" + if (ttsEligible) "允许播报" else "低于门槛，已抑制")
                appendLine("  仲裁说明：" + decision.speechText)
            }
        }
        if (output.sceneContextCandidates.isNotEmpty()) {
            appendLine()
            appendLine("场景/大区域候选（不作为物体 OCR ROI）：")
            output.sceneContextCandidates.take(8).forEach {
                appendLine("  - " + it.name + " " + percent(it.confidence))
            }
        }
        appendLine()
        appendLine("注意：视觉与 OCR 分数均不是校准后的真实概率。部分文字匹配只表示候选得到支持，不等同于身份确认；低于 TTS 门槛的物体不会进入语音播报。")
    }

    private fun buildIntegratedJson(
        output: InferenceOutput,
        ocr: OcrRunResult,
        decisions: List<ArbitrationResult>,
        summary: String
    ): String {
        val rootJson = JSONObject(output.json)
        rootJson.put("schema_version", "bluestar-yoloe-openocr-arbitration-0.0.6")
        rootJson.put("ocr_engine", "BlueStar OpenOCR frozen v0.1.11 / ONNX Runtime CPU")
        rootJson.put("ocr_db_long_side", 1600)
        rootJson.put("ocr_recognition_confidence_gate", OcrArbitrator.RELIABLE_LINE_CONFIDENCE.toDouble())
        rootJson.put("ocr_partial_match_min_cjk_chars", OcrArbitrator.MIN_PARTIAL_CJK_CHARS)
        rootJson.put("ocr_partial_match_min_alias_coverage", OcrArbitrator.MIN_PARTIAL_ALIAS_COVERAGE.toDouble())
        rootJson.put("minimum_visual_confidence_for_partial_rescue", OcrArbitrator.MIN_PARTIAL_VISUAL_CONFIDENCE.toDouble())
        rootJson.put("minimum_group_confidence_for_tts", MIN_TTS_GROUP_CONFIDENCE.toDouble())
        rootJson.put("ocr_assignment", "max_text_box_coverage_then_center_then_specificity")
        rootJson.put("ocr_detail_crop_long_side", 1600)
        rootJson.put("ocr_crop_pass_count", ocr.cropPassCount)
        rootJson.put("ocr_crop_detector_box_count", ocr.cropDetectorBoxCount)
        rootJson.put("ocr_crop_ms", ocr.cropMs)
        rootJson.put("ocr_crop_error", ocr.cropError ?: JSONObject.NULL)
        rootJson.put("ocr_detector_box_count", ocr.detectorBoxCount)
        rootJson.put("ocr_db_ms", ocr.dbMs)
        rootJson.put("ocr_recognition_ms", ocr.recognitionMs)
        rootJson.put("ocr_total_ms", ocr.totalMs)
        rootJson.put("ocr_error", ocr.error ?: JSONObject.NULL)
        val arbitration = JSONArray()
        for (index in output.groups.indices) {
            val evidence = ocr.groupEvidence.getOrNull(index) ?: GroupOcrEvidence(emptyList(), 0)
            val decision = decisions.getOrNull(index)
            val ttsEligible = (output.groups[index].classCandidates.firstOrNull()?.confidence ?: 0f) >=
                MIN_TTS_GROUP_CONFIDENCE
            val lines = JSONArray()
            evidence.lines.forEach { line ->
                lines.put(
                    JSONObject()
                        .put("text", line.text)
                        .put("confidence", line.confidence.toDouble())
                        .put("min_confidence", line.minConfidence.toDouble())
                        .put("source", line.source)
                        .put("xyxy", JSONArray(listOf(
                            line.left.toDouble(), line.top.toDouble(),
                            line.right.toDouble(), line.bottom.toDouble()
                        )))
                )
            }
            arbitration.put(
                JSONObject()
                    .put("group_index", index)
                    .put("ocr_text", evidence.text)
                    .put("ocr_mean_confidence", evidence.meanConfidence.toDouble())
                    .put("ocr_lines", lines)
                    .put("decision_state", decision?.state ?: "UNAVAILABLE")
                    .put("final_class", decision?.selected?.name ?: JSONObject.NULL)
                    .put("final_display_label", decision?.displayLabel ?: "")
                    .put("promoted_from_ocr_reserve", decision?.promotedFromReserve ?: false)
                    .put("match_kind", decision?.matchKind ?: "NONE")
                    .put("matched_alias", decision?.matchedAlias ?: "")
                    .put("match_coverage", decision?.matchCoverage?.toDouble() ?: 0.0)
                    .put("decision_text", decision?.speechText ?: "")
                    .put("tts_eligible", ttsEligible)
                    .put("tts_suppression_reason", if (ttsEligible) JSONObject.NULL else "group_confidence_below_0.45")
                    .put("spoken_text", if (ttsEligible) decision?.speechText ?: "" else "")
            )
        }
        rootJson.put("ocr_arbitration", arbitration)
        val speakable = decisions.filterIndexed { index, _ ->
            (output.groups[index].classCandidates.firstOrNull()?.confidence ?: 0f) >=
                MIN_TTS_GROUP_CONFIDENCE
        }
        rootJson.put("tts_summary", if (speakable.isEmpty()) {
            "当前只有低置信度物体候选，暂不自动播报。"
        } else {
            speakable.take(5).joinToString("。") { it.speechText }
        })
        rootJson.put("summary", summary)
        return rootJson.toString(2)
    }

    private fun initializeSpeech() {
        tts = TextToSpeech(this) { result ->
            if (!isDestroyed && result == TextToSpeech.SUCCESS) {
                val engine = tts
                if (engine != null) {
                    val language = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
                    ttsReady = language != TextToSpeech.LANG_MISSING_DATA &&
                        language != TextToSpeech.LANG_NOT_SUPPORTED
                    if (ttsReady) {
                        pendingSpeech?.let {
                            pendingSpeech = null
                            speakResult(it)
                        }
                    }
                }
            }
        }
    }

    private fun speakResult(text: String) {
        if (text.isBlank()) return
        if (!ttsReady) {
            pendingSpeech = text
            return
        }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "bluestar-yoloe-v006")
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
        worker.execute {
            runCatching { ocrVerifier?.close() }
            runCatching { runner?.close() }
        }
        worker.shutdown()
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        super.onDestroy()
    }
}
