package com.vobich.bluestar.openocrlab

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.*
import android.hardware.camera2.*
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import android.view.TextureView
import com.vobich.bluestar.cloudprobe.PhonePreviewGeometry
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/** Camera controller on the UI looper. At most one capture and one latest request.
 * No preview readback, JPEG recompression, or OCR frame conversion during idle/speech. */
class PhoneCamera(
 private val activity:Activity,
 private val texture:TextureView,
 private val deliver:(Long,Frame)->Unit,
 private val failed:(Long?,String)->Unit,
 private val log:(String)->Unit,
 private val fastFrame:(Image)->Long?={null},
 private val cloudJpegOrientation:Boolean=false
):TextureView.SurfaceTextureListener {
 data class Frame(val width:Int,val height:Int,val rotation:Int,val jpeg:Boolean,val bytes:ByteArray,val acquiredAt:Long){
  fun bitmap():Bitmap{
   val raw=if(jpeg){
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inScaled=false;inPreferredConfig=Bitmap.Config.ARGB_8888})
      ?:error("JPEG解码失败")
   }else{
    check(OpenCVLoader.initLocal()){"OpenCV初始化失败"}
    val bm=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
    try{
     val nv=Mat(height+height/2,width,CvType.CV_8UC1)
     try{
      val rgba=Mat()
      try{nv.put(0,0,bytes);Imgproc.cvtColor(nv,rgba,Imgproc.COLOR_YUV2RGBA_NV21);Utils.matToBitmap(rgba,bm)}
      finally{rgba.release()}
     }finally{nv.release()}
     bm
    }catch(t:Throwable){bm.recycle();throw t}
   }
   try{
    check(raw.width==width&&raw.height==height){"原生图像尺寸异常：$width×$height"}
    if(rotation==0)return raw
    val upright=Bitmap.createBitmap(raw,0,0,raw.width,raw.height,Matrix().apply{postRotate(rotation.toFloat())},false)
    if(upright!==raw)raw.recycle()
    return upright
   }catch(t:Throwable){raw.recycle();throw t}
  }
 }
 private val ui=Handler(Looper.getMainLooper())
 private var device:CameraDevice?=null
 private var session:CameraCaptureSession?=null
 private var reader:ImageReader?=null
 private var surface:Surface?=null
 private var info:CameraCharacteristics?=null
 private var epoch=0
 private var sessionEpoch=0
 private var resumed=false
 private var opening=false
 private var automatic=false
 private var fast=false
 private var previewEnabled=true
 private var rotation=0
 private var pending:Long?=null
 private var inFlight:Long?=null
 private var selected:Size?=null
 private var previewSize:Size?=null
 init{texture.surfaceTextureListener=this}
 fun start(auto:Boolean){
  resumed=true;automatic=auto;open()
 }
 fun mode(auto:Boolean,quick:Boolean=false){
  val nextFast=auto&&quick
  if(automatic==auto&&fast==nextFast)return
  automatic=auto;fast=nextFast;pending=null
  if(device!=null)configure()
 }
 fun setPreview(value:Boolean){
  previewEnabled=value
  // The preview target is removed from repeating requests; the ImageReader
  // remains configured for real still/one-shot native video capture.
  if(session!=null)try{repeatPreview()}catch(t:Throwable){failed(null,"预览切换失败："+t.message)}
 }
 fun cancelPending(){pending=null}
 fun request(id:Long){
  pending=id;dispatch()
 }
 fun close(){
  resumed=false;epoch++;opening=false;pending=null;closeSession()
  device?.close();device=null;info=null
 }
 private fun closeSession(){
  sessionEpoch++;inFlight=null
  runCatching{session?.stopRepeating()};session?.close();session=null
  reader?.close();reader=null;surface?.release();surface=null
 }
 @SuppressLint("MissingPermission")
 private fun open(){
  if(!resumed||opening||device!=null||!texture.isAvailable)return
  val token=++epoch;opening=true
  try{
   val mgr=activity.getSystemService(Activity.CAMERA_SERVICE) as CameraManager
   val id=mgr.cameraIdList.first{mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_BACK}
   val characteristics=mgr.getCameraCharacteristics(id);info=characteristics
   val display=when(activity.windowManager.defaultDisplay.rotation){Surface.ROTATION_90->90;Surface.ROTATION_180->180;Surface.ROTATION_270->270;else->0}
   rotation=((characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION)?:90)-display+360)%360
   mgr.openCamera(id,object:CameraDevice.StateCallback(){
    override fun onOpened(c:CameraDevice){
     if(token!=epoch||!resumed){c.close();return}
     device=c;opening=false;configure()
    }
    override fun onDisconnected(c:CameraDevice){c.close();if(token==epoch)failCamera("摄像头断开")}
    override fun onError(c:CameraDevice,e:Int){c.close();if(token==epoch)failCamera("摄像头错误 $e")}
   },ui)
  }catch(t:Throwable){failCamera("摄像头打开失败："+t.message)}
 }
 private fun failCamera(message:String){
  val id=pending?:inFlight
  close();failed(id,message)
 }
 private fun area(s:Size)=s.width.toLong()*s.height
 private fun configure(){
  val c=device?:return
  val ch=info?:return
  val st=texture.surfaceTexture?:return
  closeSession()
  val token=sessionEpoch
  try{
   val map=ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?:error("摄像头没有原生规格")
   val format=if(automatic)ImageFormat.YUV_420_888 else ImageFormat.JPEG
   val standard=map.getOutputSizes(format)?.toList().orEmpty()
   val high=if(automatic)emptyList() else map.getHighResolutionOutputSizes(format)?.toList().orEmpty()
   val choices=(standard+high).distinct()
   val size=if(automatic)choices.firstOrNull{it.width==4096&&it.height==3072}
    ?:choices.filter{it.width%2==0&&it.height%2==0}.maxByOrNull(::area)
    ?:error("无原生YUV视频规格")
   else choices.maxByOrNull(::area)?:error("无原生JPEG静态拍照规格")
   selected=size
   val previewChoices=map.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
   val displaySize=previewChoices.firstOrNull{it.width==1920&&it.height==1080}
    ?:previewChoices.filter{it.width<=1920&&it.height<=1920}.maxByOrNull(::area)
    ?:previewChoices.minByOrNull(::area)?:error("无预览规格")
   previewSize=displaySize;st.setDefaultBufferSize(displaySize.width,displaySize.height)
   transform()
   val displaySurface=Surface(st);surface=displaySurface
   val ir=ImageReader.newInstance(size.width,size.height,format,2);reader=ir
   ir.setOnImageAvailableListener({src->onImage(src,token)},ui)
   log("CAMERA_CONFIG mode="+(if(automatic)"auto" else "manual")+" native=$size rotation=$rotation preview=$displaySize")
   c.createCaptureSession(listOf(displaySurface,ir.surface),object:CameraCaptureSession.StateCallback(){
    override fun onConfigured(s:CameraCaptureSession){
     if(token!=sessionEpoch||!resumed){s.close();return}
     session=s
     try{repeatPreview();dispatch()}catch(t:Throwable){failCamera("摄像头启动失败："+t.message)}
    }
    override fun onConfigureFailed(s:CameraCaptureSession){s.close();if(token==sessionEpoch)failCamera("原生规格 $size 与预览组合配置失败，未降低像素")}
   },ui)
  }catch(t:Throwable){failCamera("摄像头配置失败："+t.message)}
 }
 private fun focus(req:CaptureRequest.Builder){
  if(info?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)==true)
   req.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
 }
 private fun repeatPreview(){
  val s=session?:return
  val c=device?:return
  if(!previewEnabled&&!fast){s.stopRepeating();return}
  val target=surface?:return
  val req=c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply{
   if(previewEnabled)addTarget(target)
   if(fast)addTarget(reader?.surface?:return)
   focus(this)
  }
  s.setRepeatingRequest(req.build(),null,ui)
 }
 private fun dispatch(){
  val id=pending?:return
  val c=device?:return;val s=session?:return;val ir=reader?:return
  if(inFlight!=null)return
  val token=sessionEpoch
  pending=null;inFlight=id
  try{
   val req=c.createCaptureRequest(if(automatic)CameraDevice.TEMPLATE_PREVIEW else CameraDevice.TEMPLATE_STILL_CAPTURE).apply{
    addTarget(ir.surface);focus(this)
    if(!automatic)set(CaptureRequest.JPEG_ORIENTATION,if(cloudJpegOrientation)rotation else 0)
   }
   s.capture(req.build(),object:CameraCaptureSession.CaptureCallback(){
    override fun onCaptureFailed(session:CameraCaptureSession,request:CaptureRequest,failure:CaptureFailure){
     if(token==sessionEpoch&&inFlight==id){val latest=pending;inFlight=null;configure();if(latest==null)failed(id,"原生采集失败："+failure.reason)}
    }
   },ui)
   log("CAPTURE_REQUEST task=$id native=$selected rotation=$rotation")
   ui.postDelayed({
    if(token==sessionEpoch&&inFlight==id){val newer=pending;configure();if(newer==null)failed(id,"原生采集超时")}
   },8000)
  }catch(t:Throwable){inFlight=null;failed(id,"原生采集失败："+t.message);dispatch()}
 }
 private fun onImage(src:ImageReader,token:Int){
  val image=try{if(fast)src.acquireLatestImage() else src.acquireNextImage()}catch(_:Exception){null}?:return
  if(token!=sessionEpoch||!resumed){image.close();return}
  if(fast){onFastImage(image);return}
  val id=inFlight
  if(id==null){image.close();return}
  inFlight=null
  try{
   if(pending!=null){log("CAPTURE_DISCARD task=$id newer=$pending");return}
   val at=SystemClock.elapsedRealtime()
   val w=image.width;val h=image.height
   check(image.cropRect==Rect(0,0,w,h)){"相机返回非完整画幅"}
   val jpeg=image.format==ImageFormat.JPEG
   val bytes=if(jpeg){val b=image.planes[0].buffer;ByteArray(b.remaining()).also{b.get(it)}}else pack(image)
   log("CAPTURE_FRAME task=$id native=${w}x$h rotation=$rotation copy_ms="+(SystemClock.elapsedRealtime()-at))
   deliver(id,Frame(w,h,rotation,jpeg,bytes,at))
  }catch(t:Throwable){failed(id,"图像读取失败："+t.message)}
  finally{image.close();dispatch()}
 }
 private fun onFastImage(image:Image){
  var id:Long?=null
  try{
   check(image.format==ImageFormat.YUV_420_888)
   if(image.cropRect!=Rect(0,0,image.width,image.height))return
   val taskId=fastFrame(image)?:return
   id=taskId
   val at=SystemClock.elapsedRealtime()
   val bytes=pack(image)
   log("FAST_CAPTURE task=$taskId native=${image.width}x${image.height} copy_ms="+(SystemClock.elapsedRealtime()-at))
   deliver(taskId,Frame(image.width,image.height,rotation,false,bytes,at))
  }catch(t:Throwable){if(id!=null)failed(id,"快速采集失败："+t.message) else log("FAST_FRAME_ERROR "+t.message)}
  finally{image.close()}
 }
 private fun pack(image:Image):ByteArray{
  val w=image.width;val h=image.height
  require(w%2==0&&h%2==0)
  val nv=ByteArray(w*h*3/2)
  val y=image.planes[0];val u=image.planes[1];val v=image.planes[2]
  val yb=y.buffer;val ub=u.buffer;val vb=v.buffer
  val yp=yb.position();val up=ub.position();val vp=vb.position()
  for(r in 0 until h){
   if(y.pixelStride==1){yb.position(yp+r*y.rowStride);yb.get(nv,r*w,w)}
   else for(c in 0 until w)nv[r*w+c]=yb.get(yp+r*y.rowStride+c*y.pixelStride)
  }
  for(r in 0 until h/2)for(c in 0 until w/2){
   val p=w*h+r*w+c*2
   nv[p]=vb.get(vp+r*v.rowStride+c*v.pixelStride)
   nv[p+1]=ub.get(up+r*u.rowStride+c*u.pixelStride)
  }
  return nv
 }
 private fun transform(){
  val s=previewSize?:return
  val w=texture.width;val h=texture.height
  if(w<=0||h<=0)return
  val sensor=info?.get(CameraCharacteristics.SENSOR_ORIENTATION)?:90
  val display=activity.windowManager.defaultDisplay.rotation*90
  // Same geometry as the verified production phone preview. Camera2's
  // TextureView already applies sensor orientation, so do NOT rotate twice.
  val fit=PhonePreviewGeometry.camera2Preview(w,h,s.width,s.height,sensor,
    PhonePreviewGeometry.rotation(0,-display),false,false)
  texture.setTransform(Matrix().apply{setValues(fit.textureMatrix)})
  log("PREVIEW_GEOMETRY raw="+s+" sensor="+sensor+" display="+display+" view="+w+"x"+h+" fit="+fit.fittedWidth+"x"+fit.fittedHeight)
 }
 override fun onSurfaceTextureAvailable(s:SurfaceTexture,w:Int,h:Int){open()}
 override fun onSurfaceTextureSizeChanged(s:SurfaceTexture,w:Int,h:Int){transform()}
 override fun onSurfaceTextureDestroyed(s:SurfaceTexture):Boolean{
  val was=resumed;close();resumed=was;return true
 }
 override fun onSurfaceTextureUpdated(s:SurfaceTexture){}
}
