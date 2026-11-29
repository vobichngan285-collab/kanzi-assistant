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
import android.media.MediaActionSound
import android.view.TextureView
import android.view.Gravity
import android.view.HapticFeedbackConstants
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
 private lateinit var cloudSwitch:Switch
 private lateinit var evidenceStatus:TextView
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
 private var permissionAsked=false
 private var inferenceActive=false
 private var previousAutoText=""
 private var autoSpeech:Long?=null
 private var ocrSpeechGate:OcrSpeechGate?=null
 private var ocrStreamSerial:Int?=null
 private var ocrStreamTaskId:Long?=null
 private var ocrStreamAuto=false
 private var ocrStreamBuffer=StringBuilder()
 private val ocrStreamQueue=java.util.ArrayDeque<String>()
 private var ocrStreamFinished=false
 private var ocrStreamFailed=false
 private var ocrStreamInFlight=0
 private var ocrStreamIndex=0
 private var ocrStreamFirstQueued=false
 private var ocrStreamFlush:Runnable?=null
 private var ocrStreamStartedAt=0L
 private var albumUri:android.net.Uri?=null
 private var shutter:MediaActionSound?=null
 private data class CameraTask(val id:Long,val auto:Boolean,val bypass:Boolean,val origin:Long)
 private data class Input(val task:CameraTask,val capture:EvidenceSource?=null,val decode:()->Bitmap)
 private var currentTask:CameraTask?=null
 private var latestInput:Input?=null
 private var sourceCapture:EvidenceSource?=null
 private var currentEvidence:EvidenceRun?=null
 private var speechEvidence:EvidenceRun?=null
 private var lastLayout=""
 private var cloudSpeech:CloudSpeech?=null
 private data class CloudSpeech(val serial:Int,val origin:Long,val evidence:EvidenceRun?,val queue:java.util.ArrayDeque<String> = java.util.ArrayDeque(),val pending:MutableSet<String> = mutableSetOf(),var next:Int=0,var finished:Boolean=false,var failed:Boolean=false)
 private fun now()=SystemClock.elapsedRealtime()
 private fun recordHistory(s:String){if(OcrEvidence.mode(this)!=0||s.contains("FAIL")||s.contains("ERROR")||s.contains("success=0")||s.contains("cloud_ok=0"))history.append(s)}
 private fun cameraLog(s:String){runCatching{recordHistory("CAMERA "+s)};currentEvidence?.event("CAMERA "+s)}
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
   if(task!=null&&task.id==id&&gate.accepts(id))offer(Input(task,if(OcrEvidence.mode(this)==2)EvidenceSource.camera(frame)else null){frame.bitmap()})
  },{id,error->
   if(gate.active&&(id==null||gate.accepts(id))){
    cameraLog("CAPTURE_ERROR task=$id $error")
    cameraText.text=error;Toast.makeText(this,error,Toast.LENGTH_LONG).show()
    if(id!=null&&gate.automatic)scheduleAuto(OcrPreferences.interval(this))
   }
  },::cameraLog)
  shutter=MediaActionSound().apply{runCatching{load(MediaActionSound.SHUTTER_CLICK)}}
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
  currentEvidence?.event("TASK_INVALIDATED");currentEvidence=null
  latestInput=null;currentTask=null;autoSpeech=null;phone?.cancelPending()
  cloudRequest?.cancel();cloudRequest=null;stopSpeech()
 }
 private fun changeMode(auto:Boolean){
  if(!gate.active)return
  invalidateCamera();gate.mode(auto);previousAutoText=""
  modeButton.text=if(auto)"自动" else "手动"
  phone?.mode(auto)
  if(auto)requestCamera(false)
 }
 private fun clickCamera(){
  if(!gate.active)return
  if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
   requestPermissions(arrayOf(Manifest.permission.CAMERA),21);return
  }
  if(!gate.automatic){
   val prefs=OcrPreferences.speech(this)
   if(prefs.getBoolean("shutter_feedback_sound",true))runCatching{shutter?.play(MediaActionSound.SHUTTER_CLICK)}
   if(prefs.getBoolean("shutter_feedback_vibration",true))texture.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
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
  if(!cameraMode||!gate.active||!gate.automatic)return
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
    source=bm;sourceCapture=input.capture;sampleId="camera-"+input.task.id
    cameraLog("OCR_INPUT task="+input.task.id+" upright="+bm.width+"x"+bm.height+" elapsed_ms="+(now()-input.task.origin))
    applyOcrSettings();busy(false);test(input.task)
   }
  }
 }
 private fun cameraFinished(task:CameraTask,original:String?,error:String?=null,layout:String?=null){
  source?.recycle();source=null;sourceCapture=null;inferenceActive=false;busy(false)
  if(isDestroyed)return
  if(!gate.accepts(task.id)){cameraLog("OCR_DISCARD task="+task.id);pump();return}
  if(error!=null){
   if(ocrStreamSerial!=null)stopSpeech() else discardOcrSpeechStream()
   cameraText.text=error;Toast.makeText(this,error,Toast.LENGTH_LONG).show()
   if(task.auto)scheduleAuto(OcrPreferences.interval(this));pump();return
  }
  val text=original.orEmpty()
  cameraText.text=text
  lastText=text;lastLayout=layout?:text
  if(text.isNotBlank())OcrPreferences.prefs(this).edit().putString("last_original",text).apply()
  if(text.isBlank()){discardOcrSpeechStream();if(task.auto)scheduleAuto(OcrPreferences.interval(this));return}
  if(task.auto){
   val duplicate=!task.bypass&&ocrSpeechGate?.released==false&&AutoTextRepeat.same(previousAutoText,text)
   if(duplicate){cameraLog("AUTO_DUPLICATE task="+task.id);discardOcrSpeechStream();scheduleAuto(OcrPreferences.interval(this));return}
   previousAutoText=text;autoSpeech=task.id
   if(!finishOcrSpeechStream(task,text))speak(text,task.origin)
  }else if(OcrCloudPanel.enabled(this)){discardOcrSpeechStream();startCloud(lastLayout,task.origin,currentRun)}
  else if(!finishOcrSpeechStream(task,text))speak(text,task.origin)
 }
 private fun speechFinished(){
  val id=autoSpeech?:return
  if(gate.accepts(id)&&gate.automatic){autoSpeech=null;scheduleAuto(0)}
 }
 private fun speechError(){
  val id=autoSpeech?:return
  autoSpeech=null
  if(gate.accepts(id)&&gate.automatic)scheduleAuto(OcrPreferences.interval(this))
 }
 private fun openAlbum(){
  invalidateCamera();gate.mode(false);modeButton.text="手动";phone?.mode(false)
  startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="image/*";addCategory(Intent.CATEGORY_OPENABLE)},19)
 }
 private fun processAlbum(){
  val uri=albumUri?:return;albumUri=null
  invalidateCamera();val task=CameraTask(gate.next(),false,true,now());currentTask=task
  offer(Input(task,if(OcrEvidence.mode(this)==2)EvidenceSource.album(this,uri,null)else null){ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,uri)){d,_,_->d.allocator=ImageDecoder.ALLOCATOR_SOFTWARE}})
 }
 override fun onResume(){
  super.onResume()
  if(::cloudSwitch.isInitialized){cloudSwitch.isChecked=OcrCloudPanel.enabled(this);cloudSettings.text="云端 AI · "+OcrCloudPanel.description(this);cloudAgain.isEnabled=!busyNow&&lastText.isNotBlank()}
  if(::evidenceStatus.isInitialized)refreshEvidenceStatus()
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
 private fun clearOcrSpeechState(){
  ocrStreamFlush?.let{ui.removeCallbacks(it)};ocrStreamFlush=null
  ocrStreamSerial=null;ocrStreamTaskId=null;ocrStreamAuto=false;ocrSpeechGate=null
  ocrStreamBuffer.setLength(0);ocrStreamQueue.clear();ocrStreamFinished=false;ocrStreamFailed=false
  ocrStreamInFlight=0;ocrStreamIndex=0;ocrStreamFirstQueued=false;ocrStreamStartedAt=0L
 }
 private fun beginOcrSpeechStream(task:CameraTask,origin:Long){
  ocrStreamSerial=serial;ocrStreamTaskId=task.id;ocrStreamAuto=task.auto
  ocrSpeechGate=OcrSpeechGate(task.auto,previousAutoText,task.bypass)
  ocrStreamStartedAt=now();speechOrigin=origin
  cameraLog("OCR_TTS_STREAM_BEGIN task=${task.id} auto=${task.auto} dedupe_hold=${task.auto&&!task.bypass&&previousAutoText.isNotBlank()}")
  voiceStatus.text="等待首段OCR文字"
 }
 private fun appendOcrSpeechSegment(task:CameraTask,segment:String){
  if(ocrStreamTaskId!=task.id||ocrStreamSerial!=serial||ocrStreamFinished||segment.isBlank())return
  val ready=ocrSpeechGate?.accept(segment).orEmpty()
  for(part in ready)queueOcrSpeechText(part)
  if(!previewOn)cameraText.append(segment+"\n")
  cameraLog("OCR_STREAM_ROW task=${task.id} chars=${segment.length} released=${ocrSpeechGate?.released==true}")
 }
 private fun queueOcrSpeechText(text:String){
  val filtered=filterSpeech(text).trim()
  if(filtered.isBlank())return
  if(ocrStreamBuffer.isNotEmpty())ocrStreamBuffer.append("，")
  ocrStreamBuffer.append(filtered)
  if(ocrStreamBuffer.length>=24||filtered.any{it in "。！？；.!?;"})flushOcrSpeechBuffer()
  else scheduleOcrSpeechFlush()
 }
 private fun scheduleOcrSpeechFlush(){
  ocrStreamFlush?.let{ui.removeCallbacks(it)}
  val active=ocrStreamSerial?:return
  val r=Runnable{ocrStreamFlush=null;if(ocrStreamSerial==active&&serial==active)flushOcrSpeechBuffer()}
  ocrStreamFlush=r;ui.postDelayed(r,220)
 }
 private fun flushOcrSpeechBuffer(){
  ocrStreamFlush?.let{ui.removeCallbacks(it)};ocrStreamFlush=null
  val value=ocrStreamBuffer.toString().trim();ocrStreamBuffer.setLength(0)
  if(value.isNotBlank())for(chunk in SpeechChunks.split(value,TextToSpeech.getMaxSpeechInputLength()))ocrStreamQueue.addLast(chunk)
  pumpOcrSpeechQueue()
 }
 private fun pumpOcrSpeechQueue(){
  val active=ocrStreamSerial?:return
  if(active!=serial||!ttsReady||ttsFailed||ocrStreamFailed)return
  val engine=tts?:return
  while(ocrStreamInFlight<3&&ocrStreamQueue.isNotEmpty()){
   val chunk=ocrStreamQueue.removeFirst();val index=ocrStreamIndex++
   if(index==0){queuedAt=now();voiceNote("OCR首段入队："+(queuedAt-ocrStreamStartedAt)+" ms")}
   val id=active.toString()+":"+index
   ocrStreamInFlight++
   val code=engine.speak(chunk,if(!ocrStreamFirstQueued)TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,null,id)
   if(code!=TextToSpeech.SUCCESS){ocrStreamInFlight=(ocrStreamInFlight-1).coerceAtLeast(0);failOcrSpeechStream(code);return}
   ocrStreamFirstQueued=true
   speechEvidence?.tts(id,chunk)
   cameraLog("TTS_STREAM_ENQUEUE task=$ocrStreamTaskId utterance=$index chars=${chunk.length} inflight=$ocrStreamInFlight")
  }
  maybeFinishOcrSpeechStream()
 }
 private fun onOcrStreamUtteranceDone(id:String){
  val active=ocrStreamSerial?:return
  if(active!=serial||!id.startsWith(active.toString()+":"))return
  ocrStreamInFlight=(ocrStreamInFlight-1).coerceAtLeast(0)
  if(id==active.toString()+":0")voiceNote("OCR首段朗读完成："+(now()-ocrStreamStartedAt)+" ms")
  pumpOcrSpeechQueue()
 }
 private fun maybeFinishOcrSpeechStream(){
  val active=ocrStreamSerial?:return
  if(active!=serial||!ocrStreamFinished||ocrStreamInFlight>0||ocrStreamQueue.isNotEmpty()||ocrStreamBuffer.isNotEmpty())return
  val taskId=ocrStreamTaskId;val auto=ocrStreamAuto;val elapsed=now()-ocrStreamStartedAt
  cameraLog("TTS_STREAM_DONE task=$taskId elapsed_ms=$elapsed utterances=$ocrStreamIndex")
  clearOcrSpeechState();voiceNote("OCR流式朗读自然完成：${elapsed} ms")
  if(auto&&autoSpeech==taskId)speechFinished()
 }
 private fun finishOcrSpeechStream(task:CameraTask,text:String):Boolean{
  if(ocrStreamTaskId!=task.id||ocrStreamSerial!=serial)return false
  if(ocrStreamFailed){val auto=ocrStreamAuto;clearOcrSpeechState();if(auto)speechError();return true}
  val tail=ocrSpeechGate?.finish(text,false).orEmpty()
  for(part in tail)queueOcrSpeechText(part)
  ocrStreamFinished=true
  flushOcrSpeechBuffer();pumpOcrSpeechQueue();maybeFinishOcrSpeechStream()
  return true
 }
 private fun discardOcrSpeechStream(){
  if(ocrStreamSerial!=null){cameraLog("TTS_STREAM_DISCARD task=$ocrStreamTaskId");clearOcrSpeechState()}
 }
 private fun failOcrSpeechStream(code:Int){
  if(ocrStreamFailed)return
  val auto=ocrStreamAuto;val taskId=ocrStreamTaskId
  ocrStreamFailed=true;ocrStreamQueue.clear();ocrStreamBuffer.setLength(0);ocrStreamFinished=true
  tts?.stop();cameraLog("TTS_STREAM_ERROR task=$taskId code=$code");voiceNote("OCR流式朗读失败：$code")
  if(auto&&autoSpeech!=null){clearOcrSpeechState();speechError()}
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
 private fun voiceNote(s:String){voiceStatus.text=s;output.append("\nTTS "+s+"\n");speechEvidence?.event("TTS "+s);if(speechRun.isNotEmpty())runCatching{recordHistory("TTS run="+speechRun+" "+s+" callback_only=1")}.onFailure{status.text="诊断写入失败："+it.message}}
 private fun stopSpeech(){speechEvidence?.event("TTS_STOP serial="+serial);cloudSpeech=null;serial++;clearOcrSpeechState();pending=null;tts?.stop();voiceStatus.text="朗读已停止"}
 private fun initSpeech(){
  tts=TextToSpeech(this,{result->runOnUiThread{
   if(isDestroyed)return@runOnUiThread
   ttsReady=result==TextToSpeech.SUCCESS;ttsFailed=!ttsReady
   if(ttsReady){
    if(!OcrPreferences.followRate(this))tts?.setSpeechRate(OcrPreferences.rate(this))
    tts?.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
     override fun onStart(id:String){val at=now();runOnUiThread{
      if(!isDestroyed&&id.startsWith(serial.toString()+":"))speechEvidence?.event("TTS_ON_START id=$id elapsed_ms="+(at-speechOrigin))
      if(!isDestroyed&&id==serial.toString()+":0")voiceNote("首段开始回调："+(at-speechOrigin)+" ms；入队至回调："+(at-queuedAt)+" ms")
     }}
     override fun onDone(id:String){val at=now();runOnUiThread{
      if(isDestroyed)return@runOnUiThread
      if(id.startsWith(serial.toString()+":"))speechEvidence?.event("TTS_ON_DONE id=$id elapsed_ms="+(at-speechOrigin))
      val cloud=cloudSpeech
      if(cloud!=null&&cloud.serial==serial&&cloud.pending.remove(id)){pumpCloudSpeech(cloud);return@runOnUiThread}
      if(ocrStreamSerial==serial&&id.startsWith(serial.toString()+":")){onOcrStreamUtteranceDone(id)}
      else if(cloudRequest==null&&id==serial.toString()+":"+lastIndex){voiceNote("朗读完成回调："+(at-speechOrigin)+" ms");speechFinished()}
     }}
     override fun onError(id:String){onError(id,TextToSpeech.ERROR)}
     override fun onError(id:String,errorCode:Int){runOnUiThread{
      if(!isDestroyed&&id.startsWith(serial.toString()+":")){
       if(cloudSpeech?.serial==serial){cloudSpeech?.let{failCloudSpeech(it,errorCode)}}
       else if(ocrStreamSerial==serial)failOcrSpeechStream(errorCode)
       else{stopSpeech();voiceNote("系统 TTS 错误："+errorCode);speechError()}
      }
     }}
    })
    voiceStatus.text="系统 TTS 已就绪"
    val p=pending;pending=null;if(p!=null)speak(p.first,p.second)
    pumpOcrSpeechQueue();cloudSpeech?.let{pumpCloudSpeech(it)}
   }else{cloudSpeech?.let{failCloudSpeech(it,TextToSpeech.ERROR)};pending=null;if(ocrStreamSerial==serial){ocrStreamFailed=true;voiceNote("系统 TTS 初始化失败，请检查手机文字转语音设置")}else{voiceNote("系统 TTS 初始化失败，请检查手机文字转语音设置");speechError()}}
  }},OcrPreferences.engine(this).ifBlank{null})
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
   speechEvidence?.tts(serial.toString()+":"+i,chunk)
  }
 }
 override fun onDestroy(){if(cameraMode){gate.pause();phone?.close();shutter?.release();latestInput=null;ui.removeCallbacksAndMessages(null)};clearOcrSpeechState();cloudRequest?.cancel();cloudRequest=null;cloudWorker.shutdownNow();serial++;pending=null;tts?.stop();tts?.shutdown();tts=null;worker.execute{runCatching{db?.close()};runCatching{reader?.close()};runCatching{gpu?.close()};source?.recycle();source=null};worker.shutdown();super.onDestroy()}
 override fun onCreate(state:Bundle?){super.onCreate(state)
  val bg=0xFF091B32.toInt();val panel=0xFF183553.toInt();val white=0xFFF3F8FF.toInt();val sub=0xFFC3D7EF.toInt()
  fun rounded(color:Int,radius:Int)=android.graphics.drawable.GradientDrawable().apply{setColor(color);cornerRadius=dp(radius).toFloat()}
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(bg);setPadding(dp(12),dp(12),dp(12),dp(12))}
  window.statusBarColor=bg;window.navigationBarColor=bg;window.decorView.systemUiVisibility=0
  val bar=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL};root.addView(bar,LinearLayout.LayoutParams(-1,dp(66)))
  val back=Button(this).apply{text="‹";textSize=30f;setTextColor(white);background=rounded(0xFF265077.toInt(),16);setOnClickListener{finish()};contentDescription="返回"};bar.addView(back,LinearLayout.LayoutParams(dp(58),dp(62)))
  bar.addView(TextView(this).apply{text="运行诊断";textSize=25f;setTextColor(white);setTypeface(null,android.graphics.Typeface.BOLD);gravity=Gravity.CENTER_VERTICAL;setPadding(dp(9),0,0,0)},LinearLayout.LayoutParams(0,-1,1f))
  val scroll=ScrollView(this);val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(4),dp(10),dp(4),dp(18))}
  root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));scroll.addView(box);setContentView(root)
  history=ExperimentHistory(this)
  if(Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener{v,i->val bars=i.getInsets(WindowInsets.Type.systemBars());v.setPadding(dp(12)+bars.left,dp(12)+bars.top,dp(12)+bars.right,dp(12)+bars.bottom);i}
  fun label(t:String)=TextView(this).apply{text=t;textSize=16f;setTextColor(sub);setPadding(dp(8),dp(8),dp(8),dp(8));box.addView(this)}
  fun decorate(parent:LinearLayout){for(i in 0 until parent.childCount){val child=parent.getChildAt(i);if(child is Button){child.isAllCaps=false;child.textSize=19f;child.setTextColor(white);child.background=rounded(panel,15);child.minHeight=dp(60);child.setPadding(dp(16),dp(8),dp(16),dp(8));child.layoutParams=LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)}}else if(child is LinearLayout)decorate(child)}}
  val diagnosticChoices=arrayOf("关闭（仅异常）","基础诊断","完整图像取证")
  evidenceStatus=label("")
  Button(this).apply{text="诊断模式："+diagnosticChoices[OcrEvidence.mode(this@MainActivity)];box.addView(this);setOnClickListener{
   if(!busyNow)android.app.AlertDialog.Builder(this@MainActivity).setTitle("诊断模式").setSingleChoiceItems(diagnosticChoices,OcrEvidence.mode(this@MainActivity)){dialog,i->
    OcrPreferences.prefs(this@MainActivity).edit().putInt("diagnostic_mode",i).apply();text="诊断模式："+diagnosticChoices[i];refreshEvidenceStatus();dialog.dismiss()
   }.setNegativeButton("取消",null).show()
  }}
  Button(this).apply{text="导出完整取证包（ZIP）";box.addView(this);setOnClickListener{
   if(!busyNow)startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{type="application/zip";addCategory(Intent.CATEGORY_OPENABLE);putExtra(Intent.EXTRA_TITLE,"BlueStar_OCR_Diagnostics.zip")},24)
  }}
  Button(this).apply{text="清理取证与累计日志";box.addView(this);setOnClickListener{
   if(!busyNow)android.app.AlertDialog.Builder(this@MainActivity).setMessage("确认删除全部取证图片和累计诊断日志？请先导出。").setNegativeButton("取消",null).setPositiveButton("删除"){_,_->OcrEvidence.clear(this@MainActivity){ok->runOnUiThread{if(ok)runCatching{history.clear()};refreshEvidenceStatus();Toast.makeText(this@MainActivity,if(ok)"已清理取证文件和日志"else "清理失败",Toast.LENGTH_SHORT).show()}}}.show()
  }}
  choose=Button(this).apply{text="选择相册原图";box.addView(this);setOnClickListener{stopSpeech();startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="image/*";addCategory(Intent.CATEGORY_OPENABLE)},9)}}
  preview=ImageView(this).apply{adjustViewBounds=true;maxHeight=650;box.addView(this)}
  val advanced=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;visibility=View.GONE}
  Button(this).apply{text="同图CPU/GPU对照参数 ›";box.addView(this);setOnClickListener{advanced.visibility=if(advanced.visibility==View.VISIBLE)View.GONE else View.VISIBLE;text=if(advanced.visibility==View.VISIBLE)"收起对照参数" else "同图CPU/GPU对照参数 ›"}}
  box.addView(advanced)
  dbSize=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,DbResolution.sizes.map{DbResolution.label(it)});setSelection(DbResolution.defaultIndex);advanced.addView(this)}
  mode=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("官方原框（还原实验）","智能主阅读区（保留原版）"));setSelection(1);advanced.addView(this)}
  threads=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("CPU 4线程","CPU 2线程","CPU 6线程（默认）"));setSelection(2);advanced.addView(this)}
  backend=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("原版 ORT CPU（原宽度对照）","CPU＋GPU 协同（固定宽度）","GPU单独识别（固定宽度）","ORT CPU（固定宽度精度对照）","GPU原始形状（精度诊断）","GPU原宽度（仅尾批补齐）","CPU＋GPU协同（原始宽度，尾批CPU）","GPU尾批优先（新会话诊断）"));setSelection(6);advanced.addView(this)}
  tuningChoice=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("GPU FAST（v0.1.5基线）","GPU NONE（FP32对照）","GPU NONE（FP16存储＋FP32计算）","GPU NONE（FP16存储＋FP16计算，均值修复默认）"));setSelection(3);advanced.addView(this)}
  run=Button(this).apply{text="识别 / 同图复测";box.addView(this);setOnClickListener{test()}}
  cloudSettings=Button(this).apply{text="云端 AI · "+OcrCloudPanel.description(this@MainActivity);box.addView(this);setOnClickListener{if(!busyNow)OcrCloudPanel.show(this@MainActivity){text="云端 AI · "+OcrCloudPanel.description(this@MainActivity)}}}
  cloudSwitch=Switch(this).apply{isChecked=OcrCloudPanel.enabled(this@MainActivity);visibility=View.GONE}
  status=label("请选择图片")
  voiceStatus=label("系统 TTS 初始化中")
  replay=Button(this).apply{text="重新朗读原文";isEnabled=false;box.addView(this);setOnClickListener{if(cloudRequest==null){speechRun=currentRun+"/replay";speak(lastText,now())}}}
  stopVoice=Button(this).apply{text="停止朗读 / 取消云端";box.addView(this);setOnClickListener{val wasCloud=cloudRequest!=null;cloudRequest?.cancel();cloudRequest=null;stopSpeech();if(wasCloud){status.text="云端已取消 · 本地原文已保留";busy(false)}}}
  cloudAgain=Button(this).apply{text="云端复测上次原文";isEnabled=false;box.addView(this);setOnClickListener{if(!busyNow&&lastText.isNotBlank()){busy(true);startCloud(lastLayout.ifBlank{lastText},now(),currentRun+"/cloud-replay")}}}
  cloudResult=label("");cloudResult.setTextIsSelectable(true)
  Button(this).apply{text="导出累计日志（TXT）";box.addView(this);setOnClickListener{
   if(!busyNow)startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{type="text/plain";addCategory(Intent.CATEGORY_OPENABLE);putExtra(Intent.EXTRA_TITLE,"OpenOCR_CPU_GPU_history.txt")},11)
  }}
  Button(this).apply{text="查看 / 复制本次诊断";box.addView(this);setOnClickListener{
   val value=output.text.toString()+"\n原文：\n"+raw.text
   android.app.AlertDialog.Builder(this@MainActivity).setTitle("本次诊断").setMessage(value.ifBlank{"暂无本次结果"}).setPositiveButton("复制"){_,_->copy(value)}.setNegativeButton("关闭",null).show()
  }}
  raw=label("");raw.setTextIsSelectable(true)
  output=TextView(this)
  applyOcrSettings()
  lastText=OcrPreferences.prefs(this).getString("last_original","").orEmpty();lastLayout=OcrPreferences.prefs(this).getString("last_layout",lastText).orEmpty();raw.text=lastText;replay.isEnabled=lastText.isNotBlank();cloudAgain.isEnabled=lastText.isNotBlank();run.isEnabled=source!=null
  decorate(box);refreshEvidenceStatus()
  if(cameraMode)renderCamera()
  initSpeech()
 }
 private fun refreshEvidenceStatus(){
  if(!::evidenceStatus.isInitialized)return
  val stats=OcrEvidence.stats(this)
  evidenceStatus.text="图像取证："+if(OcrEvidence.mode(this)==2)"已开启 · 已保存 "+stats.first+" 组，待完成/异常 "+stats.second+" 组" else "未开启 · 已保存 "+stats.first+" 组"
 }
 private fun pumpCloudSpeech(state:CloudSpeech){
  if(cloudSpeech!==state||state.serial!=serial||state.failed)return
  if(ttsFailed){failCloudSpeech(state,TextToSpeech.ERROR);return}
  if(!ttsReady)return
  val engine=tts?:return
  while(state.pending.size<3&&state.queue.isNotEmpty()){
   val chunk=state.queue.removeFirst();val i=state.next++;val id=serial.toString()+":"+i
   if(i==0){speechOrigin=state.origin;queuedAt=now();voiceNote("云端首段入队："+(queuedAt-state.origin)+" ms")}
   state.pending.add(id)
   val code=engine.speak(chunk,if(i==0)TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,null,id)
   if(code!=TextToSpeech.SUCCESS){state.pending.remove(id);failCloudSpeech(state,code);return}
   state.evidence?.tts(id,chunk)
  }
  if(state.finished&&state.queue.isEmpty()&&state.pending.isEmpty()){
   cloudSpeech=null;voiceNote("云端流式朗读自然完成："+(now()-state.origin)+" ms")
  }
 }
 private fun failCloudSpeech(state:CloudSpeech,code:Int){
  if(cloudSpeech!==state||state.failed)return
  state.failed=true;state.queue.clear();state.pending.clear();tts?.stop()
  state.evidence?.event("CLOUD_TTS_FAILED code="+code);voiceNote("云端朗读失败："+code)
 }
 private fun startCloud(text:String,origin:Long,runId:String){
  if(text.isBlank()){busy(false);return}
  stopSpeech();lastIndex=-1;speechRun=runId;cloudResult.text="";status.text="本地识别完成 · 云端整理中"
  val evidence=currentEvidence?.takeIf{it.id==runId};speechEvidence=evidence
  val state=CloudSpeech(serial,origin,evidence);cloudSpeech=state
  val req=OcrCloudPanel.Request();cloudRequest=req
  val dispatch=now();val spoken=StringBuilder()
  evidence?.event("CLOUD_DISPATCH image_sent=0 coordinate_metadata_sent=0")
  cloudWorker.execute{
   try{
    val result=req.run(applicationContext,text,onRequest={prompt->evidence?.put("06_cloud_request.txt",prompt)},onDiagnostic={event->val line="CLOUD run=$runId "+event;evidence?.event(line);runCatching{history.append(line)}}){part->runOnUiThread{
     if(isDestroyed||cloudRequest!==req)return@runOnUiThread
     if(spoken.isNotEmpty())spoken.append("\n")
     spoken.append(part);cloudResult.text=spoken.toString();if(cameraMode)cameraText.text=spoken.toString()
     evidence?.append("cloud_speakable_parts.txt",part)
     if(cloudSpeech===state&&!state.failed){
      for(chunk in SpeechChunks.split(filterSpeech(part),TextToSpeech.getMaxSpeechInputLength()))if(chunk.isNotBlank())state.queue.addLast(chunk)
      pumpCloudSpeech(state)
     }
    }}
    evidence?.put("07_cloud_response.txt",result.text)
    runOnUiThread{
     if(isDestroyed||cloudRequest!==req)return@runOnUiThread
     cloudRequest=null;cloudResult.text=result.text;if(cameraMode)cameraText.text=result.text
     if(cloudSpeech===state&&!state.failed){
      if(state.next==0&&state.queue.isEmpty())for(chunk in SpeechChunks.split(filterSpeech(result.text),TextToSpeech.getMaxSpeechInputLength()))if(chunk.isNotBlank())state.queue.addLast(chunk)
      state.finished=true;pumpCloudSpeech(state)
     }
     val log="CLOUD run=$runId model="+result.model+" request_bytes="+result.bytes+" image_sent=0 prompt_tokens="+result.inputTokens+" completion_tokens="+result.outputTokens+" network_ms="+result.networkMs+" first_text_ms="+result.firstTextMs+" first_speakable_ms="+result.firstSpeakableMs+" click_to_complete_ms="+(now()-origin)+" dispatch_after_ocr_ms="+(dispatch-origin)+" cloud_ok=1"
     evidence?.event(log);runCatching{recordHistory(log)};output.append("\n"+log+"\n");status.text=if(state.failed)"云端整理完成 · TTS入队失败，本地原文保留" else "云端整理完成 · 本地原文已保留";busy(false)
    }
   }catch(t:Exception){runOnUiThread{
    if(isDestroyed||cloudRequest!==req){evidence?.event("CLOUD_CANCELLED");return@runOnUiThread}
    cloudRequest=null;val hadSpeech=state.next>0;stopSpeech();val reason=OcrCloudPanel.safeError(t.message?:t.javaClass.simpleName);val log="CLOUD run=$runId cloud_ok=0 model="+OcrCloudPanel.selectedModel(this)+" elapsed_ms="+(now()-dispatch)+" reason="+reason;evidence?.event(log);runCatching{recordHistory(log)}
    status.text="云端整理失败："+reason+"；本地原文已保留";busy(false)
    if(cameraMode){cameraText.text=lastText;Toast.makeText(this,"云端整理失败："+reason,Toast.LENGTH_LONG).show()}
    if(!hadSpeech&&lastText.isNotBlank()){speechEvidence=evidence;speak(lastText,origin)}
   }}
  }
 }
 private fun copy(s:String){
  if(s.toByteArray(Charsets.UTF_8).size>300000){Toast.makeText(this,"内容过长，请导出完整日志",Toast.LENGTH_LONG).show();return}
  runCatching{(getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("OpenOCR",s))}.onSuccess{Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show()}.onFailure{status.text="复制失败："+it.message}
 }
 override fun onActivityResult(req:Int,res:Int,data:Intent?){super.onActivityResult(req,res,data)
  if(req==24&&res==RESULT_OK){val uri=data?.data?:return;try{val out=contentResolver.openOutputStream(uri)?:error("无法打开导出文件");status.text="正在导出取证包";OcrEvidence.export(this,history,out){error->runOnUiThread{if(!isDestroyed)status.text=if(error==null)"取证包已导出"else "取证导出失败：$error";refreshEvidenceStatus();Toast.makeText(this,if(error==null)"取证包已导出"else error,Toast.LENGTH_LONG).show()}}}catch(t:Throwable){status.text="导出失败："+t.message};return}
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
    runOnUiThread{if(isDestroyed){if(previewImage!==bm)previewImage.recycle();bm.recycle();return@runOnUiThread};preview.setImageBitmap(previewImage);source?.recycle();source=bm;sourceCapture=EvidenceSource.album(this@MainActivity,uri,hash);sampleId=hash;lastText="";lastLayout="";raw.text="";cloudResult.text="";output.text="";replay.isEnabled=false;status.text="原图 "+bm.width+"×"+bm.height+" · "+hash.take(12)+" · 累计日志 "+history.size()+" bytes";busy(false)}
   }catch(t:Throwable){runOnUiThread{status.text=t.toString();busy(false)}}
  }
 }
 private fun busy(v:Boolean){busyNow=v;cloudSettings.isEnabled=!v;cloudSwitch.isEnabled=!v;cloudAgain.isEnabled=!v&&lastText.isNotBlank();choose.isEnabled=!v;run.isEnabled=!v&&source!=null;mode.isEnabled=!v;threads.isEnabled=!v;dbSize.isEnabled=!v;backend.isEnabled=!v;tuningChoice.isEnabled=!v}
 private fun test(task:CameraTask?=null){
  if(busyNow)return
  val clicked=task?.origin?:now();val bm=source?:return;val capture=sourceCapture
  val official=mode.selectedItemPosition==0
  val name=if(official)"官方原框" else "智能主阅读区（原版）"
  val nt=listOf(4,2,6)[threads.selectedItemPosition]
  val longSide=DbResolution.sizes[dbSize.selectedItemPosition]
  val selected=backend.selectedItemPosition
  val tuning=GpuTuning.fromWire(tuningChoice.selectedItemPosition)
  val backendName=listOf("ORT_CPU","CPU_GPU","GPU_ONLY","ORT_CPU_FIXED","GPU_EXACT","GPU_TAIL_FIXED","CPU_GPU_EXACT","GPU_TAIL_FIRST")[selected]
  val coopMode=when(selected){1->CoopMode.MIXED_FIXED;2->CoopMode.GPU_FIXED;3->CoopMode.CPU_FIXED;4->CoopMode.GPU_EXACT;5->CoopMode.GPU_TAIL_FIXED;6->CoopMode.MIXED_EXACT;7->CoopMode.GPU_TAIL_FIRST;else->null}
  val needsGpu=coopMode!=null&&!coopMode.cpuOnly
  val runId=UUID.randomUUID().toString();currentRun=runId;speechRun=""
  val sample=sampleId
  val header="BEGIN run=$runId sample_sha256=$sample backend=$backendName mode=$name source=${bm.width}x${bm.height} db=$longSide cpu_threads=$nt device=${Build.MODEL} sdk=${Build.VERSION.SDK_INT} time_ms=${System.currentTimeMillis()} db_cache=forced_miss gpu_tuning=${if(needsGpu)tuning.name else "NA"} thermal_start="+(if(Build.VERSION.SDK_INT>=29)(getSystemService(POWER_SERVICE) as PowerManager).currentThermalStatus else -1)
  try{recordHistory(header.replaceFirst("BEGIN","START"))}catch(t:Throwable){status.text="无法保存诊断："+t.message;if(task!=null)cameraFinished(task,null,status.text.toString());return}
  stopSpeech();lastText="";lastLayout="";raw.text="";cloudResult.text="";replay.isEnabled=false;testStart=clicked
  val evidence=OcrEvidence.begin(this,runId,org.json.JSONObject().put("run",runId).put("task_id",task?.id?:org.json.JSONObject.NULL).put("device",Build.MODEL).put("sdk",Build.VERSION.SDK_INT).put("source_width",bm.width).put("source_height",bm.height).put("expected_db_long_side",longSide).put("backend",backendName).put("cpu_threads",nt).put("precision",tuning.name).put("mode",name).put("origin_elapsed_ms",clicked).put("pss_start_kb",Debug.getPss()).put("sample_id",sample))
  currentEvidence=evidence;speechEvidence=evidence;speechRun=runId
  runCatching{history.append("EVIDENCE run=$runId mode="+OcrEvidence.mode(this)+" initialized="+(evidence!=null))}
  evidence?.event("OCR_START")
  val streamOcr=task!=null&&(task.auto||!OcrCloudPanel.enabled(this))
  if(streamOcr)beginOcrSpeechStream(task!!,clicked)
  busy(true);output.text="";status.text="OpenOCR RepViT-DB 定位中"
  worker.execute{
   val details=StringBuilder(header).append("\n")
   fun note(s:String){details.append(s).append("\n")}
   var evidenceBoxes=emptyList<FloatArray>();var evidenceTaken=false
   fun takeEvidence(){if(!evidenceTaken){evidenceTaken=true;runCatching{OcrEvidence.images(applicationContext,evidence,capture,bm,evidenceBoxes)}.onFailure{evidence?.event("IMAGE_CAPTURE_FAILED "+it.javaClass.simpleName)}}}
   try{
    val start=now()
    if(db==null||dbThreads!=nt){db?.close();db=null;db=DbLocator(this,nt);dbThreads=nt}
    db!!.clearProbability()
    val init=now();val found=db!!.locate(bm,longSide,official);val detected=now()
    val diagnostic=db!!.lastDiagnostic
    if(evidence!=null)evidenceBoxes=found.map{it.points.copyOf()}
    note("PSS_AFTER_DB kb="+Debug.getPss())
    note(diagnostic+"\n"+found.mapIndexed{i,q->"raw=$i det=${q.score} quad=${q.points.contentToString()}"}.joinToString("\n"))
    if(found.isEmpty()&&task!=null){note("EMPTY task="+task.id+"\nEND run=$runId success=1");takeEvidence();evidence?.put("04_ocr_raw.txt","");evidence?.put("05_local_layout.txt","");evidence?.put("09_diagnostics.txt",details.toString());recordHistory(details.toString());runOnUiThread{if(!isDestroyed)cameraFinished(task,"")};return@execute}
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
    val streamRowStarts=IntArray(rows.size);var streamOffset=0
    for(i in rows.indices){streamRowStarts[i]=streamOffset;streamOffset+=rows[i].size}
    val streamRowParts=Array(rows.size){arrayOfNulls<String>(rows[it].size)}
    var streamRowCursor=0
    fun publishStreamAnswer(flatIndex:Int,answer:Reader.Answer){
     if(!streamOcr||task==null||flatIndex !in 0 until streamOffset)return
     val rowIndex=streamRowStarts.indexOfLast{it<=flatIndex};if(rowIndex<0)return
     val col=flatIndex-streamRowStarts[rowIndex]
     val keep=!official||answer.confidence>=.5f
     streamRowParts[rowIndex][col]=if(keep&&answer.text.isNotBlank())answer.text else ""
     while(streamRowCursor<rows.size&&streamRowParts[streamRowCursor].all{it!=null}){
      val segment=streamRowParts[streamRowCursor].filterNotNull().filter{it.isNotBlank()}.joinToString(" ")
      if(segment.isNotBlank())runOnUiThread{if(!isDestroyed&&currentTask?.id==task.id&&gate.accepts(task.id))appendOcrSpeechSegment(task,segment)}
      streamRowCursor++
     }
    }
    val rgba=Mat();val bgr=Mat()
    try{
     if(official){Utils.bitmapToMat(bm,rgba);Imgproc.cvtColor(rgba,bgr,Imgproc.COLOR_RGBA2BGR);rgba.release()}
     // Bounded batches preserve official ordering and avoid holding all crops in memory.
     val batch=if(official)engine.officialBatchSize else 1
     val parallel=coopMode?.let{selectedMode->
      val client=gpu
      val before=client?.completedInferences?:0L
      try{engine.cooperate(bm,bgr,rows.flatten(),official,client,selectedMode,::note,onAnswer={index,answer->publishStreamAnswer(index,answer)})}
      catch(t:GpuTransportLost){
       // Only the known race between preflight and the first GPU send.
       // Reader has joined both lanes; no partial result is ever published.
       if(client==null||!GpuRecoveryPolicy.allow(selectedMode,t.beforeSend,before,client.completedInferences))throw t
       note("GPU_PRE_DISPATCH_RECOVERY attempt=1 discarded_partial_results=1 reason="+t.message)
       ensureGpu(nt,tuning,::note,forceNew=true)
       engine.cooperate(bm,bgr,rows.flatten(),official,gpu,selectedMode,::note,onAnswer={index,answer->publishStreamAnswer(index,answer)})
      }
     }
     var cooperativeIndex=0;var recognizedIndex=0
     for(index in rows.indices step batch){
      val batchAt=now()
      val chunk=rows.subList(index,min(rows.size,index+batch))
      val answers=if(official&&parallel==null)engine.readOfficial(bgr,chunk.flatten())else emptyList()
      var ai=0
      for((ri,row) in chunk.withIndex()){
       val parts=mutableListOf<String>();val rawParts=mutableListOf<String>()
       for((ci,b) in row.withIndex()){
        val ans=if(parallel!=null)parallel[cooperativeIndex++]else if(official)answers[ai++]else engine.read(bm,b,true)
        if(parallel==null)publishStreamAnswer(recognizedIndex,ans)
        recognizedIndex++
        val suspect=if(official)ans.confidence<.5f else ans.text.isBlank()||ans.confidence<.75f||ans.minConfidence<.65f||(ans.text.count{!it.isWhitespace()}<=2&&b.score<.55f&&ans.confidence<.8f)
        val keep=!official||ans.confidence>=.5f
        compared.add(ans);keepFlags.add(keep)
        if(!keep)dropped++
        if(ans.text.isNotBlank()&&keep)rawParts.add(ans.text)
        count++;if(suspect)uncertain++;if(ans.text.isBlank())blank++
        parts.add(if(suspect)"[待核:${ans.text}]"else ans.text.ifBlank{"[未识别]"})
        notes.add("cell row=${index+ri+1} col=${ci+1} quad=${b.points.contentToString()} det=${b.score} rec=${ans.confidence} min=${ans.minConfidence} width=${ans.width} suspect=$suspect keep=$keep text=${ans.text}")
       }
       if(rawParts.isNotEmpty())rawLines.add(rawParts.joinToString(" "))
       if(parts.isNotEmpty())lines.add(parts.joinToString(" | "))
       if(first<0&&parallel==null)first=now()-begin
      }
      if(parallel==null)note("CPU_BASE_BATCH row_start="+(index+1)+" rows="+chunk.size+" crops="+chunk.sumOf{it.size}+" prep_infer_decode_wall_ms="+(now()-batchAt))
     }
     if(parallel!=null)check(cooperativeIndex==parallel.size)
    }finally{rgba.release();bgr.release()}
    val rec=now()-begin;val total=detected-init+pMs+rec+focusMs
    val original=rawLines.joinToString("\n");val done=now()
    val layoutAt=now()
    val layoutCells=rows.flatten().mapIndexedNotNull{i,b->val a=compared[i];if(!keepFlags[i]||a.text.isBlank())null else b.rect.let{LocalTextLayout.Cell(a.text,it.left,it.top,it.right,it.bottom)}}
    val layout=LocalTextLayout.organize(layoutCells,bm.width)
    note("LOCAL_LAYOUT policy="+layout.policy+" cells="+layout.cells+" ms="+(now()-layoutAt)+" chars="+layout.text.length+" pss_after_rec_kb="+Debug.getPss())
    evidence?.put("04_ocr_raw.txt",original);evidence?.put("05_local_layout.txt",layout.text)
    evidence?.put("recognized_cells.json",org.json.JSONArray().apply{rows.flatten().forEachIndexed{i,b->put(org.json.JSONObject().put("index",i).put("text",compared[i].text).put("keep",keepFlags[i]).put("confidence",compared[i].confidence.toDouble()).put("min_confidence",compared[i].minConfidence.toDouble()).put("quad",org.json.JSONArray(b.points.toList())))}}.toString(2))
    takeEvidence()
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
    recordHistory(details.toString());evidence?.put("09_diagnostics.txt",details.toString());evidence?.event("OCR_COMPLETE elapsed_ms="+(done-clicked))
    runOnUiThread{if(!isDestroyed){
     if(task!=null){if(gate.accepts(task.id)){speechRun=runId;speechEvidence=evidence;OcrPreferences.prefs(this).edit().putString("last_layout",layout.text).apply()};cameraFinished(task,original,layout=layout.text);return@runOnUiThread}
     output.text=details.toString();raw.text=original;lastText=original;lastLayout=layout.text;OcrPreferences.prefs(this).edit().putString("last_original",original).putString("last_layout",layout.text).apply();replay.isEnabled=original.isNotBlank();speechRun=runId;if(OcrCloudPanel.enabled(this)&&original.isNotBlank()){startCloud(layout.text,clicked,runId)}else{speak(original,clicked);status.text="识别完成 · 历史日志 "+history.size()+" bytes";busy(false)}
    }}
   }catch(t:Throwable){
    if(needsGpu){
     gpuExitInfo(gpu,::note)
     note("GPU_SESSION_CLOSE reason=failed_run");runCatching{gpu?.close()};gpu=null
    }
    note("FAIL run=$runId backend=$backendName error="+t.stackTraceToString()+"\nEND run=$runId success=0")
    takeEvidence();evidence?.put("09_diagnostics.txt",details.toString());evidence?.event("OCR_FAILED "+t.javaClass.simpleName)
    val saved=runCatching{recordHistory(details.toString())}
    runOnUiThread{if(!isDestroyed){if(task!=null){cameraFinished(task,null,"识别失败："+t.message);return@runOnUiThread};output.text=details.toString();status.text="失败："+t.message+(if(saved.isFailure)"；历史日志写入失败" else "；已保留日志");busy(false)}}
   }
  }
 }
}
