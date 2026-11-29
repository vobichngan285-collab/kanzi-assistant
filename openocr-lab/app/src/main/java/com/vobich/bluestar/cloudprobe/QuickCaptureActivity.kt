package com.vobich.bluestar.cloudprobe

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class QuickCaptureActivity : Activity() {
    private val bg = Color.rgb(8, 27, 50)
    private val panel = Color.rgb(25, 53, 103)
    private val blue = Color.rgb(23, 103, 235)
    private val green = Color.rgb(0, 151, 128)
    private val white = Color.rgb(243, 248, 255)
    private lateinit var taskName: TextView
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
            setPadding(dp(20), dp(18), dp(20), dp(20))
            setBackgroundColor(bg)
        }
        setContentView(root)

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(72)))
        val back = Button(this).apply {
            text = "‹"
            textSize = 32f
            setTextColor(white)
            isAllCaps = false
            background = rounded(bg, 12)
            setPadding(0, 0, 0, 0)
            setOnClickListener { finish() }
        }
        toolbar.addView(back, LinearLayout.LayoutParams(dp(54), -1))
        val title = text("快速拍照", 27, white, true).apply { gravity = Gravity.CENTER }
        toolbar.addView(title, LinearLayout.LayoutParams(0, -1, 1f))
        toolbar.addView(View(this), LinearLayout.LayoutParams(dp(54), 1))

        val taskCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(14), dp(16))
            background = rounded(panel, 22)
        }
        val taskLabels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        taskLabels.addView(text("当前任务", 17, Color.rgb(195, 215, 239)))
        taskName = text(currentTaskName(), 22, white, true)
        val taskNameParams = LinearLayout.LayoutParams(-1, -2)
        taskNameParams.topMargin = dp(4)
        taskLabels.addView(taskName, taskNameParams)
        taskCard.addView(taskLabels, LinearLayout.LayoutParams(0, -2, 1f))
        val choose = Button(this).apply {
            text = "选择任务 ›"
            textSize = 19f
            setTextColor(white)
            isAllCaps = false
            background = rounded(blue, 18)
            setOnClickListener { chooseTask() }
        }
        taskCard.addView(choose, LinearLayout.LayoutParams(dp(150), dp(70)))
        val taskParams = LinearLayout.LayoutParams(-1, dp(150))
        taskParams.topMargin = dp(28)
        root.addView(taskCard, taskParams)

        val previews = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val previewParams = LinearLayout.LayoutParams(-1, dp(245))
        previewParams.topMargin = dp(22)
        root.addView(previews, previewParams)
        previews.addView(previewTile("▯", "手机预览", blue) {
            startActivity(android.content.Intent(this, com.vobich.bluestar.openocrlab.MainActivity::class.java).putExtra("phone_camera",true))
        }, LinearLayout.LayoutParams(0, -1, 1f))
        previews.addView(View(this), LinearLayout.LayoutParams(dp(16), 1))
        previews.addView(previewTile("▣", "相机预览", green) {
            Toast.makeText(this, "相机功能将在后续版本接入", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, -1, 1f))

        val waiting = TextView(this).apply {
            text = "等待拍照"
            textSize = 20f
            setTextColor(white)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), 0, dp(20), 0)
            background = rounded(panel, 22)
        }
        val waitingParams = LinearLayout.LayoutParams(-1, dp(82))
        waitingParams.topMargin = dp(24)
        root.addView(waiting, waitingParams)
    }

    private fun previewTile(icon: String, title: String, color: Int, click: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(18), dp(8), dp(18))
            background = rounded(color, 24)
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }
        card.addView(text(icon, 34, white).apply { gravity = Gravity.CENTER })
        val name = text(title, 21, white, true).apply { gravity = Gravity.CENTER }
        val p = LinearLayout.LayoutParams(-1, -2)
        p.topMargin = dp(20)
        card.addView(name, p)
        return card
    }

    private fun currentTaskName(): String {
        return TaskCatalog.all(this).firstOrNull { it.id == TaskCatalog.selectedId(this) }?.name ?: "朗读文字"
    }

    private fun chooseTask() {
        val tasks = TaskCatalog.all(this)
        val names = tasks.map { it.name }.toTypedArray()
        val selected = tasks.indexOfFirst { it.id == TaskCatalog.selectedId(this) }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("选择任务")
            .setSingleChoiceItems(names, selected) { dialog, which ->
                TaskCatalog.select(this, tasks[which].id)
                taskName.text = tasks[which].name
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
