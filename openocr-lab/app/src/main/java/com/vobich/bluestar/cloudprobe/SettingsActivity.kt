package com.vobich.bluestar.cloudprobe

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class SettingsActivity : Activity() {
    private val bg = Color.rgb(8, 27, 50)
    private val panel = Color.rgb(24, 53, 83)
    private val white = Color.rgb(243, 248, 255)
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

    private fun label(value: String, size: Int, color: Int, bold: Boolean = false): TextView =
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
        bar.addView(label("设置", 25, white, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, -1, 1f))
        bar.addView(View(this), LinearLayout.LayoutParams(dp(56), 1))

        val scroll = android.widget.ScrollView(this)
        scroll.isFillViewport = true
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(14), dp(4), dp(20))
        }
        scroll.addView(list)

        row(list, "OCR设置") { startActivity(Intent(this,OcrVoiceSettingsActivity::class.java)) }
        row(list, "语音与朗读") { startActivity(Intent(this,OcrVoiceSettingsActivity::class.java).putExtra("voice",true)) }
        row(list, "云端 AI") { startActivity(Intent(this, CloudSettingsActivity::class.java)) }
        row(list, "上次识别结果") { AlertDialog.Builder(this).setTitle("上次识别结果").setMessage(com.vobich.bluestar.openocrlab.OcrPreferences.prefs(this).getString("last_original","暂无识别结果")).setPositiveButton("关闭",null).show() }
        row(list, "诊断日志") { startActivity(Intent(this,com.vobich.bluestar.openocrlab.DiagnosticsActivity::class.java)) }
    }

    private fun row(parent: LinearLayout, title: String, click: () -> Unit) {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(13), dp(18), dp(13))
            background = rounded(panel, 15)
            minimumHeight = dp(68)
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }
        item.addView(label(title + "  ›", 21, white, true))
        val params = LinearLayout.LayoutParams(-1, -2)
        params.bottomMargin = dp(12)
        parent.addView(item, params)
    }

}
