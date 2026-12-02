package com.vobich.bluestar.openocrlab

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.os.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Size
import android.view.Surface
import android.view.WindowInsets
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import ai.onnxruntime.OrtSession
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.*

private fun clock()=SystemClock.elapsedRealtime()

internal object FrameSize {
 @Volatile var W=1920
 @Volatile var H=1080
 val BYTES:Int get()=W*H*2
 @Synchronized fun configure(w:Int,h:Int){require(w>0&&h>0&&w%2==0&&h%2==0);W=w;H=h}
}
internal object PreviewLink {
 @Volatile var rotation=90
}
internal object LiveLog {
 @Volatile var running=false
 @Volatile var automatic=false
 @Volatile var hasFrame=false
 @Volatile var status="未启动"
 @Volatile var raw=""
 @Volatile var target="蜜雪冰城"
 private val lock=Any()
 fun append(c:Context,s:String)=synchronized(lock){
  val f=File(c.filesDir,"smart-finder.log")
  try{
   if(f.length()>260000){val tail=f.readText().takeLast(120000);f.writeText(tail.substringAfter('\n',""))}
   f.appendText(System.currentTimeMillis().toString()+" "+s+"\n")
  }catch(_:Exception){}
 }
 fun read(c:Context)=synchronized(lock){runCatching{File(c.filesDir,"smart-finder.log").readText()}.getOrDefault("")}
 fun clear(c:Context)=synchronized(lock){if(!running)File(c.filesDir,"smart-finder.log").delete()}
}
class LiveActivity:ComponentActivity(){
 private val main=Handler(Looper.getMainLooper())
 private lateinit var state:TextView
 private lateinit var text:TextView
 private lateinit var mode:Spinner
 private lateinit var start:Button
 private lateinit var manual:Button
 private lateinit var auto:Button
 private lateinit var targetInput:EditText
 private lateinit var preview:PreviewView
 private var cameraProvider:ProcessCameraProvider?=null
 private var imageAnalysis:ImageAnalysis?=null
 private val analyzerExecutor=Executors.newSingleThreadExecutor()
 @Volatile private var lastFrameAt=0L
 private var cameraStarting=false
 private val refresh=object:Runnable{
  override fun run(){
   state.text=LiveLog.status
   text.text=LiveLog.raw
   start.isEnabled=!LiveLog.running&&!cameraStarting
   mode.isEnabled=!LiveLog.running&&!cameraStarting
   manual.isEnabled=LiveLog.running&&LiveLog.hasFrame
   auto.isEnabled=LiveLog.running&&LiveLog.hasFrame
   auto.text=if(LiveLog.automatic)"停止找店" else "开始找店"
   targetInput.isEnabled=!LiveLog.automatic
   main.postDelayed(this,250)
  }
 }
 override fun onCreate(b:Bundle?){
  super.onCreate(b)
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(24,32,24,24)}
  val scroll=ScrollView(this);scroll.addView(root);setContentView(scroll)
  if(Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener{v,i->val bars=i.getInsets(WindowInsets.Type.systemBars());v.setPadding(24+bars.left,16+bars.top,24+bars.right,16+bars.bottom);i}
  fun label(s:String)=TextView(this).apply{text=s;textSize=18f;root.addView(this)}
  label("蓝星智能找店手机实验版 v0.0.6\n手机后置摄像头 · 蓝星 OpenOCR 离线关键词搜索")
  preview=PreviewView(this).apply{
   contentDescription="手机后置摄像头实时预览"
   implementationMode=PreviewView.ImplementationMode.COMPATIBLE
   scaleType=PreviewView.ScaleType.FILL_CENTER
   val width=(resources.displayMetrics.widthPixels-48).coerceAtLeast(160)
   val portrait=resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_PORTRAIT
   layoutParams=LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,if(portrait)width*16/9 else width*9/16)
   root.addView(this)
  }
  label("目标默认：蜜雪冰城 · 画面分析目标 1920×1080 · 自动方向校正")
  targetInput=EditText(this).apply{setSingleLine(true);setText(LiveLog.target);hint="输入要寻找的招牌文字";textSize=18f;root.addView(this)}
  label("第一阶段：蓝星 OpenOCR 全画面文字搜索（本版尚未集成 YOLO-World）")
  mode=Spinner(this).apply{adapter=ArrayAdapter(this@LiveActivity,android.R.layout.simple_spinner_dropdown_item,listOf("官方原框（全画面）","智能主阅读区（冻结原版）"));root.addView(this)}
  start=Button(this).apply{text="启动手机摄像头";root.addView(this);setOnClickListener{begin()}}
  manual=Button(this).apply{text="单帧OCR测试（朗读当前识别文字）";isEnabled=false;root.addView(this);setOnClickListener{if(LiveLog.running)startService(Intent(this@LiveActivity,LiveService::class.java).setAction("rescan").putExtra("tap_at",clock()))}}
  auto=Button(this).apply{text="开始找店";isEnabled=false;root.addView(this);setOnClickListener{
   if(!LiveLog.running||!LiveLog.hasFrame){LiveLog.status="请先启动手机摄像头并等待实时画面";return@setOnClickListener}
   val target=targetInput.text.toString().trim()
   if(target.isBlank()){LiveLog.status="请输入要寻找的招牌文字";return@setOnClickListener}
   startService(Intent(this@LiveActivity,LiveService::class.java).setAction(if(LiveLog.automatic)"search_off" else "search_on").putExtra("target",target))
  }}
  Button(this).apply{text="停止摄像头与朗读";root.addView(this);setOnClickListener{val shouldStop=LiveLog.running||cameraStarting;stopPhoneCamera();if(shouldStop)startService(Intent(this@LiveActivity,LiveService::class.java).setAction("stop"))}}
  Button(this).apply{text="复制诊断日志";root.addView(this);setOnClickListener{copy(LiveLog.read(this@LiveActivity))}}
  Button(this).apply{text="复制当前原文";root.addView(this);setOnClickListener{copy(LiveLog.raw)}}
  Button(this).apply{text="清空诊断（停止后）";root.addView(this);setOnClickListener{LiveLog.clear(this@LiveActivity)}}
  state=label(LiveLog.status)
  text=label(LiveLog.raw);text.setTextIsSelectable(true)
  LiveLog.append(this,"APP PHONE v0.0.5 model="+Build.MODEL+" sdk="+Build.VERSION.SDK_INT)
 }
 private fun copy(s:String){
  (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("蓝星",s))
  Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show()
 }
 override fun onResume(){super.onResume();main.removeCallbacks(refresh);main.post(refresh)}
 override fun onPause(){main.removeCallbacks(refresh);super.onPause()}
 override fun onDestroy(){
  val shouldStop=LiveLog.running||cameraStarting
  stopPhoneCamera()
  analyzerExecutor.shutdown()
  if(shouldStop)runCatching{startService(Intent(this,LiveService::class.java).setAction("stop"))}
  main.removeCallbacks(refresh)
  super.onDestroy()
 }
 private fun begin(){
  if(LiveLog.running||cameraStarting)return
  if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
   requestPermissions(arrayOf(Manifest.permission.CAMERA),10);return
  }
  cameraStarting=true
  val service=Intent(this,LiveService::class.java).setAction("start").putExtra("official",mode.selectedItemPosition==0)
  try{startForegroundService(service)}catch(e:Exception){
   cameraStarting=false;LiveLog.status="识别服务启动失败："+e;LiveLog.append(this,"SERVICE_START_ERROR "+e);return
  }
  try{
   val future=ProcessCameraProvider.getInstance(this)
   future.addListener({
    if(!cameraStarting||isFinishing||isDestroyed)return@addListener
    try{
     val provider=future.get()
     cameraProvider=provider
     val rotation=preview.display?.rotation?:Surface.ROTATION_0
     val previewUseCase=Preview.Builder().setTargetRotation(rotation).build().also{it.setSurfaceProvider(preview.surfaceProvider)}
     val analysis=ImageAnalysis.Builder()
      .setResolutionSelector(ResolutionSelector.Builder()
       .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
       .setResolutionStrategy(ResolutionStrategy(Size(1280,720),ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
       .build())
      .setTargetRotation(rotation)
      .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
      .build()
     // The analyzer runs on one executor. Reuse its packed frame buffer; submitPhoneFrame
     // copies synchronously into the service-owned latest-frame buffer before this is reused.
     var reusableYuy2=ByteArray(0)
     analysis.setAnalyzer(analyzerExecutor){proxy->
      try{
       val now=SystemClock.elapsedRealtime()
       if(now-lastFrameAt>=120L){
        val p=proxy.planes
        val required=proxy.width*proxy.height*2
        if(reusableYuy2.size!=required)reusableYuy2=ByteArray(required)
        PhoneYuv420Converter.toYuy2(proxy.width,proxy.height,
         p[0].buffer,p[0].rowStride,p[0].pixelStride,
         p[1].buffer,p[1].rowStride,p[1].pixelStride,
         p[2].buffer,p[2].rowStride,p[2].pixelStride,reusableYuy2)
        LiveService.submitPhoneFrame(reusableYuy2,proxy.width,proxy.height,proxy.imageInfo.rotationDegrees)
        lastFrameAt=now
       }
      }catch(t:Throwable){LiveLog.append(this@LiveActivity,"CAMERA_FRAME_ERROR "+t)}
      finally{proxy.close()}
     }
     provider.unbindAll()
     provider.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,previewUseCase,analysis)
     imageAnalysis=analysis
     cameraStarting=false
     LiveLog.status="手机后置摄像头启动中，等待第一帧"
     LiveLog.append(this,"CAMERAX_BOUND target=1280x720 aspect=16:9 back_camera=1 strategy=KEEP_ONLY_LATEST throttle_ms=120 reusable_yuy2=1")
    }catch(e:Throwable){
     cameraStarting=false
     LiveLog.status="手机摄像头启动失败："+e.message
     LiveLog.append(this,"CAMERAX_START_ERROR "+e)
     runCatching{startService(Intent(this,LiveService::class.java).setAction("stop"))}
    }
   },ContextCompat.getMainExecutor(this))
  }catch(e:Throwable){
   cameraStarting=false
   LiveLog.status="手机摄像头初始化失败："+e.message
   LiveLog.append(this,"CAMERAX_PROVIDER_ERROR "+e)
   runCatching{startService(Intent(this,LiveService::class.java).setAction("stop"))}
  }
 }
 private fun stopPhoneCamera(){
  runCatching{imageAnalysis?.clearAnalyzer()}
  runCatching{cameraProvider?.unbindAll()}
  imageAnalysis=null
  cameraProvider=null
  cameraStarting=false
  lastFrameAt=0L
 }
 override fun onRequestPermissionsResult(r:Int,p:Array<String>,g:IntArray){
  super.onRequestPermissionsResult(r,p,g)
  if(r==10&&g.firstOrNull()==PackageManager.PERMISSION_GRANTED)begin()
  else if(r==10)LiveLog.status="相机权限未授予"
 }
}

