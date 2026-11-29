package com.vobich.bluestar.cloudprobe

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class CloudSettingsActivity : Activity() {
    private val bg = Color.rgb(8, 27, 50)
    private val panel = Color.rgb(24, 53, 83)
    private val blue = Color.rgb(36, 106, 166)
    private val white = Color.rgb(243, 248, 255)
    private val sub = Color.rgb(195, 215, 239)
    private lateinit var content: LinearLayout
    private val probeWorker=java.util.concurrent.Executors.newSingleThreadExecutor()
    private var probe:OcrCloudPanel.Request?=null
    override fun onDestroy(){probe?.cancel();probeWorker.shutdownNow();super.onDestroy()}
    private fun testConnection(){
        if(probe!=null)return
        val model=OcrCloudPanel.selectedModel(this);val req=OcrCloudPanel.Request();probe=req
        val dialog=AlertDialog.Builder(this).setTitle("云端连接测试").setMessage("正在测试 "+OcrCloudPanel.modelName(model)).setNegativeButton("取消"){_,_->req.cancel();probe=null}.create()
        dialog.setOnCancelListener{req.cancel();probe=null};dialog.show()
        probeWorker.execute{
            val started=android.os.SystemClock.elapsedRealtime();val result=runCatching{req.run(applicationContext,"连接正常。"){} }
            runOnUiThread{if(isDestroyed||probe!==req)return@runOnUiThread;probe=null;dialog.dismiss()
                val msg=result.fold({r->if(r.text.replace(Regex("[\\s。！!，,]"),"")=="连接正常")"连接成功 · "+r.model+" · "+(android.os.SystemClock.elapsedRealtime()-started)+" ms" else "接口有响应，但测试正文不一致："+r.text.take(120)},{e->"连接失败："+OcrCloudPanel.safeError(e.message?:e.javaClass.simpleName)})
                AlertDialog.Builder(this).setTitle("测试结果").setMessage(msg).setPositiveButton("关闭",null).show()
            }
        }
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0
        render()
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun text(value: String, size: Int, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }

    private fun render() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(18))
            setBackgroundColor(bg)
        }
        setContentView(root)

        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        root.addView(bar, LinearLayout.LayoutParams(-1, dp(66)))
        val back = Button(this).apply {
            text = "‹"
            textSize = 31f
            setTextColor(white)
            isAllCaps = false
            background = rounded(bg, 12)
            setOnClickListener { finish() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(56), -1))
        bar.addView(text("云端 AI", 25, white, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, -1, 1f))
        bar.addView(View(this), LinearLayout.LayoutParams(dp(56), 1))

        val scroll = android.widget.ScrollView(this).apply { isFillViewport = true }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(12), dp(4), dp(24))
        }
        scroll.addView(content)

        heading("OCR文字整理")
        switchRow("手动识别后云端整理", OcrCloudPanel.enabled(this)) { OcrCloudPanel.setEnabled(this, it) }
        heading("文字模型")
        modelRow("千问 3.7 Flash", OcrCloudPanel.MODEL_QWEN_37)
        modelRow("千问 3.8 Flash", OcrCloudPanel.MODEL_QWEN_38)
        modelRow("豆包 Seed 2.1 Lite", OcrCloudPanel.MODEL_DOUBAO_LITE)

        heading("API Key")
        row("阿里云百炼 API Key", if (OcrCloudPanel.qwenKeyConfigured(this)) "已配置" else "未配置") {
            editKey("阿里云百炼 API Key") { key ->
                try {
                    OcrCloudPanel.saveQwenKey(this, key)
                    Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
                    render()
                } catch (error: Exception) {
                    Toast.makeText(this, error.message ?: "保存失败", Toast.LENGTH_LONG).show()
                }
            }
        }
        row("火山方舟 API Key", if (OcrCloudPanel.doubaoKeyConfigured(this)) "已配置" else "未配置") {
            editKey("火山方舟 API Key") { key ->
                try {
                    OcrCloudPanel.saveDoubaoKey(this, key)
                    Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
                    render()
                } catch (error: Exception) {
                    Toast.makeText(this, error.message ?: "保存失败", Toast.LENGTH_LONG).show()
                }
            }
        }

        row("测试当前模型连接") { testConnection() }
        heading("模型选项")
        switchRow("流式传输", OcrCloudPanel.streamingEnabled(this)) {
            OcrCloudPanel.setStreamingEnabled(this, it)
        }

    }

    private fun heading(value: String) {
        val h = text(value, 21, white, true)
        h.setPadding(dp(8), dp(13), dp(8), dp(10))
        content.addView(h)
    }

    private fun row(title: String, detail: String = "", click: () -> Unit) {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = rounded(panel, 15)
            minimumHeight = dp(66)
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }
        item.addView(text(title + "  ›", 20, white, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        if (detail.isNotEmpty()) item.addView(text(detail, 15, sub))
        val p = LinearLayout.LayoutParams(-1, -2)
        p.bottomMargin = dp(10)
        content.addView(item, p)
    }

    private fun modelRow(title: String, modelId: String) {
        val selected = OcrCloudPanel.selectedModel(this) == modelId
        row((if (selected) "✓  " else "") + title) {
            OcrCloudPanel.selectModel(this, modelId)
            render()
        }
    }

    private fun switchRow(title: String, initial: Boolean, changed: (Boolean) -> Unit) {
        val line = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = rounded(panel, 14)
        }
        line.addView(text(title, 20, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        val control = Switch(this).apply { isChecked = initial }
        line.addView(control)
        control.setOnCheckedChangeListener { _, enabled -> changed(enabled) }
        line.setOnClickListener { control.isChecked = !control.isChecked }
        val p = LinearLayout.LayoutParams(-1, -2)
        p.bottomMargin = dp(10)
        content.addView(line, p)
    }

    private fun editKey(title: String, save: (String) -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            hint = "粘贴 API Key"
            setTextColor(white)
            setHintTextColor(sub)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val value = input.text.toString().trim()
                if (value.isEmpty()) {
                    Toast.makeText(this, "API Key 不能为空", Toast.LENGTH_SHORT).show()
                } else save(value)
            }
            .show()
    }
}
