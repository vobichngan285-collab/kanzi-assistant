package com.vobich.bluestar.cloudprobe

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.*
import com.vobich.bluestar.openocrlab.OcrPreferences
import com.vobich.bluestar.openocrlab.DbResolution

class OcrVoiceSettingsActivity:Activity(){
 private val bg=Color.rgb(8,27,50)
 private val panel=Color.rgb(24,53,83)
 private val white=Color.rgb(243,248,255)
 private lateinit var list:LinearLayout
 private var tts:TextToSpeech?=null
 private var ttsReady=false
 private var speechEpoch=0
 private val voice get()=intent.getBooleanExtra("voice",false)
 private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
 override fun onCreate(state:Bundle?){super.onCreate(state)
  window.statusBarColor=bg;window.navigationBarColor=bg
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(bg);setPadding(dp(16),dp(12),dp(16),dp(16))}
  val top=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
  top.addView(Button(this).apply{text="‹";textSize=30f;setOnClickListener{finish()}},LinearLayout.LayoutParams(dp(56),dp(64)))
  top.addView(TextView(this).apply{text=if(voice)"语音与朗读" else "OCR设置";textSize=25f;setTextColor(white);gravity=Gravity.CENTER},LinearLayout.LayoutParams(0,dp(64),1f))
  root.addView(top)
  val scroll=ScrollView(this);list=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};scroll.addView(list);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
  if(voice)initTts()
  render()
 }
 private fun row(s:String,click:()->Unit){
  val v=TextView(this).apply{text=s;textSize=20f;setTextColor(white);gravity=Gravity.CENTER_VERTICAL;setPadding(dp(18),dp(14),dp(18),dp(14));minimumHeight=dp(68);background=GradientDrawable().apply{setColor(panel);cornerRadius=dp(15).toFloat()};isFocusable=true;setOnClickListener{click()}}
  list.addView(v,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(12)})
 }
 private fun choice(title:String,key:String,values:List<String>,default:Int){
  val pos=OcrPreferences.index(this,key,default,values.size)
  row(title+" · "+values[pos]+"  ›"){
   AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(values.toTypedArray(),pos){d,i->OcrPreferences.prefs(this).edit().putInt(key,i).apply();d.dismiss();render()}.setNegativeButton("取消",null).show()
  }
 }
 private fun repeatRate(){
  val prefs=OcrPreferences.prefs(this)
  val value=prefs.getInt("fast_repeat_percent",65).coerceIn(30,100)
  row("朗读重复率 · "+value+"%  ›"){
   val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(22),dp(12),dp(22),dp(12))}
   val label=TextView(this).apply{textSize=22f;gravity=Gravity.CENTER;text="$value%"}
   layout.addView(label)
   val slider=SeekBar(this).apply{max=14;progress=(value-30)/5}
   layout.addView(slider)
   layout.addView(TextView(this).apply{text="数值越低，防重复越强；数值越高，对新文字越敏感。";textSize=16f})
   slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
    override fun onStartTrackingTouch(s:SeekBar){}
    override fun onStopTrackingTouch(s:SeekBar){}
    override fun onProgressChanged(s:SeekBar,i:Int,user:Boolean){label.text=(30+i*5).toString()+"%"}
   })
   AlertDialog.Builder(this).setTitle("朗读重复率").setView(layout)
    .setNegativeButton("取消",null)
    .setPositiveButton("确定"){_,_->prefs.edit().putInt("fast_repeat_percent",30+slider.progress*5).apply();render()}.show()
  }
 }
 private fun toggle(title:String,key:String,default:Boolean){
  val p=OcrPreferences.speech(this);val value=p.getBoolean(key,default)
  row(title+" · "+if(value)"开启" else "关闭"){p.edit().putBoolean(key,!value).apply();if(key=="follow_tts_engine_rate")initTts();render()}
 }
 private fun initTts(){
  val epoch=++speechEpoch
  ttsReady=false;tts?.stop();tts?.shutdown()
  tts=TextToSpeech(this,{code->runOnUiThread{if(!isDestroyed&&epoch==speechEpoch)ttsReady=code==TextToSpeech.SUCCESS}},OcrPreferences.engine(this).ifBlank{null})
 }
 private fun engines(){
  val engines=tts?.engines.orEmpty();val ids=listOf("")+engines.map{it.name};val labels=listOf("跟随系统默认")+engines.map{it.label?:it.name}
  AlertDialog.Builder(this).setTitle("选择语音引擎").setSingleChoiceItems(labels.toTypedArray(),ids.indexOf(OcrPreferences.engine(this))){d,i->
   OcrPreferences.speech(this).edit().putString("app_tts_engine_package",ids[i]).apply();d.dismiss();initTts();render()
  }.setNegativeButton("取消",null).show()
 }
 private fun render(){
  list.removeAllViews()
  if(!voice){
   choice("阅读模式","mode",OcrPreferences.modes,0)
   choice("DB检测分辨率","db",DbResolution.sizes.map{DbResolution.label(it)},DbResolution.defaultIndex)
   choice("CPU线程","threads",OcrPreferences.threads,2)
   choice("识别后端","backend",OcrPreferences.backends,6)
   choice("GPU精度","precision",OcrPreferences.precisions,3)
   choice("自动采样间隔","interval",OcrPreferences.intervals,1)
   choice("快速阅读清晰度","fast_clarity",listOf("1","2","3","4","5"),2)
   repeatRate()
   return
  }
  row("选择语音引擎 · "+OcrPreferences.engine(this).ifBlank{"跟随系统默认"}+"  ›"){engines()}
  toggle("跟随语音引擎默认语速","follow_tts_engine_rate",true)
  val rate=TextView(this).apply{textSize=21f;setTextColor(white);text="朗读速度 "+String.format(java.util.Locale.US,"%.2f×",OcrPreferences.rate(this@OcrVoiceSettingsActivity))}
  list.addView(rate)
  list.addView(SeekBar(this).apply{
   max=50;progress=((OcrPreferences.rate(this@OcrVoiceSettingsActivity)-.5f)*20).toInt()
   setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
    override fun onStartTrackingTouch(s:SeekBar){}
    override fun onStopTrackingTouch(s:SeekBar){}
    override fun onProgressChanged(s:SeekBar,i:Int,user:Boolean){if(user){val v=.5f+i*.05f;OcrPreferences.speech(this@OcrVoiceSettingsActivity).edit().putFloat("local_tts_rate",v).apply();rate.text="朗读速度 "+String.format(java.util.Locale.US,"%.2f×",v)}}
   })
  })
  toggle("过滤英文","speech_skip_latin",false)
  toggle("过滤数字","speech_skip_digits",false)
  toggle("过滤符号","speech_skip_symbols",false)
  row("试听当前语音"){if(ttsReady){if(!OcrPreferences.followRate(this))tts?.setSpeechRate(OcrPreferences.rate(this));tts?.speak("你好，这里是蓝星向导。",TextToSpeech.QUEUE_FLUSH,null,"preview")}else Toast.makeText(this,"语音引擎尚未就绪",Toast.LENGTH_SHORT).show()}
  toggle("提示音","shutter_feedback_sound",true)
  toggle("触觉反馈","shutter_feedback_vibration",true)
 }
 override fun onDestroy(){speechEpoch++;tts?.stop();tts?.shutdown();super.onDestroy()}
}
