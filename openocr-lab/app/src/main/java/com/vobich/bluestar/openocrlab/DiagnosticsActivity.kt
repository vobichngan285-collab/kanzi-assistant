package com.vobich.bluestar.openocrlab

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import java.util.concurrent.Executors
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

class DiagnosticsActivity : Activity() {
    private lateinit var history: ExperimentHistory
    private val worker = Executors.newSingleThreadExecutor()
    private val bg = Color.rgb(8, 27, 50)
    private val panel = Color.rgb(24, 53, 83)
    private val white = Color.rgb(243, 248, 255)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0
        history = ExperimentHistory(this)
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
        bar.addView(label("诊断日志", 25, white, true).apply { gravity = Gravity.CENTER },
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

        row(list, "复制诊断日志") {
            worker.execute {
                runCatching { history.allForClipboard() }.onSuccess { all ->
                    runOnUiThread {
                        if (!isDestroyed) {
                            if (all == null) toast("日志较长，请使用导出诊断日志")
                            else if (all.isEmpty()) toast("暂无诊断日志")
                            else {
                                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                                    .setPrimaryClip(ClipData.newPlainText("蓝星诊断日志", all))
                                toast("已复制诊断日志")
                            }
                        }
                    }
                }.onFailure { error -> runOnUiThread { toast("复制失败："+error.message) } }
            }
        }
        row(list, "导出诊断日志") {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type="text/plain"
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_TITLE,"OpenOCR_CPU_GPU_history.txt")
            },11)
        }
        row(list, "清空诊断日志") {
            AlertDialog.Builder(this).setMessage("确定清空全部诊断日志？")
                .setNegativeButton("取消",null).setPositiveButton("清空") { _,_ ->
                    worker.execute {
                        runCatching { history.clear() }.onSuccess { runOnUiThread { toast("诊断日志已清空") } }
                            .onFailure { error -> runOnUiThread { toast("清空失败："+error.message) } }
                    }
                }.show()
        }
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

    private fun toast(s:String){ if(!isDestroyed) Toast.makeText(this,s,Toast.LENGTH_LONG).show() }

    override fun onActivityResult(req:Int,res:Int,data:Intent?){
        super.onActivityResult(req,res,data)
        if(req!=11||res!=RESULT_OK)return
        val uri=data?.data?:return
        worker.execute {
            runCatching {
                val out=contentResolver.openOutputStream(uri)?:error("无法打开导出文件")
                out.use{history.copyTo(it)}
            }.onSuccess{runOnUiThread{toast("已导出诊断日志")}}
             .onFailure{error->runOnUiThread{toast("导出失败："+error.message)}}
        }
    }
    override fun onDestroy(){worker.shutdown();super.onDestroy()}
}
