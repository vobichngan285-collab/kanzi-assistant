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
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val INPUT_SIZE = 640

data class Detection(
    val classId: Int,
    val name: String,
    val confidence: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

class YoloeRunner(private val context: Context) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions()
    private val session: OrtSession
    private val labels: Map<Int, String>
    private val inputName: String

    init {
        val modelFile = File(context.filesDir, "yoloe-26n-seg-pf.onnx")
        if (!modelFile.exists() || modelFile.length() == 0L) {
            context.assets.open("yoloe-26n-seg-pf.onnx").use { input ->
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
        require(labels.size == 4585) { "类别词表数量异常：${labels.size}" }
        session = environment.createSession(modelFile.absolutePath, options)
        inputName = session.inputNames.first()
    }

    @Volatile
    var lastInferenceMs: Long = 0
        private set

    fun infer(bitmap: Bitmap): Pair<Bitmap, List<Detection>> {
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
        for (i in pixels.indices) {
            val color = pixels[i]
            input[i] = (color shr 16 and 0xFF) / 255.0f
            input[planeSize + i] = (color shr 8 and 0xFF) / 255.0f
            input[2 * planeSize + i] = (color and 0xFF) / 255.0f
        }

        val started = SystemClock.elapsedRealtime()
        val tensor = OnnxTensor.createTensor(
            environment,
            FloatBuffer.wrap(input),
            longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
        )
        val detections = try {
            session.run(mapOf(inputName to tensor)).use { result ->
                val output = result[0] as OnnxTensor
                val shape = output.info.shape
                require(shape.size == 3 && shape[0] == 1L && shape[2] >= 6L) {
                    "YOLOE 输出形状异常：${shape.contentToString()}"
                }
                val rowCount = shape[1].toInt()
                val rowStride = shape[2].toInt()
                val values = output.floatBuffer
                val found = ArrayList<Detection>()
                for (row in 0 until rowCount) {
                    val offset = row * rowStride
                    val confidence = values.get(offset + 4)
                    if (!confidence.isFinite() || confidence <= 0f) continue
                    val classId = values.get(offset + 5).roundToInt()
                    val rawLeft = values.get(offset)
                    val rawTop = values.get(offset + 1)
                    val rawRight = values.get(offset + 2)
                    val rawBottom = values.get(offset + 3)
                    if (!rawLeft.isFinite() || !rawTop.isFinite() ||
                        !rawRight.isFinite() || !rawBottom.isFinite()) continue

                    val left = ((rawLeft - padLeft) / scale).coerceIn(0f, sourceWidth.toFloat())
                    val top = ((rawTop - padTop) / scale).coerceIn(0f, sourceHeight.toFloat())
                    val right = ((rawRight - padLeft) / scale).coerceIn(0f, sourceWidth.toFloat())
                    val bottom = ((rawBottom - padTop) / scale).coerceIn(0f, sourceHeight.toFloat())
                    if (right <= left || bottom <= top) continue
                    found += Detection(
                        classId = classId,
                        name = labels[classId] ?: "class_$classId",
                        confidence = confidence,
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom
                    )
                }
                found.sortedByDescending { it.confidence }
            }
        } finally {
            tensor.close()
        }
        lastInferenceMs = SystemClock.elapsedRealtime() - started
        val annotated = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        drawDetections(annotated, detections)
        return annotated to detections
    }

    private fun drawDetections(bitmap: Bitmap, detections: List<Detection>) {
        val canvas = Canvas(bitmap)
        val scale = max(bitmap.width, bitmap.height) / 900f
        val stroke = max(2f, 3f * scale)
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0, 220, 110)
            style = Paint.Style.STROKE
            strokeWidth = stroke
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = max(22f, 26f * scale)
            style = Paint.Style.FILL
            setShadowLayer(3f, 1f, 1f, Color.BLACK)
        }
        val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0, 130, 75)
            style = Paint.Style.FILL
        }
        for (detection in detections) {
            val rect = RectF(detection.left, detection.top, detection.right, detection.bottom)
            canvas.drawRect(rect, boxPaint)
            val label = "${detection.name} ${(detection.confidence * 100).roundToInt()}%"
            val baseline = max(textPaint.textSize, detection.top - 7f)
            val labelWidth = textPaint.measureText(label) + 16f
            val labelTop = max(0f, baseline - textPaint.textSize - 8f)
            canvas.drawRect(
                detection.left, labelTop,
                detection.left + labelWidth, baseline + 5f,
                backgroundPaint
            )
            canvas.drawText(label, detection.left + 8f, baseline, textPaint)
        }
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
    private lateinit var root: LinearLayout
    private var resultImage: ImageView? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null
    @Volatile private var runner: YoloeRunner? = null
    @Volatile private var modelReady = false
    @Volatile private var cameraReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        status.text = "正在加载官方 YOLOE-26n-seg-pf 模型…"
        worker.execute {
            try {
                runner = YoloeRunner(this)
                modelReady = true
                runOnUiThread {
                    status.text = "官方原版模型已加载（4,585 类）\n请启动后置摄像头，拍照识别。"
                    refreshButtons()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    status.text = "模型加载失败：${t.message}"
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

        label("蓝星 YOLOE-26n 原版视觉实验", 21f)
        label("官方 prompt-free 权重 · 4,585 类 · 本地离线推理", 14f)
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
            text = "复制识别结果"
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("YOLOE result", resultsText.text))
                Toast.makeText(this@MainActivity, "已复制", Toast.LENGTH_SHORT).show()
            }
            root.addView(this)
        }
    }

    private fun refreshButtons() {
        captureButton.isEnabled = modelReady && cameraReady
        galleryButton.isEnabled = modelReady
        cameraButton.isEnabled = !cameraReady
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
                status.text = "摄像头启动失败：${t.message}"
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
        val file = File(cacheDir, "yoloe-capture-${SystemClock.elapsedRealtime()}.jpg")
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
                                status.text = "照片读取失败：${t.message}"
                                refreshButtons()
                            }
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    status.text = "拍照失败：${exception.message}"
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

    @Deprecated("Deprecated by Android; retained for API 28-compatible document picker.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 102 || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        worker.execute {
            try {
                val bitmap = decodeImage(uri)
                runOnUiThread { runInference(bitmap) }
            } catch (t: Throwable) {
                runOnUiThread { status.text = "图片读取失败：${t.message}" }
            }
        }
    }

    private fun runInference(bitmap: Bitmap) {
        captureButton.isEnabled = false
        galleryButton.isEnabled = false
        status.text = "YOLOE-26n 原版推理中…"
        worker.execute {
            try {
                val model = runner ?: error("模型尚未加载")
                val (annotated, detections) = model.infer(bitmap)
                val text = buildString {
                    appendLine("模型：yoloe-26n-seg-pf.pt（官方原版导出）")
                    appendLine("推理默认：640 / conf 0.25 / IoU 0.7 / class-aware NMS")
                    appendLine("输入：${bitmap.width} × ${bitmap.height}")
                    appendLine("推理耗时：${model.lastInferenceMs} ms")
                    appendLine("检测数量：${detections.size}")
                    appendLine()
                    if (detections.isEmpty()) {
                        append("本张图片未检出高于官方默认阈值的目标。")
                    } else {
                        detections.take(100).forEachIndexed { index, detection ->
                            appendLine(
                                "${index + 1}. ${detection.name}  " +
                                    "${(detection.confidence * 100).roundToInt()}%"
                            )
                        }
                    }
                }
                runOnUiThread {
                    resultImage?.let { root.removeView(it) }
                    val imageView = ImageView(this).apply {
                        adjustViewBounds = true
                        setImageBitmap(annotated)
                    }
                    val imageIndex = root.indexOfChild(resultsText)
                    root.addView(imageView, imageIndex)
                    resultImage = imageView
                    status.text = "识别完成：${detections.size} 个目标，${model.lastInferenceMs} ms。"
                    resultsText.text = text
                    refreshButtons()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    status.text = "推理失败：${t.message}"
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