class LiveService:Service(){
 private val main=Handler(Looper.getMainLooper())
 private val gate=java.lang.Object()
 private val cameraWorker=Executors.newSingleThreadExecutor()
 private val ocrWorker=Executors.newSingleThreadExecutor()
 @Volatile private var active=false
 private var closing=false
 private var official=true
 private var gpu:GpuClient?=null
 private var gpuThreads=0
 private var gpuGeneration=0L
 private val recognizerThreads=6
 private val coopMode=CoopMode.MIXED_EXACT
 private val gpuTuning=GpuTuning.NONE_LOW
 private var wake:PowerManager.WakeLock?=null
 private var tts:TextToSpeech?=null
 @Volatile private var voiceReady=false
 private var latest=ByteArray(0)
 private var frameRotation=90
 private var latestAt=0L
 private var latestSeq=0L
 private var lastConsumed=0L
 private var automatic=false
 private var targetText="蜜雪冰城"
 private var missCount=0
 private var lastAutoAt=0L
 private val searchIntervalMs=600L
 private var lastSpoken=""
 private var invalidatedId=0L
 private var invalidatedAt=0L
 private var generation=0L
 private var pending:Frame?=null
 private var runningOptions:OrtSession.RunOptions?=null
 private var processing=0L
 private var frameCount=0L
 private var badFrames=0L
 private var accepted=0L
 private var cancelled=0L
 private var replaced=0L
 private var completed=0L
 private var lastFrame=0L
 private var lastStats=0L
 private var launchedAt=0L
 private var maxGap=0L
 private var previousInteractive=true
 private data class Frame(val id:Long,val at:Long,val bytes:ByteArray,val requested:Long,val manual:Boolean,val seq:Long,val rotation:Int)
 companion object {
  @Volatile private var current:LiveService?=null
  fun submitPhoneFrame(bytes:ByteArray,w:Int,h:Int,rotation:Int){current?.receivePhoneFrame(bytes,w,h,rotation)}
 }
 override fun onCreate(){super.onCreate();current=this}
 override fun onBind(i:Intent?)=null
 private fun log(s:String)=LiveLog.append(this,s)
 private fun status(s:String){LiveLog.status=s}
 private fun notification():Notification{
  val nm=(getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
  nm.createNotificationChannel(NotificationChannel("smart_finder","蓝星智能找店",NotificationManager.IMPORTANCE_LOW))
  val stop=PendingIntent.getService(this,3,Intent(this,LiveService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
  val open=PendingIntent.getActivity(this,4,Intent(this,LiveActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
  return Notification.Builder(this,"smart_finder").setSmallIcon(android.R.drawable.ic_menu_camera).setContentTitle("蓝星智能找店").setContentText("手机后置摄像头关键词搜索运行中 · 点击返回").setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(null,"停止",stop).build()).build()
 }
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
  when(i?.action){
   "stop"->{halt("USER_STOP");return START_NOT_STICKY}
   "rescan"->{if(active)synchronized(gate){captureManual(i?.getLongExtra("tap_at",clock())?:clock())};return START_NOT_STICKY}
   "search_on"->{
    val requested=i?.getStringExtra("target")?.trim().orEmpty()
    if(requested.isBlank()){status("目标名称为空");return START_NOT_STICKY}
    if(active)synchronized(gate){
     invalidateLocked()
     targetText=requested
     LiveLog.target=requested
     LiveLog.raw=""
     automatic=true;LiveLog.automatic=true
     lastSpoken=""
     missCount=0
     lastConsumed=0
     lastAutoAt=0
     status("正在寻找："+requested)
     log("SEARCH_ON target_chars="+requested.length+" interval_ms="+searchIntervalMs)
     gate.notifyAll()
    }
    return START_NOT_STICKY
   }
   "search_off"->{if(active)synchronized(gate){automatic=false;LiveLog.automatic=false;invalidateLocked();lastSpoken="";missCount=0;status("已停止寻找："+targetText);log("SEARCH_OFF");gate.notifyAll()};return START_NOT_STICKY}
   "start"->{if(active||closing)return START_NOT_STICKY}
   else->{stopSelf();return START_NOT_STICKY}
  }
  if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){status("缺少手机相机权限");stopSelf();return START_NOT_STICKY}
  try{
   if(Build.VERSION.SDK_INT>=29)startForeground(41,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA) else startForeground(41,notification())
   official=i!!.getBooleanExtra("official",true)
   active=true;LiveLog.running=true;LiveLog.raw="";LiveLog.automatic=false;LiveLog.hasFrame=false;launchedAt=clock()
   val pm=(getSystemService(POWER_SERVICE) as PowerManager)
   wake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,packageName+":live").apply{setReferenceCounted(false);acquire()}
   previousInteractive=pm.isInteractive
   targetText=LiveLog.target
   log("START mode="+(if(official)"official" else "focus")+" db=1280 cpu=6 gpu=MNN_OPENCL tuning=NONE_LOW coop=MIXED_EXACT source=PHONE_BACK_CAMERA yuv420_888_to_yuy2 no_network=1 keyword_search=1")
   status("初始化蓝星离线OCR与TTS，等待手机后置摄像头")
   initTts()
   ocrWorker.execute{ocrLoop()}
   main.postDelayed(tick,1000)
  }catch(e:Throwable){log("START_ERROR "+e);halt("START_ERROR")}
  return START_NOT_STICKY
 }
 private fun initTts(){
  tts=TextToSpeech(this){r->main.post{
   if(!active)return@post
   val e=tts?:return@post
   if(r!=TextToSpeech.SUCCESS){log("TTS_INIT_ERROR "+r);return@post}
   val local=e.voices.orEmpty().filter{!it.isNetworkConnectionRequired&&it.locale.language=="zh"&&!("notInstalled" in it.features.orEmpty())}
   val v=local.firstOrNull{it.locale.country=="CN"}?:local.firstOrNull()
   if(v==null||e.setVoice(v)!=TextToSpeech.SUCCESS){log("TTS_NO_LOCAL_ZH_VOICE");return@post}
   e.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
    override fun onStart(id:String){val p=id.split(':');if(p.size==5&&p[3]=="0")log("TTS_FIRST id="+p[0]+" frame_to_callback_ms="+(clock()-(p[1].toLongOrNull()?:clock()))+" enqueue_to_callback_ms="+(clock()-(p[2].toLongOrNull()?:clock()))+" trigger_to_callback_ms="+(clock()-(p[4].toLongOrNull()?:clock()))+" callback_only=1")}
    override fun onDone(id:String){}
    override fun onError(id:String){log("TTS_ERROR id="+id)}
   })
   voiceReady=true;log("TTS_READY local_voice="+v.name)
  }}
 }
 private fun cancelLocked(){
  val o=runningOptions
  if(o!=null){try{o.setTerminate(true)}catch(e:Exception){log("TERMINATE_ERROR "+e)}}
 }
 // Called under gate. Explicit requests, not pixel jitter, invalidate work.
 private fun invalidateLocked(){
  generation++
  if(processing!=0L&&invalidatedId!=processing){
   cancelled++;invalidatedId=processing;invalidatedAt=clock();cancelLocked()
  }
  if(pending!=null){pending=null;replaced++}
  tts?.stop()
 }
 private fun captureManual(tap:Long){
  val now=clock()
  if(latestSeq==0L||now-latestAt>500){log("MANUAL_NO_FRESH_FRAME age_ms="+(now-latestAt));status("暂无新鲜帧，请检查相机");return}
  automatic=false;LiveLog.automatic=false
  invalidateLocked();LiveLog.raw=""
  val id=++generation;accepted++
  pending=Frame(id,latestAt,latest.copyOf(),tap,true,latestSeq,frameRotation)
  log("MANUAL_CAPTURE id="+id+" seq="+latestSeq+" source=PHONE_BACK "+FrameSize.W+"x"+FrameSize.H+" rotation="+frameRotation+" bytes="+FrameSize.BYTES+" frame_age_ms="+(now-latestAt)+" tap_to_capture_ms="+(clock()-tap))
  status("手机画面单帧识别中")
  gate.notifyAll()
 }
 private fun receivePhoneFrame(bytes:ByteArray,w:Int,h:Int,rotation:Int){
  if(!active)return
  val now=clock()
  synchronized(gate){
   if(!active)return
   if(w<=0||h<=0||w%2!=0||h%2!=0||bytes.size!=w*h*2){badFrames++;return}
   if(FrameSize.W!=w||FrameSize.H!=h||latest.size!=bytes.size){
    FrameSize.configure(w,h);latest=ByteArray(bytes.size)
    log("PHONE_FRAME_SIZE "+w+"x"+h+" rotation="+rotation+" yuy2_bytes="+bytes.size)
   }
   bytes.copyInto(latest)
   frameRotation=rotation
   frameCount++;if(lastFrame>0)maxGap=max(maxGap,now-lastFrame);lastFrame=now
   latestAt=now;latestSeq++
   if(!LiveLog.hasFrame){LiveLog.hasFrame=true;status("手机后置摄像头已连接 · 实时画面就绪");log("FIRST_FRAME source=PHONE_BACK "+w+"x"+h+" rotation="+rotation)}
   if(automatic)gate.notifyAll()
  }
 }
 private fun autoReady()=automatic&&latestSeq>lastConsumed&&clock()-latestAt<=500&&(lastAutoAt==0L||clock()-lastAutoAt>=searchIntervalMs)
 private fun alive(id:Long):Boolean=synchronized(gate){active&&generation==id}
 private fun ensure(id:Long){if(!alive(id))throw InterruptedException("stale frame")}
 private fun ensureGpu(forceNew:Boolean=false){
  val old=gpu
  val unavailable=old?.unavailableReason(probe=true)
  val reason=when{
   forceNew->"confirmed_pre_dispatch_transport_loss"
   old==null->"no_client"
   unavailable!=null->unavailable
   gpuThreads!=recognizerThreads->"thread_configuration_changed"
   old.tuning!=gpuTuning->"tuning_configuration_changed"
   else->null
  }
  val existing=old!=null&&reason==null
  log("GPU_CONNECTION_CHECK generation=$gpuGeneration live=$existing reason="+(reason?:"alive")+" tuning=$gpuTuning")
  if(!existing){
   if(old!=null){
    log("GPU_SESSION_CLOSE generation=$gpuGeneration reason=$reason")
    gpu=null
    old.close()
   }
   val created=GpuClient(applicationContext,recognizerThreads,gpuTuning)
   gpu=created;gpuThreads=recognizerThreads;gpuGeneration++
   log("GPU_CONNECTION_READY generation=$gpuGeneration reason=$reason "+created.loadDetail)
  }else{
   log("GPU_SESSION_REUSED generation=$gpuGeneration "+old!!.loadDetail)
  }
 }
 private fun ocrLoop(){
  var detector:DbLocator?=null;var reader:Reader?=null
  try{
   val init=clock()
   val d=DbLocator(this,recognizerThreads);detector=d
   if(!active)return
   val r=Reader(this,"rep.onnx",recognizerThreads);reader=r
   ensureGpu()
   log("MODELS_READY init_ms="+(clock()-init)+" batch="+r.officialBatchSize+" cpu_threads="+recognizerThreads+" gpu_tuning="+gpuTuning+" gpu_generation="+gpuGeneration)
   while(active){
    val work=synchronized(gate){
     while(active&&pending==null&&!autoReady())gate.wait()
     if(!active)null else {
      val f=pending?:Frame(++generation,latestAt,latest.copyOf(),clock(),false,latestSeq,frameRotation).also{accepted++;lastConsumed=it.seq;lastAutoAt=clock();log("SEARCH_CAPTURE id="+it.id+" seq="+it.seq+" source=PHONE_BACK "+FrameSize.W+"x"+FrameSize.H+" rotation="+frameRotation+" bytes="+FrameSize.BYTES)};pending=null
      val o=OrtSession.RunOptions();runningOptions=o;processing=f.id
      f to o
     }
    }?:break
    val (frame,options)=work
    val begin=clock()
    try{recognize(d,r,frame,options)}catch(e:Throwable){
     if(!alive(frame.id))log("ABORT id="+frame.id+" work_ms="+(clock()-begin)+" frame_age_ms="+(clock()-frame.at))
     else {log("OCR_ERROR id="+frame.id+" "+e);status("识别失败，见日志")}
    }finally{
     synchronized(gate){if(invalidatedId==frame.id){log("CANCEL_DONE id="+frame.id+" cancel_to_release_ms="+(clock()-invalidatedAt));invalidatedId=0};runningOptions=null;processing=0;options.close()}
    }
   }
  }catch(e:Throwable){log("MODEL_ERROR "+e);main.post{halt("MODEL_ERROR")}}
  finally{runCatching{gpu?.close()};gpu=null;gpuThreads=0;runCatching{reader?.close()};runCatching{detector?.close()};log("OCR_RELEASED") }
 }
 private fun recognize(d:DbLocator,r:Reader,f:Frame,o:OrtSession.RunOptions){
  val start=clock();ensure(f.id)
  val rgba=Mat();val rawRgba=Mat();val yuyv=Mat(FrameSize.H,FrameSize.W,CvType.CV_8UC2)
  var bm:Bitmap?=null
  val bgr=Mat()
  try{
   yuyv.put(0,0,f.bytes);Imgproc.cvtColor(yuyv,rawRgba,Imgproc.COLOR_YUV2RGBA_YUY2)
   when(f.rotation){
    90->Core.rotate(rawRgba,rgba,Core.ROTATE_90_CLOCKWISE)
    180->Core.rotate(rawRgba,rgba,Core.ROTATE_180)
    270->Core.rotate(rawRgba,rgba,Core.ROTATE_90_COUNTERCLOCKWISE)
    else->rawRgba.copyTo(rgba)
   }
   val image=Bitmap.createBitmap(rgba.cols(),rgba.rows(),Bitmap.Config.ARGB_8888);bm=image
   Utils.matToBitmap(rgba,image)
   check(image.width>0&&image.height>0)
   if(f.manual)log("OCR_INPUT id="+f.id+" bitmap="+image.width+"x"+image.height+" rotation="+f.rotation+" pixels="+(image.width*image.height)+" source_bytes="+f.bytes.size+" trigger_ms="+(clock()-f.requested))
   ensure(f.id);val decoded=clock()
   d.clearProbability()
   val found=d.locate(image,1280,official,o);val detected=clock();ensure(f.id)
   val plan=if(official)null else FocusPlanner.plan(found.map{q->q.rect.let{FocusPlanner.R(it.left,it.top,it.right,it.bottom,q.score)}},image.width,image.height)
   val roi=plan?.roi
   val boxes=found.filter{b->roi==null||(b.rect.centerX()>=roi.l&&b.rect.centerX()<roi.r&&b.rect.centerY()>=roi.t&&b.rect.centerY()<roi.b)}
   val rows=if(official)OfficialGeometry.order(boxes).map{listOf(it)} else RowPlanner.plan(boxes,image.width,image.height,1.6f,true).rows
   if(official){Imgproc.cvtColor(rgba,bgr,Imgproc.COLOR_RGBA2BGR)}
   ensureGpu()
   val initialClient=gpu?:error("GPU client unavailable; CPU fallback is disabled")
   var earlyLogged=false
   var first=-1L
   val progress:(List<Reader.Answer?>)->Boolean={snapshot->
    ensure(f.id)
    val prefix=snapshot.takeWhile{it!=null}.filterNotNull()
    val prefixText=prefix.filter{!official||it.confidence>=.5f}.mapNotNull{it.text.takeIf{v->v.isNotBlank()}}.joinToString("\n")
    if(first<0&&prefixText.isNotBlank())first=clock()-start
    val hit=synchronized(gate){
     if(!active||generation!=f.id)throw InterruptedException("stale frame")
     LiveLog.raw=prefixText
     !f.manual&&automatic&&TargetSearchPolicy.matches(prefixText,targetText)
    }
    if(hit&&!earlyLogged){
     earlyLogged=true
     log("SEARCH_EARLY_MATCH id="+f.id+" cooperative_prefix_crops="+prefix.size+" total_boxes="+found.size+" frame_ms="+(clock()-f.at))
    }
    hit
   }
   fun cooperate(client:GpuClient)=r.cooperate(
    image,bgr,rows.flatten(),official,client,coopMode,::log,
    runOptions=o,ensure={ensure(f.id)},onProgress=progress
   )
   val before=initialClient.completedInferences
   val parallel=try{cooperate(initialClient)}catch(t:GpuTransportLost){
    if(!GpuRecoveryPolicy.allow(coopMode,t.beforeSend,before,initialClient.completedInferences))throw t
    log("GPU_PRE_DISPATCH_RECOVERY attempt=1 discarded_partial_results=1 reason="+t.message)
    initialClient.close();gpu=null
    ensureGpu(forceNew=true)
    cooperate(gpu?:error("GPU reinitialization failed; CPU fallback is disabled"))
   }
   val lines=mutableListOf<String>();var dropped=0;var count=0
   var answerIndex=0
   searchLoop@ for(row in rows){
    ensure(f.id)
    val raw=mutableListOf<String>()
    for(b in row){
     ensure(f.id)
     val answer=parallel.getOrNull(answerIndex++)
     if(answer==null)break@searchLoop
     count++
     val keep=!official||answer.confidence>=.5f
     if(!keep)dropped++
     if(keep&&answer.text.isNotBlank())raw.add(answer.text)
    }
    if(raw.isNotEmpty())lines.add(raw.joinToString(" "))
    val current=lines.joinToString("\n")
    synchronized(gate){
     if(!active||generation!=f.id)throw InterruptedException("stale frame")
     LiveLog.raw=current
    }
    if(first<0&&current.isNotBlank()){
     first=clock()-start
     log("FIRST_TEXT id="+f.id+" frame_ms="+(clock()-f.at)+" trigger_ms="+(clock()-f.requested)+" chars="+current.length)
    }
    if(!f.manual&&automatic&&TargetSearchPolicy.matches(current,targetText)){
     log("SEARCH_EARLY_MATCH id="+f.id+" processed_crops="+count+" total_boxes="+found.size+" frame_ms="+(clock()-f.at))
     break@searchLoop
    }
   }
   val original=lines.joinToString("\n")
   synchronized(gate){
    if(!active||generation!=f.id)throw InterruptedException("stale completion")
    completed++;LiveLog.raw=original
    if(f.manual&&voiceReady&&original.isNotBlank()){
     val queued=clock()
     val chunks=SpeechChunks.split(original,TextToSpeech.getMaxSpeechInputLength())
     for((idx,chunk) in chunks.withIndex()){
      val utterance=f.id.toString()+":"+f.at+":"+queued+":"+idx+":"+f.requested
      val rc=tts?.speak(chunk,if(idx==0)TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,null,utterance)
      if(rc!=TextToSpeech.SUCCESS)log("TTS_ENQUEUE_ERROR id="+f.id+" rc="+rc)
     }
     log("TTS_ENQUEUE id="+f.id+" chunks="+chunks.size+" frame_ms="+(queued-f.at)+" trigger_ms="+(queued-f.requested))
    }
    if(!f.manual&&voiceReady&&automatic){
     val current=LiveLog.raw
     val target=targetText
     val targetKey=TargetSearchPolicy.normalize(target)
     val hit=TargetSearchPolicy.matches(current,target)
     if(hit){
      missCount=0
      if(lastSpoken!=targetKey){
       val queued=clock()
       val utteranceId=f.id.toString()+":"+f.at+":"+queued+":0:"+f.requested
       val rc=tts?.speak("找到目标，"+target,TextToSpeech.QUEUE_FLUSH,null,utteranceId)
       if(rc==TextToSpeech.SUCCESS){lastSpoken=targetKey;log("TARGET_MATCH id="+f.id+" target_chars="+target.length+" trigger_ms="+(queued-f.requested))}
       else log("TARGET_TTS_ERROR id="+f.id+" rc="+rc)
      }else log("TARGET_STABLE id="+f.id)
     }else{
      missCount++
      if(missCount>=3)lastSpoken=""
      log("TARGET_MISS id="+f.id+" miss_count="+missCount+" recognized_chars="+current.length)
     }
    }
    val summary=if(!f.manual&&automatic){if(TargetSearchPolicy.matches(LiveLog.raw,targetText))"已找到："+targetText else "正在寻找："+targetText+"（当前画面未命中）"}else if(f.manual)"单帧OCR完成" else "搜索已停止"
    status(summary+" · "+(clock()-f.requested)+" ms · "+lines.size+" 行 · CPU6＋GPU协同")
    log("OCR_DONE id="+f.id+" source=PHONE_BACK "+FrameSize.W+"x"+FrameSize.H+" rotation="+f.rotation+" wait_ms="+(start-f.at)+" convert_ms="+(decoded-start)+" detect_ms="+(detected-decoded)+" total_ms="+(clock()-start)+" frame_ms="+(clock()-f.at)+" trigger_ms="+(clock()-f.requested)+" manual="+f.manual+" boxes="+found.size+" crops="+count+" dropped="+dropped+" lines="+lines.size+" first_text_ms="+first+" cpu_threads="+recognizerThreads+" gpu_tuning="+gpuTuning+" pss_kb="+Debug.getPss())
    log(d.lastDiagnostic)
   }
  }finally{bm?.recycle();yuyv.release();rawRgba.release();rgba.release();bgr.release();d.clearProbability()}
 }
 private val tick=object:Runnable{
  override fun run(){
   if(!active)return
   val now=clock();val interactive=(getSystemService(POWER_SERVICE) as PowerManager).isInteractive
   synchronized(gate){
    if(interactive!=previousInteractive){previousInteractive=interactive;log("SCREEN interactive="+interactive+" frames="+frameCount)}
    if(now-lastStats>=5000){lastStats=now;log("HEARTBEAT interactive="+interactive+" frames="+frameCount+" mismatch="+badFrames+" accepted="+accepted+" cancel_requested="+cancelled+" pending_replaced="+replaced+" completed="+completed+" last_frame_age_ms="+(if(lastFrame==0L)-1 else now-lastFrame)+" max_gap_ms="+maxGap)}
    if(now-launchedAt>15000&&(lastFrame==0L||now-lastFrame>10000)){status("超过10秒无视频帧，见日志");log("FRAME_STALL")}
   }
   main.postDelayed(this,1000)
  }
 }
 private fun halt(reason:String){
  if(closing)return
  closing=true;active=false
  synchronized(gate){automatic=false;LiveLog.automatic=false;LiveLog.hasFrame=false;invalidateLocked();gate.notifyAll()}
  main.removeCallbacks(tick)
  status("已停止："+reason);log("STOP "+reason)
  cameraWorker.execute{
   ocrWorker.shutdown()
   runCatching{ocrWorker.awaitTermination(30,java.util.concurrent.TimeUnit.SECONDS)}
   main.post{
    voiceReady=false;runCatching{tts?.shutdown()};tts=null
    wake?.let{if(it.isHeld)it.release()};wake=null
    LiveLog.running=false
    stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()
   }
  }
  cameraWorker.shutdown()
 }
 override fun onDestroy(){if(current===this)current=null;if(!closing)halt("SERVICE_DESTROY");super.onDestroy()}
}
