package com.vobich.bluestar.openocrlab
import android.app.Activity
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.content.*
import android.graphics.*
import android.os.*
import android.widget.*
import android.Manifest
import android.content.pm.PackageManager
import android.view.TextureView
import android.view.Gravity
import android.view.WindowManager
import android.view.View
import com.vobich.bluestar.cloudprobe.SpeechFilter
import android.view.WindowInsets
import java.util.UUID
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.*
import java.util.concurrent.Executors
import com.vobich.bluestar.cloudprobe.OcrCloudPanel

class MainActivity:Activity(){
 private val worker=Executors.newSingleThreadExecutor()
 private lateinit var status:TextView;private lateinit var output:TextView;private lateinit var preview:ImageView
 private lateinit var choose:Button;private lateinit var run:Button;private lateinit var mode:Spinner
 private var source:Bitmap?=null;private var reader:Reader?=null;private var readerThreads=0
 private var db:DbLocator?=null;private var dbThreads=0
 private lateinit var threads:Spinner;private lateinit var dbSize:Spinner
 private lateinit var backend:Spinner
 private lateinit var tuningChoice:Spinner
 private lateinit var history:ExperimentHistory
 private var sampleId=""
 private var currentRun=""
 private var speechRun=""
 private var gpu:GpuClient?=null
 private var gpuThreads=0
 private var gpuGeneration=0L
 private var busyNow=false
 private val cloudWorker=Executors.newSingleThreadExecutor()
 private var cloudRequest:OcrCloudPanel.Request?=null
 private lateinit var cloudSettings:Button
 private lateinit var cloudResult:TextView
 private lateinit var cloudAgain:Button
 private data class Reference(val run:String,val geometry:List<String>,val values:List<Reader.Answer>,val keep:List<Boolean>,val complete:Long)
 private val references=object:LinkedHashMap<String,Reference>(){override fun removeEldestEntry(e:MutableMap.MutableEntry<String,Reference>?):Boolean=size>8}
 private lateinit var raw:TextView;private lateinit var voiceStatus:TextView
 private lateinit var replay:Button;private lateinit var stopVoice:Button
 private var tts:TextToSpeech?=null;private var ttsReady=false;private var ttsFailed=false
 private var serial=0;private var lastIndex=0;private var speechOrigin=0L;private var queuedAt=0L
 private var lastText="";private var pending:Pair<String,Long>?=null;private var testStart=0L
 private val cameraMode get()=intent.getBooleanExtra("phone_camera",false)
 private val gate=LatestTask()
 private val ui=Handler(Looper.getMainLooper())
 private var phone:PhoneCamera?=null
 private lateinit var cameraText:TextView
 private lateinit var texture:TextureView
 private lateinit var modeButton:Button
 private lateinit var previewButton:Button
 private var previewOn=true
 private var fastRead=false
 private lateinit var fastButton:Button
 private val fastGate=FastReadGate()
 private var fastForce=false
 private var permissionAsked=false
 private var inferenceActive=false
 private var previousAutoText=""
 private var autoSpeech:Long?=null
 private var albumUri:android.net.Uri?=null
 private var captureFeedback:CaptureFeedback?=null
 private data class CameraTask(val id:Long,val auto:Boolean,val bypass:Boolean,val origin:Long,val fast:Boolean=false)
 private data class Input(val task:CameraTask,val decode:()->Bitmap)
 private var currentTask:CameraTask?=null
 private var latestInput:Input?=null
 private data class LocalStream(val serial:Int,val origin:Long,val queue:java.util.ArrayDeque<String> = java.util.ArrayDeque(),val pending:MutableSet<String> = mutableSetOf(),var next:Int=0,var finished:Boolean=false,var failed:Boolean=false,val autoTask:Long?=null,var autoFirstStart:Long=-1L,var autoLastDone:Long=-1L,var autoChars:Int=0,val fastSpeech:Boolean=false)
 private var localStream:LocalStream?=null
 private fun now()=SystemClock.elapsedRealtime()
 private fun cameraLog(s:String){runCatching{history.append("CAMERA "+s)}}
 private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
 private fun renderCamera(){
  val blue=Color.rgb(8,27,50);val panel=Color.rgb(42,80,115);val white=Color.rgb(243,248,255)
  window.statusBarColor=Color.BLACK;window.navigationBarColor=Color.BLACK
  window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(Color.BLACK);setPadding(0,0,0,dp(4))}
  if(Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener{v,i->val b=i.getInsets(WindowInsets.Type.systemBars());v.setPadding(b.left,b.top,b.right,dp(4)+b.bottom);i}
  fun button(s:String,click:()->Unit)=Button(this).apply{text=s;textSize=19f;isAllCaps=false;setTextColor(white);gravity=Gravity.CENTER;setPadding(dp(4),0,dp(4),0);minWidth=0;minHeight=0;minimumWidth=0;minimumHeight=0;setSingleLine(true);setAutoSizeTextTypeUniformWithConfiguration(13,20,1,android.util.TypedValue.COMPLEX_UNIT_SP);background=android.graphics.drawable.GradientDrawable().apply{setColor(panel);cornerRadius=dp(18).toFloat()};setOnClickListener{click()}}
  val bar=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;isBaselineAligned=false;setPadding(dp(8),0,dp(8),0)}
  bar.addView(button("‹"){finish()}.apply{contentDescription="返回";setBackgroundColor(Color.BLACK)},LinearLayout.LayoutParams(dp(48),dp(42)))
  bar.addView(TextView(this).apply{text="手机预览";textSize=20f;gravity=Gravity.CENTER;setTextColor(white)},LinearLayout.LayoutParams(0,dp(42),1f))
  bar.addView(View(this),LinearLayout.LayoutParams(dp(48),1))
  root.addView(bar)
  val middle=FrameLayout(this).apply{setBackgroundColor(Color.BLACK)}
  texture=TextureView(this)
  middle.addView(texture,FrameLayout.LayoutParams(-1,-1))
  cameraText=TextView(this).apply{setBackgroundColor(Color.BLACK);setTextColor(Color.WHITE);textSize=27f;setPadding(dp(16),dp(16),dp(16),dp(16));gravity=Gravity.TOP;visibility=View.GONE;setOnClickListener{clickCamera()}}
  middle.addView(cameraText,FrameLayout.LayoutParams(-1,-1))
  fastButton=button("快读 关"){changeMode(true,!fastRead)}.apply{
   textSize=21f;setAutoSizeTextTypeUniformWithConfiguration(18,22,1,android.util.TypedValue.COMPLEX_UNIT_SP)
   contentDescription="快速阅读，关闭"
  }
  middle.addView(fastButton,FrameLayout.LayoutParams(dp(116),dp(54),Gravity.TOP or Gravity.LEFT).apply{leftMargin=dp(16);topMargin=dp(18)})
  texture.setOnClickListener{clickCamera()};middle.setOnClickListener{clickCamera()}
  root.addView(middle,LinearLayout.LayoutParams(-1,0,1f))
  val controls=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;isBaselineAligned=false;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(8),dp(6),dp(8),dp(6));background=android.graphics.drawable.GradientDrawable().apply{setColor(blue);cornerRadius=dp(25).toFloat()}}
  fun add(b:Button){controls.addView(b,LinearLayout.LayoutParams(0,dp(78),1f).apply{setMargins(dp(3),0,dp(3),0)})}
  add(button("相册"){openAlbum()})
  modeButton=button("手动"){changeMode(!gate.automatic)};add(modeButton)
  previewButton=button("预览开启"){
   previewOn=!previewOn;previewButton.text=if(previewOn)"预览开启" else "预览关闭"
   phone?.setPreview(previewOn);cameraText.visibility=if(previewOn)View.GONE else View.VISIBLE
   cameraLog("PREVIEW enabled=$previewOn task="+gate.generation)
  };add(previewButton)
  root.addView(controls);setContentView(root)
  phone=PhoneCamera(this,texture,{id,frame->
   val task=currentTask
   if(task!=null&&task.id==id&&gate.accepts(id))offer(Input(task){frame.bitmap()})
  },{id,error->
   if(gate.active&&(id==null||gate.accepts(id))){
    cameraLog("CAPTURE_ERROR task=$id $error")
    cameraText.text=error;Toast.makeText(this,error,Toast.LENGTH_LONG).show()
    if(id!=null&&gate.automatic)scheduleAuto(OcrPreferences.interval(this))
   }
  },::cameraLog,::onFastFrame)
  captureFeedback=CaptureFeedback(this)
 }
 private fun applyOcrSettings(){
  mode.setSelection(OcrPreferences.index(this,"mode",0,2))
  threads.setSelection(OcrPreferences.index(this,"threads",2,3))
  dbSize.setSelection(OcrPreferences.index(this,"db",DbResolution.defaultIndex,DbResolution.sizes.size))
  backend.setSelection(OcrPreferences.index(this,"backend",6,8))
  tuningChoice.setSelection(OcrPreferences.index(this,"precision",3,4))
 }
 private fun invalidateCamera(){
  cameraLog("CANCEL task="+gate.generation)
  latestInput=null;currentTask=null;autoSpeech=null;phone?.cancelPending()
  cloudRequest?.cancel();cloudRequest=null;stopSpeech()
  fastGate.reset();fastForce=false
 }
 private fun changeMode(auto:Boolean,quick:Boolean=false){
  if(!gate.active)return
  invalidateCamera();gate.mode(auto);previousAutoText=""
  fastRead=auto&&quick
  updateFastButton()
  modeButton.text=if(auto)"自动" else "手动"
  phone?.mode(auto,fastRead)
  if(auto&&!fastRead)requestCamera(false)
 }
 private fun updateFastButton(){
  fastButton.text=if(fastRead)"快读 开" else "快读 关"
  fastButton.contentDescription=if(fastRead)"快速阅读，开启" else "快速阅读，关闭"
  fastButton.background=android.graphics.drawable.GradientDrawable().apply{
   setColor(if(fastRead)Color.rgb(23,107,172) else Color.rgb(42,80,115));cornerRadius=dp(18).toFloat()
  }
 }
 private fun onFastFrame(image:android.media.Image):Long?{
  if(!fastRead||!gate.active||!gate.automatic||inferenceActive)return null
  val at=now()
  val y=image.planes[0]
  val buf=y.buffer
  val base=buf.position()
  val choice=OcrPreferences.index(this,"fast_clarity",2,5)
  if(!fastGate.accept(image.width,image.height,at,choice,fastForce){x,row->
   buf.get(base+row*y.rowStride+x*y.pixelStride).toInt() and 255
  })return null
  val id=gate.next()
  val task=CameraTask(id,true,fastForce,at,true)
  fastForce=false;currentTask=task
  cameraLog("FAST_TASK task=$id level="+(choice+1))
  return id
 }
 private fun clickCamera(){
  if(!gate.active)return
  if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
   requestPermissions(arrayOf(Manifest.permission.CAMERA),21);return
  }
  if(fastRead&&gate.automatic){fastForce=true;return}
  if(!gate.automatic){
   captureFeedback?.signalCapture()
  }
  requestCamera(true)
 }
 private fun requestCamera(bypass:Boolean){
  if(!gate.active||checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)return
  invalidateCamera()
  val id=gate.next();val task=CameraTask(id,gate.automatic,bypass,now());currentTask=task
  cameraLog("TASK task=$id auto="+task.auto+" bypass=$bypass")
  phone?.start(gate.automatic);phone?.request(id)
 }
 private fun scheduleAuto(delay:Long){
  if(!cameraMode||!gate.active||!gate.automatic||fastRead)return
  val id=gate.generation
  ui.postDelayed({if(gate.accepts(id)&&gate.automatic)requestCamera(false)},delay)
 }
 private fun offer(input:Input){
  if(!gate.accepts(input.task.id))return
  latestInput=input;pump()
 }
 private fun pump(){
  if(inferenceActive||!gate.active)return
  val input=latestInput?:return;latestInput=null
  if(!gate.accepts(input.task.id))return
  inferenceActive=true
  worker.execute{
   val decoded=runCatching{input.decode()}
   runOnUiThread{
    if(isDestroyed){decoded.getOrNull()?.recycle();return@runOnUiThread}
    if(!gate.accepts(input.task.id)){
     decoded.getOrNull()?.recycle();inferenceActive=false;pump();return@runOnUiThread
    }
    val bm=decoded.getOrNull()
    if(bm==null){
     inferenceActive=false;val error="原图解码失败："+decoded.exceptionOrNull()?.message
     cameraLog("DECODE_ERROR task="+input.task.id+" "+error)
     cameraText.text=error;Toast.makeText(this,error,Toast.LENGTH_LONG).show()
     if(input.task.auto)scheduleAuto(OcrPreferences.interval(this));pump();return@runOnUiThread
    }
    source=bm;sampleId="camera-"+input.task.id
    cameraLog("OCR_INPUT task="+input.task.id+" upright="+bm.width+"x"+bm.height+" elapsed_ms="+(now()-input.task.origin))
    applyOcrSettings();busy(false);test(input.task)
   }
  }
 }
 private fun cameraFinished(task:CameraTask,original:String?,error:String?=null,streamed:Boolean=false){
  source?.recycle();source=null;inferenceActive=false;busy(false)
  if(isDestroyed)return
  if(!gate.accepts(task.id)){cameraLog("OCR_DISCARD task="+task.id);pump();return}
  if(task.fast){finishFast(task,original,error);return}
  if(error!=null){
   if(localStream!=null)stopSpeech()
   cameraText.text=error;Toast.makeText(this,error,Toast.LENGTH_LONG).show()
   if(task.auto)scheduleAuto(OcrPreferences.interval(this));pump();return
  }
  val text=original.orEmpty()
  cameraText.text=text
  lastText=text
  if(text.isNotBlank())OcrPreferences.prefs(this).edit().putString("last_original",text).apply()
  if(text.isBlank()){if(task.auto)scheduleAuto(OcrPreferences.interval(this));return}
  if(task.auto){
   if(!task.bypass&&AutoTextRepeat.same(previousAutoText,text)){cameraLog("AUTO_DUPLICATE task="+task.id);scheduleAuto(OcrPreferences.interval(this));return}
   previousAutoText=text;autoSpeech=task.id;startAutoSpeech(task,text)
  }else if(OcrCloudPanel.enabled(this))startCloud(text,task.origin,currentRun)
  else if(!streamed)speak(text,task.origin)
 }
 private fun finishFast(task:CameraTask,original:String?,error:String?){
  if(!fastRead||!gate.automatic)return
  if(error!=null){cameraLog("FAST_OCR_ERROR task="+task.id+" "+error);return}
  val text=original.orEmpty()
  if(text.isBlank()||filterSpeech(text).isBlank())return
  cameraText.text=text;lastText=text
  OcrPreferences.prefs(this).edit().putString("last_original",text).apply()
  val repeatPercent=OcrPreferences.prefs(this).getInt("fast_repeat_percent",FastTextRepeat.DEFAULT_PERCENT).coerceIn(30,100)
  val decision=FastTextRepeat.decide(previousAutoText,text,repeatPercent)
  if(!task.bypass&&decision.repeat){
   cameraLog("FAST_DUPLICATE task="+task.id+" overlap="+decision.percent+" threshold="+repeatPercent+" reason="+decision.reason)
   return
  }
  cameraLog("FAST_NEW_TEXT task="+task.id+" overlap="+decision.percent+" threshold="+repeatPercent+" reason="+decision.reason)
  previousAutoText=text;autoSpeech=task.id;speechRun=currentRun
  startAutoSpeech(task,text)
 }
 private fun startAutoSpeech(task:CameraTask,text:String){
  val chunks=AutoSpeechParts.split(filterSpeech(text),TextToSpeech.getMaxSpeechInputLength())
  if(chunks.isEmpty()){speechFinished();return}
  stopSpeech()
  val state=LocalStream(serial,task.origin,autoTask=task.id,autoChars=chunks.sumOf{it.count{c->c.isLetterOrDigit()}},fastSpeech=task.fast)
  state.queue.addAll(chunks);state.finished=true;localStream=state;lastIndex=-1
  voiceNote("自动分段朗读：段数="+chunks.size+" 字符="+state.autoChars)
  pumpLocal(state)
 }
 private fun failAutoSpeech(state:LocalStream){
  if(state.autoTask!=null&&gate.automatic&&gate.active&&(if(state.fastSpeech)fastRead else gate.accepts(state.autoTask))){
   voiceNote("自动朗读异常，已停止自动扫描")
   changeMode(false)
   Toast.makeText(this,"语音引擎朗读异常，请检查语音设置后重新开启自动模式",Toast.LENGTH_LONG).show()
  }
 }
 private fun speechFinished(){
  val id=autoSpeech?:return
  if(fastRead&&gate.automatic){autoSpeech=null;return}
  if(gate.accepts(id)&&gate.automatic){autoSpeech=null;scheduleAuto(0)}
 }
 private fun speechError(){
  val id=autoSpeech?:return
  autoSpeech=null
  if(gate.accepts(id)&&gate.automatic)scheduleAuto(OcrPreferences.interval(this))
 }
 private fun openAlbum(){
  invalidateCamera();gate.mode(false);fastRead=false;updateFastButton();modeButton.text="手动";phone?.mode(false)
  startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="image/*";addCategory(Intent.CATEGORY_OPENABLE)},19)
 }
 private fun processAlbum(){
  val uri=albumUri?:return;albumUri=null
  invalidateCamera();val task=CameraTask(gate.next(),false,true,now());currentTask=task
  offer(Input(task){ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,uri)){d,_,_->d.allocator=ImageDecoder.ALLOCATOR_SOFTWARE}})
 }
 override fun onResume(){
  super.onResume()
  if(!cameraMode)return
  gate.resume()
  if(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED){phone?.start(gate.automatic);phone?.setPreview(previewOn)}
  else if(!permissionAsked){permissionAsked=true;requestPermissions(arrayOf(Manifest.permission.CAMERA),21)}
  if(albumUri!=null)processAlbum() else if(gate.automatic)scheduleAuto(0)
 }
 override fun onPause(){
  if(cameraMode){invalidateCamera();gate.pause();phone?.close()}
  super.onPause()
 }
 override fun onRequestPermissionsResult(req:Int,p:Array<out String>,g:IntArray){
  super.onRequestPermissionsResult(req,p,g)
  if(req==21&&cameraMode&&gate.active){
   if(g.firstOrNull()==PackageManager.PERMISSION_GRANTED){phone?.start(gate.automatic);if(gate.automatic)scheduleAuto(0)}
   else Toast.makeText(this,"未授权摄像头，相册仍可使用",Toast.LENGTH_LONG).show()
  }
 }
 private fun filterSpeech(text:String):String{
  val p=OcrPreferences.speech(this)
  return SpeechFilter.apply(text,p.getBoolean("speech_skip_latin",false),p.getBoolean("speech_skip_digits",false),p.getBoolean("speech_skip_symbols",false))
 }
 private fun gpuExitInfo(client:GpuClient?,note:(String)->Unit){
  val pid=Regex("worker_pid=(\\d+)").find(client?.loadDetail.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
  if(Build.VERSION.SDK_INT>=30&&pid!=null){
   runCatching{
    val am=getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
    val exits=am.getHistoricalProcessExitReasons(packageName,pid,3)
    if(exits.isEmpty())note("GPU_EXIT_INFO unavailable_at_query=1 pid=$pid")
    else for(e in exits)note("GPU_EXIT_INFO pid="+e.pid+" process="+e.processName+" reason="+e.reason+" status="+e.status+" timestamp="+e.timestamp+" pss_kb="+e.pss+" description="+e.description)
   }.onFailure{note("GPU_EXIT_INFO unavailable="+it.message)}
  }
 }
 // OCR executor owns the client. Binder callbacks only invalidate its own
 // generation; they never replace MainActivity.gpu or submit new inference.
 private fun ensureGpu(nt:Int,tuning:GpuTuning,note:(String)->Unit,forceNew:Boolean=false):Boolean{
  val t=now()
  val old=gpu
  val unavailable=old?.unavailableReason(probe=true)
  val reason=when{
   old==null->"no_client"
   forceNew->"confirmed_pre_dispatch_transport_loss"
   unavailable!=null->unavailable
   gpuThreads!=nt->"thread_configuration_changed"
   old.tuning!=tuning->"tuning_configuration_changed"
   else->null
  }
  val recovering=old!=null&&(forceNew||unavailable!=null)
  val existing=old!=null&&reason==null
  note("GPU_CONNECTION_CHECK generation=$gpuGeneration live=$existing reason="+(reason?:"alive")+" probe_ms="+(now()-t)+" gpu_tuning=$tuning")
  note("GPU_CACHE_AT_REQUEST tuning=$tuning bytes="+java.io.File(cacheDir,tuning.cacheName).length()+" file="+tuning.cacheName)
  if(!existing){
   if(old!=null){
    if(recovering)gpuExitInfo(old,note)
    note("GPU_SESSION_CLOSE generation=$gpuGeneration reason=$reason")
    gpu=null;old.close()
   }
   val created=GpuClient(applicationContext,nt,tuning)
   gpu=created;gpuThreads=nt;gpuGeneration++
   note("GPU_CONNECTION_READY generation=$gpuGeneration recovered=$recovering reason=$reason gpu_tuning=$tuning")
  }
  note("GPU_INIT reused=$existing prepare_ms=${now()-t} generation=$gpuGeneration gpu_tuning=$tuning "+(if(existing)"resident_session=1 initial_load_detail="+gpu!!.loadDetail else gpu!!.loadDetail))
  return existing
 }
 private fun voiceNote(s:String){voiceStatus.text=s;output.append("\nTTS "+s+"\n");if(speechRun.isNotEmpty())runCatching{history.append("TTS run="+speechRun+" "+s+" callback_only=1")}.onFailure{status.text="诊断写入失败："+it.message}}
 private fun stopSpeech(){localStream=null;serial++;pending=null;tts?.stop();voiceStatus.text="朗读已停止"}
 private fun initSpeech(){
  tts=TextToSpeech(this,{result->runOnUiThread{
   if(isDestroyed)return@runOnUiThread
   ttsReady=result==TextToSpeech.SUCCESS;ttsFailed=!ttsReady
   if(ttsReady){
    if(!OcrPreferences.followRate(this))tts?.setSpeechRate(OcrPreferences.rate(this))
    tts?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
     override fun onStart(id:String){val at=now();runOnUiThread{
      if(!isDestroyed&&id==serial.toString()+":0"){localStream?.takeIf{it.serial==serial&&it.autoTask!=null}?.autoFirstStart=at;voiceNote("首段开始回调："+(at-speechOrigin)+" ms；入队至回调："+(at-queuedAt)+" ms")}
     }}
     override fun onDone(id:String){val at=now();runOnUiThread{
      val local=localStream
      if(!isDestroyed&&local!=null&&local.serial==serial&&local.pending.remove(id)){if(local.autoTask!=null)local.autoLastDone=at;pumpLocal(local);return@runOnUiThread}
      if(!isDestroyed&&cloudRequest==null&&id==serial.toString()+":"+lastIndex){voiceNote("朗读完成回调："+(at-speechOrigin)+" ms");speechFinished()}
     }}
     override fun onError(id:String){onError(id,TextToSpeech.ERROR)}
     override fun onError(id:String,errorCode:Int){runOnUiThread{
      if(!isDestroyed&&id.startsWith(serial.toString()+":")){val local=localStream;if(local!=null&&local.serial==serial)failLocal(local,errorCode)else{stopSpeech();voiceNote("系统 TTS 错误："+errorCode);speechError()}}
     }}
    })
    voiceStatus.text="系统 TTS 已就绪"
    val p=pending;pending=null;if(p!=null)speak(p.first,p.second)
    localStream?.let{pumpLocal(it)}
   }else{localStream?.let{failLocal(it,TextToSpeech.ERROR)};pending=null;voiceNote("系统 TTS 初始化失败，请检查手机文字转语音设置");speechError()}
  }},OcrPreferences.engine(this).ifBlank{null})
 }
 // Manual OCR streams prefixes; auto uses the same queue after full-text dedup.
 private fun failLocal(state:LocalStream,code:Int){
  if(localStream!==state||state.failed)return
  state.failed=true;state.queue.clear();state.pending.clear();tts?.stop()
  voiceNote("离线流式朗读失败："+code)
  if(state.autoTask!=null)failAutoSpeech(state)
 }
 private fun pumpLocal(state:LocalStream){
  if(localStream!==state||state.serial!=serial||state.failed)return
  if(state.autoTask!=null&&(!gate.active||!gate.automatic||(if(state.fastSpeech)!fastRead else !gate.accepts(state.autoTask))))return
  if(ttsFailed){failLocal(state,TextToSpeech.ERROR);return}
  if(!ttsReady)return
  val engine=tts?:return
  while(state.pending.size<3&&state.queue.isNotEmpty()){
   val chunk=state.queue.removeFirst();val i=state.next++;val id=serial.toString()+":"+i
   if(i==0){speechOrigin=state.origin;queuedAt=now();voiceNote("离线首段入队："+(queuedAt-state.origin)+" ms");if(state.autoTask!=null)captureFeedback?.signalAutoSpeech()}
   state.pending.add(id)
   val code=engine.speak(chunk,if(i==0)TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,null,id)
   if(code!=TextToSpeech.SUCCESS){state.pending.remove(id);failLocal(state,code);return}
  }
  if(state.finished&&state.queue.isEmpty()&&state.pending.isEmpty()){
   if(state.autoTask!=null&&state.autoChars>=40&&(state.autoFirstStart<0||state.autoLastDone-state.autoFirstStart<100)){
    voiceNote("自动朗读完成回调异常：字符="+state.autoChars+" 播放回调跨度="+(state.autoLastDone-state.autoFirstStart)+" ms")
    failAutoSpeech(state);return
   }
   localStream=null;voiceNote("离线流式朗读自然完成："+(now()-state.origin)+" ms")
   if(state.autoTask!=null)speechFinished()
  }
 }
 private fun speak(text:String,origin:Long){
  val spokenText=filterSpeech(text)
  if(spokenText.isBlank()){speechFinished();return}
  stopSpeech()
  if(ttsFailed){voiceNote("系统 TTS 不可用");speechError();return}
  if(!ttsReady){pending=Pair(text,origin);voiceStatus.text="等待系统 TTS 初始化";return}
  val engine=tts?:return
  val chunks=SpeechChunks.split(spokenText,TextToSpeech.getMaxSpeechInputLength())
  if(chunks.isEmpty()){speechFinished();return}
  speechOrigin=origin;queuedAt=now();lastIndex=chunks.lastIndex
  voiceNote("开始入队；点击至入队："+(queuedAt-origin)+" ms；段数："+chunks.size)
  for((i,chunk) in chunks.withIndex()){
   val code=engine.speak(chunk,if(i==0)TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,null,serial.toString()+":"+i)
   if(code!=TextToSpeech.SUCCESS){stopSpeech();voiceNote("系统 TTS 入队失败："+code);speechError();break}
  }
 }
 override fun onDestroy(){if(cameraMode){gate.pause();phone?.close();captureFeedback?.release();latestInput=null;ui.removeCallbacksAndMessages(null)};cloudRequest?.cancel();cloudRequest=null;cloudWorker.shutdownNow();serial++;pending=null;tts?.stop();tts?.shutdown();tts=null;worker.execute{runCatching{db?.close()};runCatching{reader?.close()};runCatching{gpu?.close()};source?.recycle();source=null};worker.shutdown();super.onDestroy()}
 override fun onCreate(state:Bundle?){super.onCreate(state)
  val scroll=ScrollView(this);val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(24,48,24,32)}
  scroll.addView(box);setContentView(scroll)
  history=ExperimentHistory(this)
  if(Build.VERSION.SDK_INT>=30)box.setOnApplyWindowInsetsListener{v,i->val bars=i.getInsets(WindowInsets.Type.systemBars());v.setPadding(24+bars.left,16+bars.top,24+bars.right,16+bars.bottom);i}
  fun label(t:String)=TextView(this).apply{text=t;textSize=18f;box.addView(this)}
  label("蓝星 OCR v0.2.25 · 运行诊断")
  choose=Button(this).apply{text="选择相册原图";box.addView(this);setOnClickListener{stopSpeech();startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="image/*";addCategory(Intent.CATEGORY_OPENABLE)},9)}}
  preview=ImageView(this).apply{adjustViewBounds=true;maxHeight=650;box.addView(this)}
  dbSize=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,DbResolution.sizes.map{DbResolution.label(it)});setSelection(DbResolution.defaultIndex);box.addView(this)}
  mode=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("官方原框（还原实验）","智能主阅读区（保留原版）"));setSelection(1);box.addView(this)}
  threads=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("CPU 4线程","CPU 2线程","CPU 6线程（默认）"));setSelection(2);box.addView(this)}
  backend=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("原版 ORT CPU（原宽度对照）","CPU＋GPU 协同（固定宽度）","GPU单独识别（固定宽度）","ORT CPU（固定宽度精度对照）","GPU原始形状（精度诊断）","GPU原宽度（仅尾批补齐）","CPU＋GPU协同（原始宽度，尾批CPU）","GPU尾批优先（新会话诊断）"));setSelection(6);box.addView(this)}
  tuningChoice=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("GPU FAST（v0.1.5基线）","GPU NONE（FP32对照）","GPU NONE（FP16存储＋FP32计算）","GPU NONE（FP16存储＋FP16计算，均值修复默认）"));setSelection(3);box.addView(this)}
  run=Button(this).apply{text="开始识别 / 同图复测";box.addView(this);setOnClickListener{test()}}
  cloudSettings=Button(this).apply{text="云端 AI / 服务器管理";box.addView(this);setOnClickListener{if(!busyNow)OcrCloudPanel.show(this@MainActivity){text="云端 AI · "+OcrCloudPanel.description(this@MainActivity)}}}
  status=label("请选择图片")
  voiceStatus=label("系统 TTS 初始化中")
  replay=Button(this).apply{text="重新朗读原文";isEnabled=false;box.addView(this);setOnClickListener{if(cloudRequest==null){speechRun=currentRun+"/replay";speak(lastText,now())}}}
  stopVoice=Button(this).apply{text="停止朗读 / 取消云端";box.addView(this);setOnClickListener{val wasCloud=cloudRequest!=null;cloudRequest?.cancel();cloudRequest=null;stopSpeech();if(wasCloud){status.text="云端已取消 · 本地原文已保留";busy(false)}}}
  cloudAgain=Button(this).apply{text="仅整理上次本地原文（不重新识别）";isEnabled=false;box.addView(this);setOnClickListener{if(!busyNow&&lastText.isNotBlank()){busy(true);startCloud(lastText,now(),currentRun+"/cloud-replay")}}}
  cloudResult=label("");cloudResult.setTextIsSelectable(true)
  Button(this).apply{text="复制全部照片实验日志";box.addView(this);setOnClickListener{
   try{val all=history.allForClipboard()
    if(all==null)Toast.makeText(this@MainActivity,"日志超过安全剪贴板容量，请使用导出完整日志",Toast.LENGTH_LONG).show()
    else copy(all)
   }catch(t:Throwable){status.text="复制失败："+t.message}
  }}
  Button(this).apply{text="复制当前结果及诊断";box.addView(this);setOnClickListener{copy(output.text.toString()+"\n原文：\n"+raw.text)}}
  Button(this).apply{text="导出完整累计日志（TXT）";box.addView(this);setOnClickListener{
   startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{type="text/plain";addCategory(Intent.CATEGORY_OPENABLE);putExtra(Intent.EXTRA_TITLE,"OpenOCR_CPU_GPU_history.txt")},11)
  }}
  Button(this).apply{text="清空累计日志";box.addView(this);setOnClickListener{
   if(!busyNow)android.app.AlertDialog.Builder(this@MainActivity).setMessage("清空全部历史实验记录？").setNegativeButton("取消",null).setPositiveButton("清空"){_,_->if(!busyNow){stopSpeech();speechRun="";runCatching{history.clear()}.onSuccess{status.text="历史日志已清空"}.onFailure{status.text=it.toString()}}}.show()
   else Toast.makeText(this@MainActivity,"请在识别完成后清空",Toast.LENGTH_SHORT).show()
  }}
  raw=label("");raw.setTextIsSelectable(true)
  output=TextView(this)
  applyOcrSettings()
  lastText=OcrPreferences.prefs(this).getString("last_original","").orEmpty();raw.text=lastText;replay.isEnabled=lastText.isNotBlank()
  if(cameraMode)renderCamera()
  initSpeech()
 }
 private fun startCloud(text:String,origin:Long,runId:String){
  if(text.isBlank()){busy(false);return}
  stopSpeech();lastIndex=-1;speechRun=runId;cloudResult.text="";status.text="本地识别完成 · 云端整理中"
  val req=OcrCloudPanel.Request();cloudRequest=req
  val dispatch=now();val spoken=StringBuilder();var streamed=0;var speechFailed=false
  val streamSpeech=ttsReady
  cloudWorker.execute{
   try{
    val result=req.run(applicationContext,text){part->runOnUiThread{
     if(isDestroyed||cloudRequest!==req)return@runOnUiThread
     spoken.append(part);cloudResult.text=spoken.toString();if(cameraMode)cameraText.text=spoken.toString()
     if(streamSpeech&&!speechFailed){
      val engine=tts
      if(engine!=null)for(chunk in SpeechChunks.split(filterSpeech(part),TextToSpeech.getMaxSpeechInputLength())){
       if(streamed==0){speechOrigin=origin;queuedAt=now();voiceNote("云端首段入队："+(queuedAt-origin)+" ms")}
       val code=engine.speak(chunk,if(streamed==0)TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,null,serial.toString()+":"+streamed)
       if(code!=TextToSpeech.SUCCESS){speechFailed=true;stopSpeech();break}
       streamed++
      }
     }
    }}
    runOnUiThread{
     if(isDestroyed||cloudRequest!==req)return@runOnUiThread
     cloudRequest=null;cloudResult.text=result.text;if(cameraMode)cameraText.text=result.text
     if(streamed==0&&!speechFailed)speak(result.text,origin)
     if(streamed>0)lastIndex=streamed-1
     val log="CLOUD run=$runId model="+result.model+" request_bytes="+result.bytes+" prompt_tokens="+result.inputTokens+" completion_tokens="+result.outputTokens+" network_ms="+result.networkMs+" first_text_ms="+result.firstTextMs+" first_speakable_ms="+result.firstSpeakableMs+" click_to_complete_ms="+(now()-origin)+" dispatch_after_ocr_ms="+(dispatch-origin)+" cloud_ok=1"
     runCatching{history.append(log)};output.append("\n"+log+"\n");status.text=if(speechFailed)"云端整理完成 · TTS入队失败，本地原文保留" else "云端整理完成 · 本地原文已保留";busy(false)
    }
   }catch(t:Exception){runOnUiThread{
    if(isDestroyed||cloudRequest!==req)return@runOnUiThread
    cloudRequest=null;stopSpeech();val log="CLOUD run=$runId cloud_ok=0";runCatching{history.append(log)}
    status.text="云端整理失败："+(t.message?:"请求失败")+"；本地原文已保留";busy(false)
   }}
  }
 }
 private fun copy(s:String){
  if(s.toByteArray(Charsets.UTF_8).size>300000){Toast.makeText(this,"内容过长，请导出完整日志",Toast.LENGTH_LONG).show();return}
  runCatching{(getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("OpenOCR",s))}.onSuccess{Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show()}.onFailure{status.text="复制失败："+it.message}
 }
 override fun onActivityResult(req:Int,res:Int,data:Intent?){super.onActivityResult(req,res,data)
  if(req==19){if(res==RESULT_OK){albumUri=data?.data;if(gate.active)processAlbum()};return}
  if(req==11&&res==RESULT_OK){val uri=data?.data?:return;worker.execute{try{val out=contentResolver.openOutputStream(uri)?:error("无法打开导出文件");out.use{history.copyTo(it)};runOnUiThread{status.text="已导出完整历史日志"}}catch(t:Throwable){runOnUiThread{status.text="导出失败："+t.message}}};return}
  if(req!=9||res!=RESULT_OK)return;val uri=data?.data?:return
  busy(true);worker.execute{
   try{val hash=contentResolver.openInputStream(uri)?.use{ExperimentHistory.sampleHash(it)}?:error("无法读取原图");val bm=ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,uri)){d,i,_->
    d.allocator=ImageDecoder.ALLOCATOR_SOFTWARE}
    db?.clearProbability()
    // Preview only: avoid uploading a full-resolution bitmap to the UI.
    // The original bm remains the sole OCR input, unchanged.
    val previewScale=min(1f,1200f/max(bm.width,bm.height))
    val previewImage=Bitmap.createScaledBitmap(bm,max(1,(bm.width*previewScale).toInt()),max(1,(bm.height*previewScale).toInt()),true)
    runOnUiThread{if(isDestroyed){if(previewImage!==bm)previewImage.recycle();bm.recycle();return@runOnUiThread};preview.setImageBitmap(previewImage);source?.recycle();source=bm;sampleId=hash;lastText="";raw.text="";cloudResult.text="";output.text="";replay.isEnabled=false;status.text="原图 "+bm.width+"×"+bm.height+" · "+hash.take(12)+" · 累计日志 "+history.size()+" bytes";busy(false)}
   }catch(t:Throwable){runOnUiThread{status.text=t.toString();busy(false)}}
  }
 }
 private fun busy(v:Boolean){busyNow=v;cloudSettings.isEnabled=!v;cloudAgain.isEnabled=!v&&lastText.isNotBlank();choose.isEnabled=!v;run.isEnabled=!v;mode.isEnabled=!v;threads.isEnabled=!v;dbSize.isEnabled=!v;backend.isEnabled=!v;tuningChoice.isEnabled=!v}
 private fun test(task:CameraTask?=null){
  if(busyNow)return
  val clicked=task?.origin?:now();val bm=source?:return
  val official=mode.selectedItemPosition==0
  val name=if(official)"官方原框" else "智能主阅读区（原版）"
  val nt=listOf(4,2,6)[threads.selectedItemPosition]
  val longSide=DbResolution.sizes[dbSize.selectedItemPosition]
  val selected=backend.selectedItemPosition
  val tuning=GpuTuning.fromWire(tuningChoice.selectedItemPosition)
  val backendName=listOf("ORT_CPU","CPU_GPU","GPU_ONLY","ORT_CPU_FIXED","GPU_EXACT","GPU_TAIL_FIXED","CPU_GPU_EXACT","GPU_TAIL_FIRST")[selected]
  val coopMode=when(selected){1->CoopMode.MIXED_FIXED;2->CoopMode.GPU_FIXED;3->CoopMode.CPU_FIXED;4->CoopMode.GPU_EXACT;5->CoopMode.GPU_TAIL_FIXED;6->CoopMode.MIXED_EXACT;7->CoopMode.GPU_TAIL_FIRST;else->null}
  val needsGpu=coopMode!=null&&!coopMode.cpuOnly
  val runId=UUID.randomUUID().toString();currentRun=runId;if(task?.fast!=true)speechRun=""
  val sample=sampleId
  val header="BEGIN run=$runId sample_sha256=$sample backend=$backendName mode=$name source=${bm.width}x${bm.height} db=$longSide cpu_threads=$nt device=${Build.MODEL} sdk=${Build.VERSION.SDK_INT} time_ms=${System.currentTimeMillis()} db_cache=forced_miss gpu_tuning=${if(needsGpu)tuning.name else "NA"} thermal_start="+(if(Build.VERSION.SDK_INT>=29)(getSystemService(POWER_SERVICE) as PowerManager).currentThermalStatus else -1)
  try{history.append(header.replaceFirst("BEGIN","START"))}catch(t:Throwable){status.text="无法保存诊断："+t.message;if(task!=null)cameraFinished(task,null,status.text.toString());return}
  if(task?.fast!=true)stopSpeech();lastText="";raw.text="";cloudResult.text="";replay.isEnabled=false;testStart=clicked
  val wantsCloud=(task==null||!task.auto)&&OcrCloudPanel.enabled(this)
  val stream=if(!wantsCloud&&task?.auto!=true)LocalStream(serial,clicked).also{localStream=it;lastIndex=-1;speechRun=runId}else null
  fun finishLocal(){if(stream!=null&&localStream===stream){stream.finished=true;pumpLocal(stream)}}
  busy(true);output.text="";status.text="OpenOCR RepViT-DB 定位中"
  worker.execute{
   val details=StringBuilder(header).append("\n")
   fun note(s:String){details.append(s).append("\n")}
   fun postLocal(part:String){
    if(stream==null||part.isBlank())return
    val ready=now()
    ui.post{
     if(isDestroyed||localStream!==stream||stream.serial!=serial||stream.failed||(task!=null&&!gate.accepts(task.id)))return@post
     val filtered=filterSpeech(part)
     for(chunk in SpeechChunks.split(filtered,TextToSpeech.getMaxSpeechInputLength()))if(chunk.isNotBlank())stream.queue.addLast(chunk)
     if(stream.next==0&&stream.queue.isNotEmpty())voiceNote("离线首段原文就绪："+(ready-clicked)+" ms")
     pumpLocal(stream)
    }
   }
   try{
    val start=now()
    if(db==null||dbThreads!=nt){db?.close();db=null;db=DbLocator(this,nt);dbThreads=nt}
    db!!.clearProbability()
    val init=now();val found=db!!.locate(bm,longSide,official);val detected=now()
    val diagnostic=db!!.lastDiagnostic
    note(diagnostic+"\n"+found.mapIndexed{i,q->"raw=$i det=${q.score} quad=${q.points.contentToString()}"}.joinToString("\n"))
    if(found.isEmpty()&&task!=null){note("EMPTY task="+task.id+"\nEND run=$runId success=1");history.append(details.toString());runOnUiThread{if(!isDestroyed){if(gate.accepts(task.id))finishLocal();cameraFinished(task,"")}};return@execute}
    require(found.isNotEmpty()){"未检测到文字"}
    val focusStart=now()
    val plan=if(official)null else FocusPlanner.plan(found.map{q->q.rect.let{FocusPlanner.R(it.left,it.top,it.right,it.bottom,q.score)}},bm.width,bm.height)
    val focusMs=now()-focusStart
    val roi=plan?.roi?.let{Rect(floor(it.l).toInt(),floor(it.t).toInt(),ceil(it.r).toInt(),ceil(it.b).toInt())}
    val boxes=found.filter{b->roi==null||roi.contains(b.rect.centerX().toInt(),b.rect.centerY().toInt())}
    val outside=found.filter{it !in boxes}
    val pStart=now()
    val columns=if(official)null else RowPlanner.plan(boxes,bm.width,bm.height,1.6f,true)
    val rows=columns?.rows?:OfficialGeometry.order(boxes).map{listOf(it)}
    val pMs=now()-pStart
    val load=now();if(reader==null||readerThreads!=nt){reader?.close();reader=null;reader=Reader(this,"rep.onnx",nt);readerThreads=nt}
    val engine=reader!!;val loadMs=now()-load
    note("Field CPU_GPU v0.1.11 (cloud-panel-v0.1.15) source=${bm.width}x${bm.height} detector_threads=$nt rec_threads=$nt detector_init_ms=${init-start} detect_ms=${detected-init} recognizer_load_ms=$loadMs raw_boxes=${found.size} focus_plan_ms=$focusMs focus_reason=${plan?.reason?:"official_bypass"} rec_shape=${engine.inputShape} rec_batch=${if(official)engine.officialBatchSize else 1}\nmode=$name roi=$roi selected=${boxes.size} outside=${outside.size} rows=${rows.size} crops=${rows.sumOf{it.size}} duplicates=${columns?.removed?:0} plan_ms=$pMs\n"+(if(outside.isNotEmpty())"提示：区域外${outside.size}个检测框未识别，可切换官方原框。\n" else "")+outside.joinToString("\n"){q->"outside det=${q.score} quad=${q.points.contentToString()}"}+"\n")
    if(task==null){
    val scale=min(1f,1200f/max(bm.width,bm.height))
    val scaled=Bitmap.createScaledBitmap(bm,(bm.width*scale).toInt(),(bm.height*scale).toInt(),true)
    val shown=scaled.copy(Bitmap.Config.ARGB_8888,true)
    if(scaled!==bm)scaled.recycle()
    Canvas(shown).apply{
     scale(scale,scale);val paint=Paint().apply{style=Paint.Style.STROKE;strokeWidth=3/scale}
     paint.color=Color.GRAY;outside.forEach{drawRect(it.rect,paint)}
     paint.color=Color.YELLOW;boxes.forEach{drawRect(it.rect,paint)}
     if(roi!=null){paint.color=Color.GREEN;drawRect(roi,paint)}
     paint.color=Color.CYAN;rows.flatten().forEach{b->val path=Path();path.moveTo(b.points[0],b.points[1]);for(i in 1..3)path.lineTo(b.points[2*i],b.points[2*i+1]);path.close();drawPath(path,paint)}
    }
    runOnUiThread{if(!isDestroyed)preview.setImageBitmap(shown)else shown.recycle()}
    }
    if(needsGpu){
     val existing=ensureGpu(nt,tuning,::note)
     if(coopMode==CoopMode.GPU_TAIL_FIRST&&existing)note("GPU_SESSION_RESET "+gpu!!.resetSession(nt))
     if(coopMode==CoopMode.GPU_TAIL_FIRST)note("GPU_TAIL_FIRST fresh_session=1 same_process_possible=1")
     note("HOST_PROJECTION "+assets.open("compact-report.json").bufferedReader().use{it.readText()}.replace("\n"," "))
    }else note("GPU_RESIDENT="+(gpu?.unavailableReason()==null&&gpu!=null))
    val begin=now();var count=0;var uncertain=0;var blank=0;var dropped=0;var first=-1L
    val lines=mutableListOf<String>();val rawLines=mutableListOf<String>();val notes=mutableListOf<String>()
    val compared=mutableListOf<Reader.Answer>();val keepFlags=mutableListOf<Boolean>()
    val rgba=Mat();val bgr=Mat()
    try{
     if(official){Utils.bitmapToMat(bm,rgba);Imgproc.cvtColor(rgba,bgr,Imgproc.COLOR_RGBA2BGR);rgba.release()}
     // Bounded batches preserve official ordering and avoid holding all crops in memory.
     val batch=if(official)engine.officialBatchSize else 1
     val prefixAnswers=mutableListOf<Reader.Answer>()
     var prefixRow=0;var prefixIndex=0
     val onPrefix:((List<Reader.Answer>)->Unit)?=if(stream==null)null else {incoming->
      prefixAnswers.addAll(incoming)
      val ready=mutableListOf<String>()
      while(prefixRow<rows.size&&prefixAnswers.size-prefixIndex>=rows[prefixRow].size){
       val n=rows[prefixRow++].size
       val line=prefixAnswers.subList(prefixIndex,prefixIndex+n).filter{(!official||it.confidence>=.5f)&&it.text.isNotBlank()}.joinToString(" "){it.text}
       prefixIndex+=n
       if(line.isNotEmpty())ready.add(line)
      }
      if(ready.isNotEmpty())postLocal(ready.joinToString("\n"))
     }
     val parallel=coopMode?.let{selectedMode->
      val client=gpu
      val before=client?.completedInferences?:0L
      try{engine.cooperate(bm,bgr,rows.flatten(),official,client,selectedMode,::note,onPrefix)}
      catch(t:GpuTransportLost){
       // Only the known race between preflight and the first GPU send.
       // Reader has joined both lanes; no partial result is ever published.
       if(client==null||prefixAnswers.isNotEmpty()||!GpuRecoveryPolicy.allow(selectedMode,t.beforeSend,before,client.completedInferences))throw t
       note("GPU_PRE_DISPATCH_RECOVERY attempt=1 discarded_partial_results=1 reason="+t.message)
       ensureGpu(nt,tuning,::note,forceNew=true)
       engine.cooperate(bm,bgr,rows.flatten(),official,gpu,selectedMode,::note,onPrefix)
      }
     }
     var cooperativeIndex=0
     for(index in rows.indices step batch){
      val batchAt=now()
      val chunk=rows.subList(index,min(rows.size,index+batch))
      val answers=if(official&&parallel==null)engine.readOfficial(bgr,chunk.flatten())else emptyList()
      var ai=0
      for((ri,row) in chunk.withIndex()){
       val parts=mutableListOf<String>();val rawParts=mutableListOf<String>()
       for((ci,b) in row.withIndex()){
        val ans=if(parallel!=null)parallel[cooperativeIndex++]else if(official)answers[ai++]else engine.read(bm,b,true)
        val suspect=if(official)ans.confidence<.5f else ans.text.isBlank()||ans.confidence<.75f||ans.minConfidence<.65f||(ans.text.count{!it.isWhitespace()}<=2&&b.score<.55f&&ans.confidence<.8f)
        val keep=!official||ans.confidence>=.5f
        compared.add(ans);keepFlags.add(keep)
        if(!keep)dropped++
        if(ans.text.isNotBlank()&&keep)rawParts.add(ans.text)
        count++;if(suspect)uncertain++;if(ans.text.isBlank())blank++
        parts.add(if(suspect)"[待核:${ans.text}]"else ans.text.ifBlank{"[未识别]"})
        notes.add("cell row=${index+ri+1} col=${ci+1} quad=${b.points.contentToString()} det=${b.score} rec=${ans.confidence} min=${ans.minConfidence} width=${ans.width} suspect=$suspect keep=$keep text=${ans.text}")
       }
       if(rawParts.isNotEmpty()){val line=rawParts.joinToString(" ");rawLines.add(line);if(parallel==null)postLocal(line)}
       if(parts.isNotEmpty())lines.add(parts.joinToString(" | "))
       if(first<0&&parallel==null)first=now()-begin
      }
      if(parallel==null)note("CPU_BASE_BATCH row_start="+(index+1)+" rows="+chunk.size+" crops="+chunk.sumOf{it.size}+" prep_infer_decode_wall_ms="+(now()-batchAt))
     }
     if(parallel!=null){check(cooperativeIndex==parallel.size);if(stream!=null)check(prefixIndex==parallel.size)}
    }finally{rgba.release();bgr.release()}
    val rec=now()-begin;val total=detected-init+pMs+rec+focusMs
    val original=rawLines.joinToString("\n");val done=now()
    val key="$sample/$name/$longSide/$nt"
    val geometry=rows.flatten().map{it.points.contentToString()}
    fun compare(ref:Reference?,label:String){
     if(ref==null)note("$label unavailable=run_matching_CPU_reference_first")
     else if(ref.geometry!=geometry||ref.values.size!=compared.size)note("$label reference="+ref.run+" geometry_equal=false not_comparable=1")
     else{
      val ids=compared.indices;val textDiff=ids.count{compared[it].text!=ref.values[it].text};val keepDiff=ids.count{keepFlags[it]!=ref.keep[it]};val widthDiff=ids.count{compared[it].width!=ref.values[it].width};val maxConf=ids.maxOfOrNull{abs(compared[it].confidence-ref.values[it].confidence)}?:0f;val maxMin=ids.maxOfOrNull{abs(compared[it].minConfidence-ref.values[it].minConfidence)}?:0f
      note("$label reference="+ref.run+" geometry_equal=true cells="+compared.size+" text_diff="+textDiff+" keep_diff="+keepDiff+" width_diff="+widthDiff+" max_mean_conf_diff="+maxConf+" max_min_conf_diff="+maxMin+" reference_complete_ms="+ref.complete+" candidate_complete_ms="+(done-clicked)+" (CPU agreement is not human truth)")
      for(i in ids)if(compared[i].text!=ref.values[i].text||keepFlags[i]!=ref.keep[i]){
       val a=ref.values[i];val b=compared[i]
       note("$label DIFF index=$i reference_text="+org.json.JSONObject.quote(a.text)+" candidate_text="+org.json.JSONObject.quote(b.text)+" reference_mean="+a.confidence+" candidate_mean="+b.confidence+" reference_keep="+ref.keep[i]+" candidate_keep="+keepFlags[i])
      }
     }
    }
    if(selected==0)references[key]=Reference(runId,geometry,compared.toList(),keepFlags.toList(),done-clicked)
    else{
     compare(references[key],"REFERENCE_COMPARE")
     if(selected==3)references["fixed/$key"]=Reference(runId,geometry,compared.toList(),keepFlags.toList(),done-clicked)
     if(selected==2)compare(references["fixed/$key"],"MATCHED_FIXED_COMPARE")
     if(selected==6){
      if(tuning==GpuTuning.NONE)references["high/$key"]=Reference(runId,geometry,compared.toList(),keepFlags.toList(),done-clicked)
      else if(tuning==GpuTuning.NONE_NORMAL||tuning==GpuTuning.NONE_LOW)compare(references["high/$key"],"PRECISION_COMPARE")
     }
    }
    note("\n$name detect_ms=${detected-init} first_row_ms=$first rec_ms=$rec total_ms=$total crops=$count suspect=$uncertain blank=$blank official_dropped=$dropped pss_kb=${Debug.getPss()}\n"+lines.joinToString("\n")+"\n"+notes.joinToString("\n")+"\n OCR 点击至原文就绪：${done-clicked} ms\n")
    note("SUMMARY run=$runId sample_sha256=$sample backend=$backendName gpu_tuning=${if(needsGpu)tuning.name else "NA"} complete_ms=${done-clicked} rec_ms=$rec detect_ms=${detected-init} crops=$count first_row_scope="+(if(selected==0)"baseline" else "not_measured_see_batch_finish")+" thermal_status="+(if(Build.VERSION.SDK_INT>=29)(getSystemService(POWER_SERVICE) as PowerManager).currentThermalStatus else -1))
    note("RAW_TEXT_BEGIN\n"+original+"\nRAW_TEXT_END\nEND run=$runId success=1")
    history.append(details.toString())
    runOnUiThread{if(!isDestroyed){
     if(task!=null){if(gate.accepts(task.id)&&!task.fast){speechRun=runId;finishLocal()};cameraFinished(task,original,streamed=stream!=null);return@runOnUiThread}
     output.text=details.toString();raw.text=original;lastText=original;OcrPreferences.prefs(this).edit().putString("last_original",original).apply();replay.isEnabled=original.isNotBlank();speechRun=runId;if(OcrCloudPanel.enabled(this)&&original.isNotBlank()){startCloud(original,clicked,runId)}else{if(stream!=null)finishLocal()else speak(original,clicked);status.text="识别完成 · 历史日志 "+history.size()+" bytes";busy(false)}
    }}
   }catch(t:Throwable){
    if(needsGpu){
     gpuExitInfo(gpu,::note)
     note("GPU_SESSION_CLOSE reason=failed_run");runCatching{gpu?.close()};gpu=null
    }
    note("FAIL run=$runId backend=$backendName error="+t.stackTraceToString()+"\nEND run=$runId success=0")
    val saved=runCatching{history.append(details.toString())}
    runOnUiThread{if(!isDestroyed){if(task!=null){cameraFinished(task,null,"识别失败："+t.message);return@runOnUiThread};if(stream!=null&&localStream===stream)stopSpeech();output.text=details.toString();status.text="失败："+t.message+(if(saved.isFailure)"；历史日志写入失败" else "；已保留日志");busy(false)}}
   }
  }
 }
}
