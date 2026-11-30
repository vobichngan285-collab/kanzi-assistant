package com.vobich.bluestar.openocrlab

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Build
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.vobich.bluestar.cloudprobe.OcrCloudPanel
import com.vobich.bluestar.cloudprobe.SpeechFilter
import java.util.concurrent.Executors
import java.util.ArrayDeque

/** Direct cloud camera. No local detector, recognizer, GPU session, or text cleanup. */
class CloudCameraActivity:Activity(){
 private val worker=Executors.newSingleThreadExecutor()
 private lateinit var camera:PhoneCamera
 private lateinit var feedback:CaptureFeedback
 private lateinit var history:ExperimentHistory
 private lateinit var qualityButton:Button
 private lateinit var title:TextView
 private var quality=70
 private var resumed=false
 private var destroyed=false
 private var generation=0L
 private data class Capture(val id:Long,val quality:Int,val origin:Long,val request:OcrCloudPanel.Request)
 @Volatile private var active:Capture?=null
 private var tts:TextToSpeech?=null
 private var ttsReady=false
 private var ttsFailed=false
 private val queue=ArrayDeque<String>()
 private val pending=mutableSetOf<String>()
 private var next=0
 private var firstQueued=0L
 private var speechFailed=false
 private var parts=0
 private fun now()=SystemClock.elapsedRealtime()
 private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
 private fun note(s:String){runCatching{history.append("CLOUD_IMAGE "+s)}}
 private fun label(q:Int)=if(q==CloudPhotoCodec.ORIGINAL)"原图" else "$q%"
 private fun refreshQuality(){qualityButton.text=label(quality)+"  ▾";qualityButton.contentDescription="图片质量，"+label(quality)+"，点击选择"}
 private fun showQuality(){
  val values=intArrayOf(50,70,CloudPhotoCodec.ORIGINAL)
  AlertDialog.Builder(this).setTitle("图片质量").setSingleChoiceItems(arrayOf("50%","70%","原图"),values.indexOf(quality)){d,i->
   quality=values[i];getSharedPreferences("cloud_image_camera",MODE_PRIVATE).edit().putInt("quality",quality).apply()
   refreshQuality();d.dismiss()
  }.setNegativeButton("取消",null).show()
 }
 override fun onCreate(state:Bundle?){
  super.onCreate(state)
  history=ExperimentHistory(this);feedback=CaptureFeedback(this)
  quality=CloudPhotoCodec.quality(getSharedPreferences("cloud_image_camera",MODE_PRIVATE).getInt("quality",70))
  window.statusBarColor=Color.BLACK;window.navigationBarColor=Color.BLACK
  window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
  val white=Color.rgb(243,248,255);val panel=Color.rgb(42,80,115)
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(Color.BLACK)}
  if(Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener{v,i->val b=i.getInsets(WindowInsets.Type.systemBars());v.setPadding(b.left,b.top,b.right,b.bottom);i}
  fun button(textValue:String)=Button(this).apply{text=textValue;textSize=21f;isAllCaps=false;setTextColor(white);gravity=Gravity.CENTER;background=GradientDrawable().apply{setColor(panel);cornerRadius=dp(18).toFloat()}}
  val bar=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(8),0,dp(8),0)}
  bar.addView(button("‹").apply{contentDescription="返回";setBackgroundColor(Color.BLACK);setOnClickListener{finish()}},LinearLayout.LayoutParams(dp(48),dp(48)))
  title=TextView(this).apply{text="云端AI";textSize=20f;gravity=Gravity.CENTER;setTextColor(white)}
  bar.addView(title,LinearLayout.LayoutParams(0,dp(48),1f));bar.addView(View(this),LinearLayout.LayoutParams(dp(48),1))
  root.addView(bar)
  val texture=TextureView(this).apply{contentDescription="相机预览，点击拍照并上传云端";isFocusable=true;setOnClickListener{capture()}}
  root.addView(texture,LinearLayout.LayoutParams(-1,0,1f))
  qualityButton=button("").apply{setOnClickListener{showQuality()}}
  root.addView(qualityButton,LinearLayout.LayoutParams(-1,dp(76)).apply{setMargins(dp(10),dp(6),dp(10),dp(8))})
  refreshQuality();setContentView(root)
  camera=PhoneCamera(this,texture,{id,frame->deliver(id,frame)},{id,error->
   if(resumed&&(id==null||active?.id==id)){cancelCurrent();toast(error);note("CAPTURE_ERROR "+error)}
  },{s->note(s)},cloudJpegOrientation=true)
  initSpeech()
 }
 private fun toast(s:String){Toast.makeText(this,s,Toast.LENGTH_LONG).show()}
 override fun onResume(){super.onResume();resumed=true
  if(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)camera.start(false)
  else requestPermissions(arrayOf(Manifest.permission.CAMERA),21)
 }
 override fun onRequestPermissionsResult(req:Int,p:Array<out String>,results:IntArray){super.onRequestPermissionsResult(req,p,results)
  if(req==21&&resumed){if(results.firstOrNull()==PackageManager.PERMISSION_GRANTED)camera.start(false) else toast("请授予相机权限")}
 }
 override fun onPause(){resumed=false;cancelCurrent();camera.close();super.onPause()}
 override fun onDestroy(){destroyed=true;cancelCurrent();feedback.release();worker.shutdownNow();tts?.shutdown();tts=null;super.onDestroy()}
 private fun cancelCurrent(){
  active?.request?.cancel();active=null;generation++;camera.cancelPending()
  queue.clear();pending.clear();tts?.stop();next=0;parts=0;speechFailed=false
 }
 private fun capture(){
  if(!resumed||destroyed)return
  if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(Manifest.permission.CAMERA),21);return}
  cancelCurrent()
  val task=Capture(generation,quality,now(),OcrCloudPanel.Request());active=task
  feedback.signalCapture();note("BEGIN task=${task.id} quality=${task.quality}");camera.request(task.id)
 }
 private fun valid(task:Capture)=!destroyed&&resumed&&active===task
 private fun deliver(id:Long,frame:PhoneCamera.Frame){
  val task=active?.takeIf{it.id==id}?:return
  worker.execute{
   if(active!==task)return@execute
   try{
    val started=now();val jpeg=CloudPhotoCodec.encode(frame,task.quality)
    if(active!==task)return@execute
    note("ENCODE task=$id quality=${task.quality} source=${frame.width}x${frame.height} rotation=${frame.rotation} original_bytes=${frame.bytes.size} encoded_bytes=${jpeg.size} process_ms=${now()-started}")
    val result=task.request.runImage(applicationContext,jpeg){part->runOnUiThread{
     if(valid(task)){parts++;enqueue(task,part)}
    }}
    runOnUiThread{
     if(!valid(task))return@runOnUiThread
     if(parts==0)enqueue(task,result.text)
     OcrPreferences.prefs(this).edit().putString("last_original",result.text).apply()
     note("RESULT task=$id model=${result.model} request_bytes=${result.bytes} prompt_tokens=${result.inputTokens} completion_tokens=${result.outputTokens} upload_ms=${result.uploadMs} headers_ms=${result.headersMs} first_text_ms=${result.firstTextMs} first_speakable_ms=${result.firstSpeakableMs} complete_ms=${now()-task.origin} success=1\nOUTPUT_BEGIN\n${result.text}\nOUTPUT_END")
    }
   }catch(t:Throwable){runOnUiThread{
    if(!valid(task))return@runOnUiThread
    note("ERROR task=$id "+(t.message?:"云端失败"));cancelCurrent();toast(t.message?:"云端识别失败")
   }}
  }
 }
 private fun initSpeech(){
  tts=TextToSpeech(this,{result->runOnUiThread{
   if(destroyed)return@runOnUiThread
   ttsReady=result==TextToSpeech.SUCCESS;ttsFailed=!ttsReady
   if(ttsReady){
    if(!OcrPreferences.followRate(this))tts?.setSpeechRate(OcrPreferences.rate(this))
    tts?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
     override fun onStart(id:String){val at=now();runOnUiThread{
      val task=active
      if(task!=null&&valid(task)&&id=="${task.id}:0")note("TTS task=${task.id} first_callback_ms=${at-task.origin} enqueue_to_callback_ms=${at-firstQueued} callback_only=1")
     }}
     override fun onDone(id:String){runOnUiThread{val task=active;if(task!=null&&valid(task)&&pending.remove(id))pump(task)}}
     override fun onError(id:String){onError(id,TextToSpeech.ERROR)}
     override fun onError(id:String,code:Int){runOnUiThread{val task=active;if(task!=null&&valid(task)&&id.startsWith("${task.id}:"))failSpeech(code)}}
    })
    active?.let{pump(it)}
   }else{toast("系统 TTS 初始化失败，请检查语音设置")}
  }},OcrPreferences.engine(this).ifBlank{null})
 }
 private fun enqueue(task:Capture,text:String){
  if(!valid(task)||speechFailed)return
  val p=OcrPreferences.speech(this)
  val filtered=SpeechFilter.apply(text,p.getBoolean("speech_skip_latin",false),p.getBoolean("speech_skip_digits",false),p.getBoolean("speech_skip_symbols",false))
  for(chunk in SpeechChunks.split(filtered,TextToSpeech.getMaxSpeechInputLength()))if(chunk.isNotBlank())queue.add(chunk)
  pump(task)
 }
 private fun failSpeech(code:Int){speechFailed=true;queue.clear();pending.clear();tts?.stop();note("TTS_ERROR code=$code");toast("系统 TTS 朗读失败")}
 private fun pump(task:Capture){
  if(!valid(task)||speechFailed)return
  if(ttsFailed){failSpeech(TextToSpeech.ERROR);return}
  if(!ttsReady)return
  val engine=tts?:return
  while(pending.size<3&&queue.isNotEmpty()){
   val index=next++;val id="${task.id}:$index";val chunk=queue.removeFirst()
   if(index==0){firstQueued=now();note("TTS task=${task.id} first_enqueue_ms=${firstQueued-task.origin}")}
   pending.add(id)
   val code=engine.speak(chunk,if(index==0)TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,null,id)
   if(code!=TextToSpeech.SUCCESS){failSpeech(code);return}
  }
 }
}
