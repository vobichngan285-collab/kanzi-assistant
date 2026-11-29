package com.vobich.bluestar.openocrlab

import android.content.Context

/** UI settings only. The frozen engine consumes the existing wire indices. */
object OcrPreferences {
 val modes=listOf("官方原框","智能主阅读区")
 val threads=listOf("CPU 4线程","CPU 2线程","CPU 6线程")
 val backends=listOf("ORT CPU（原宽度）","CPU＋GPU（固定宽度）","GPU（固定宽度）","ORT CPU（固定宽度）","GPU原始形状","GPU原宽度（尾批补齐）","CPU＋GPU协同（原始宽度，尾批CPU）","GPU尾批优先")
 val precisions=listOf("FAST","NONE（FP32）","NONE_NORMAL（FP16存储＋FP32计算）","NONE_LOW（FP16存储＋FP16计算，均值修复）")
 val intervals=listOf("500毫秒","1秒","2秒")
 fun prefs(c:Context)=c.getSharedPreferences("bluestar_ocr_settings",Context.MODE_PRIVATE)
 fun index(c:Context,key:String,default:Int,size:Int)=prefs(c).getInt(key,default).takeIf{it in 0 until size}?:default
 fun interval(c:Context)=listOf(500L,1000L,2000L)[index(c,"interval",1,3)]
 fun speech(c:Context)=c.getSharedPreferences("kanzi_settings",Context.MODE_PRIVATE)
 fun engine(c:Context)=speech(c).getString("app_tts_engine_package","").orEmpty()
 fun followRate(c:Context)=speech(c).getBoolean("follow_tts_engine_rate",true)
 fun rate(c:Context)=speech(c).getFloat("local_tts_rate",1f).coerceIn(.5f,3f)
}
