package com.vobich.bluestar.visionarena

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var imageInfo: TextView
    private lateinit var resultText: TextView
    private lateinit var sceneId: EditText
    private lateinit var groundTruth: EditText
    private lateinit var preview: ImageView
    private val checks = linkedMapOf<String, CheckBox>()
    private val modelStatuses = linkedMapOf<String, TextView>()
    private var currentImage: File? = null
    private var pendingCameraFile: File? = null
    private var pendingModelId: String? = null
    private var latestReport: File? = null
    private var running = false

    private val imagePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importImage(uri)
    }
    private val modelPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = pendingModelId
        pendingModelId = null
        if (uri != null && id != null) importModel(uri, id)
    }
    private val cameraLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = pendingCameraFile
        pendingCameraFile = null
        if (success && file != null && file.length() > 0L) {
            worker.execute { setCurrentImage(file) }
        } else {
            file?.delete()
            status.text = "未取得拍摄图片"
        }
    }
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val report = latestReport
        if (uri != null && report != null && report.exists()) {
            worker.execute {
                try {
                    contentResolver.openOutputStream(uri)?.use { output ->
                        report.inputStream().use { input -> input.copyTo(output) }
                    } ?: error("无法打开导出目标")
                    runOnUiThread { status.text = "TXT 实验报告已导出" }
                } catch (t: Throwable) {
                    runOnUiThread { status.text = "导出失败：" + t.message }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        refreshModelStatuses()
        status.text = "就绪。第一轮只测纯视觉，不接 OCR、不做二次仲裁。"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun buildUi() {
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(16), dp(14), dp(24))
        }
        scroll.addView(root)
        setContentView(scroll)

        addLabel("BlueStar Vision Arena 0.1.1", 24f)
        addLabel("蓝星视觉模型擂台 · 纯视觉横向测试 · 离线运行", 14f)
        addLabel("同一张图片、逐个加载模型、逐个运行、逐个释放。权重文件独立导入，不打进 APK。", 13f)

        status = addLabel("初始化中…", 14f)
        val photoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        photoRow.addView(makeButton("拍照") { takePhoto() }, LinearLayout.LayoutParams(0, dp(48), 1f))
        photoRow.addView(makeButton("相册导入") { imagePicker.launch(arrayOf("image/*")) }, LinearLayout.LayoutParams(0, dp(48), 1f))
        root.addView(photoRow)

        imageInfo = addLabel("尚未选择测试图片", 13f)
        preview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "当前测试图片预览"
        }
        root.addView(preview, LinearLayout.LayoutParams(-1, dp(210)))

        addLabel("测试记录", 17f)
        sceneId = EditText(this).apply {
            hint = "场景编号，例如 SCENE_001"
            isSingleLine = true
        }
        root.addView(sceneId)
        groundTruth = EditText(this).apply {
            hint = "人工参考答案，例如：衣架、椅子、人行道、桌子"
            minLines = 2
            gravity = Gravity.TOP
        }
        root.addView(groundTruth)

        addLabel("选择参赛模型", 18f)
        addLabel("检测模型与视觉语言模型分开记录；不把不同模型的置信度直接比较。", 12f)
        ModelCatalog.specs.forEach { spec ->
            val check = CheckBox(this).apply {
                text = spec.displayName
                textSize = 16f
                isChecked = spec.id == "yoloe26n"
            }
            checks[spec.id] = check
            root.addView(check)
            addLabel(spec.defaultConfig, 11f)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(makeButton("导入权重") { pendingModelId = spec.id; modelPicker.launch(arrayOf("*/*")) }, LinearLayout.LayoutParams(0, dp(44), 1f))
            row.addView(makeButton("下载来源") {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(spec.sourceUrl))) }
                catch (t: Throwable) { status.text = "无法打开模型来源：" + t.message }
            }, LinearLayout.LayoutParams(0, dp(44), 1f))
            row.addView(makeButton("删除权重") { deleteModelWeight(spec) }, LinearLayout.LayoutParams(0, dp(44), 1f))
            root.addView(row)
            modelStatuses[spec.id] = addLabel("权重：未导入", 12f)
        }

        addLabel("实验操作", 18f)
        makeButton("运行所选模型（顺序执行）") { runSelectedModels() }.also {
            root.addView(it, LinearLayout.LayoutParams(-1, dp(52)))
        }
        makeButton("导出 TXT 实验报告") {
            val report = latestReport
            if (report == null || !report.exists()) {
                status.text = "请先完成一次实验"
            } else {
                exportLauncher.launch(report.name)
            }
        }.also { root.addView(it, LinearLayout.LayoutParams(-1, dp(48))) }
        makeButton("复制当前结果") {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("BlueStar Arena", resultText.text))
            Toast.makeText(this, "结果已复制", Toast.LENGTH_SHORT).show()
        }.also { root.addView(it, LinearLayout.LayoutParams(-1, dp(44))) }

        resultText = addLabel("各模型的原始识别结果会显示在这里。", 13f).apply {
            setTextIsSelectable(true)
            gravity = Gravity.START
        }
    }

    private fun addLabel(text: String, size: Float): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = size
            setTextIsSelectable(true)
            setPadding(0, dp(5), 0, dp(5))
            root.addView(this)
        }
    }

    private fun makeButton(text: String, action: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 14f
            setOnClickListener { if (!running) action() }
        }

    private fun takePhoto() {
        val file = File(cacheDir, "arena_capture_${SystemClock.elapsedRealtime()}.jpg")
        pendingCameraFile = file
        try {
            val uri = FileProvider.getUriForFile(this, packageName + ".files", file)
            cameraLauncher.launch(uri)
        } catch (t: Throwable) {
            pendingCameraFile = null
            file.delete()
            status.text = "无法启动系统相机：" + t.message
        }
    }

    private fun importImage(uri: Uri) {
        val target = File(File(filesDir, "images").apply { mkdirs() }, "scene-current.img")
        status.text = "正在导入测试图片…"
        worker.execute {
            try {
                copyUri(uri, target)
                setCurrentImage(target)
            } catch (t: Throwable) {
                runOnUiThread { status.text = "图片导入失败：" + t.message }
            }
        }
    }

    private fun setCurrentImage(file: File) {
        val target = File(File(filesDir, "images").apply { mkdirs() }, "scene-current.img")
        if (file.absolutePath != target.absolutePath) file.copyTo(target, overwrite = true)
        currentImage = target
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(target)) { decoder, info, _ ->
            val scale = minOf(1f, 900f / maxOf(info.size.width, info.size.height))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(
                maxOf(1, (info.size.width * scale).toInt()),
                maxOf(1, (info.size.height * scale).toInt())
            )
        }
        runOnUiThread {
            preview.setImageBitmap(bitmap)
            imageInfo.text = "测试图片：${bitmap.width}×${bitmap.height} · ${target.length()} bytes"
            status.text = "测试图片已就绪"
        }
    }

    private fun importModel(uri: Uri, modelId: String) {
        val spec = ModelCatalog.specs.firstOrNull { it.id == modelId } ?: return
        val target = ModelCatalog.modelFile(this, spec)
        val sourceName = getDisplayName(uri)
        val expectedExtension = spec.fileName.substringAfterLast('.', "")
        if (!sourceName.endsWith(".$expectedExtension", ignoreCase = true)) {
            status.text = "文件类型不正确：${spec.displayName} 需要 .$expectedExtension 文件，当前选择：$sourceName"
            return
        }
        status.text = "正在导入 ${spec.displayName} 权重…"
        worker.execute {
            try {
                copyUri(uri, target)
                val sha = ReportWriter.sha256(target)
                runOnUiThread {
                    modelStatuses[modelId]?.text = "权重：已导入 · ${target.length() / (1024 * 1024)} MB · SHA256 ${sha.take(12)}…"
                    status.text = "${spec.displayName} 权重导入完成"
                }
            } catch (t: Throwable) {
                target.delete()
                runOnUiThread { status.text = "模型导入失败：" + t.message }
            }
        }
    }

    private fun getDisplayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) return cursor.getString(index) ?: ""
            }
        }
        return uri.lastPathSegment.orEmpty()
    }

    private fun deleteModelWeight(spec: ModelSpec) {
        val file = ModelCatalog.modelFile(this, spec)
        val bytesBeforeDelete = if (file.exists()) file.length() else 0L
        if (file.exists() && file.delete()) {
            modelStatuses[spec.id]?.text = "权重：未导入"
            status.text = "${spec.displayName} 权重已删除，已释放 ${bytesBeforeDelete / (1024 * 1024)} MB"
        } else {
            status.text = if (file.exists()) "删除失败" else "该模型尚未导入权重"
        }
    }

    private fun copyUri(uri: Uri, target: File) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".importing")
        contentResolver.openInputStream(uri)?.use { input ->
            temp.outputStream().buffered().use { output ->
                val buffer = ByteArray(1024 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 8L * 1024 * 1024 * 1024) { "文件超过 8GB" }
                    output.write(buffer, 0, count)
                }
                require(total > 0L) { "文件为空" }
            }
        } ?: error("无法读取所选文件")
        if (target.exists()) target.delete()
        check(temp.renameTo(target)) { "无法保存导入文件" }
    }

    private fun refreshModelStatuses() {
        ModelCatalog.specs.forEach { spec ->
            val file = ModelCatalog.modelFile(this, spec)
            modelStatuses[spec.id]?.text = if (file.exists() && file.length() > 0L) {
                "权重：已导入 · ${file.length() / (1024 * 1024)} MB"
            } else "权重：未导入"
        }
    }

    private fun runSelectedModels() {
        val image = currentImage
        if (image == null || !image.exists()) {
            status.text = "请先拍照或从相册导入图片"
            return
        }
        val selected = ModelCatalog.specs.filter { checks[it.id]?.isChecked == true }
        if (selected.isEmpty()) {
            status.text = "请至少勾选一个模型"
            return
        }
        running = true
        resultText.text = ""
        status.text = "开始逐个加载并运行模型…"
        val scene = sceneId.text.toString()
        val truth = groundTruth.text.toString()
        worker.execute {
            val results = mutableListOf<ModelResult>()
            selected.forEachIndexed { index, spec ->
                runOnUiThread { status.text = "模型 ${index + 1}/${selected.size}：${spec.displayName}" }
                val modelFile = ModelCatalog.modelFile(this, spec)
                val result = try {
                    require(modelFile.exists() && modelFile.length() > 0L) { "尚未导入模型权重" }
                    when (spec.runtime) {
                        RuntimeKind.ONNX_DETECTOR -> YoloOnnxRunner(this).run(spec, modelFile, image)
                        RuntimeKind.LITERT_LM -> LiteRtLmRunner().run(spec, modelFile, image)
                    }
                } catch (t: Throwable) {
                    ModelResult(
                        spec = spec,
                        modelFile = modelFile,
                        modelSha256 = if (modelFile.exists()) runCatching { ReportWriter.sha256(modelFile) }.getOrDefault("") else "",
                        modelBytes = if (modelFile.exists()) modelFile.length() else 0L,
                        backend = if (spec.runtime == RuntimeKind.ONNX_DETECTOR) "ONNX Runtime Android" else "LiteRT-LM",
                        error = t.javaClass.simpleName + ": " + (t.message ?: "unknown")
                    )
                }
                results.add(result)
                runOnUiThread {
                    resultText.append("\n\n===== ${spec.displayName} =====\n")
                    resultText.append(result.error ?: result.rawText)
                    resultText.append("\n耗时：load=${result.loadMs}ms inference=${result.inferenceMs}ms")
                }
            }
            val report = try {
                ReportWriter.write(this, scene, truth, image, results)
            } catch (t: Throwable) {
                null
            }
            runOnUiThread {
                latestReport = report
                running = false
                status.text = if (report != null) {
                    "本轮完成：${results.size} 个模型。TXT 已保存，可导出。"
                } else {
                    "模型测试完成，但 TXT 报告保存失败。"
                }
                refreshModelStatuses()
            }
        }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }
}
