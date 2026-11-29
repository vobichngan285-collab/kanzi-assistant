package com.vobich.bluestar.cloudprobe

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class HomeActivity : Activity() {
    private val bg = Color.rgb(8, 27, 50)
    private val panel = Color.rgb(24, 53, 83)
    private val blue = Color.rgb(23, 107, 172)
    private val blueSoft = Color.rgb(44, 84, 125)
    private val white = Color.rgb(243, 248, 255)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(20))
            setBackgroundColor(bg)
        }
        setContentView(root)

        val cameraInfo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(18))
            background = rounded(panel, 22)
        }
        val cameraTitle = label("C110 运动相机", 23, white, true)
        cameraInfo.addView(cameraTitle)
        val cameraStatus = label("Wi-Fi 未连接", 17, Color.rgb(195, 215, 239), false)
        val statusParams = LinearLayout.LayoutParams(-1, -2)
        statusParams.topMargin = dp(15)
        cameraInfo.addView(cameraStatus, statusParams)
        root.addView(cameraInfo, LinearLayout.LayoutParams(-1, dp(132)))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val actionsParams = LinearLayout.LayoutParams(-1, dp(190))
        actionsParams.topMargin = dp(34)
        root.addView(actions, actionsParams)
        actions.addView(tile("▣", "快捷拍照", blue) {
            startActivity(Intent(this, QuickCaptureActivity::class.java))
        }, LinearLayout.LayoutParams(0, -1, 1f))
        val gap = View(this)
        actions.addView(gap, LinearLayout.LayoutParams(dp(16), 1))
        actions.addView(tile("⚙", "设置", blueSoft) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }, LinearLayout.LayoutParams(0, -1, 1f))
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun label(value: String, size: Int, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }

    private fun tile(icon: String, title: String, color: Int, click: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(18), dp(8), dp(18))
            background = rounded(color, 24)
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }
        card.addView(label(icon, 34, white, false).apply { gravity = Gravity.CENTER })
        val name = label(title, 22, white, true).apply { gravity = Gravity.CENTER }
        val p = LinearLayout.LayoutParams(-1, -2)
        p.topMargin = dp(18)
        card.addView(name, p)
        return card
    }
}
