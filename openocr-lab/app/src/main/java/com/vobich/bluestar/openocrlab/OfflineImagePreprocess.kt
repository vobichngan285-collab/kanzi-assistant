package com.vobich.bluestar.openocrlab

import android.graphics.Bitmap
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** Independent input-only experiment. The original decoded album bitmap is
 * never changed; every variant starts from it. No scaling or OCR modifications.
 * No JPEG recompression. All gray unsharp modes use sigma=1.0;
 * the 0.5 strength is numerically identical to v0.1.1 gray_unsharp. */
internal object OfflineImagePreprocess {
 val ids=listOf("original","gray_lossless","gray_unsharp_025","gray_unsharp","gray_unsharp_075","gray_unsharp_100")
 val labels=listOf("A 原始彩色（对照）","B 单纯灰度（对照）","C 灰度＋微弱锐化 0.25","D 灰度＋轻度锐化 0.50（原方案）","E 灰度＋中度锐化 0.75","F 灰度＋较强锐化 1.00")
 private val amounts=listOf(0.0,0.0,0.25,0.5,0.75,1.0)
 fun params(mode:Int)=if(mode>=2)"sigma=1.0 amount=${amounts[mode]}" else "none"
 data class Result(val bitmap:Bitmap,val jpegBytes:Int)
 fun apply(input:Bitmap,mode:Int):Result {
  require(mode in ids.indices)
  if(mode==0)return Result(input,0)
  check(OpenCVLoader.initLocal()){"OpenCV初始化失败"}
  val w=input.width;val h=input.height
  val rgba=Mat();val gray=Mat();val filtered=Mat();val blur=Mat()
  var candidate:Bitmap?=null
  try {
   Utils.bitmapToMat(input,rgba)
   Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY)
   rgba.release()
   val pixels=if(mode>=2){
    val amount=amounts[mode]
    Imgproc.GaussianBlur(gray,blur,Size(0.0,0.0),1.0)
    Core.addWeighted(gray,1.0+amount,blur,-amount,0.0,filtered)
    filtered
   }else gray
   val bytes=ByteArray(w*h);pixels.get(0,0,bytes)
   gray.release();filtered.release();blur.release()
   val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
   candidate=bitmap
   val row=IntArray(w)
   for(y in 0 until h){
    for(x in 0 until w){val v=bytes[y*w+x].toInt() and 255;row[x]=0xff000000.toInt() or (v shl 16) or (v shl 8) or v}
    bitmap.setPixels(row,0,w,0,y,w,1)
   }
   candidate=null;return Result(bitmap,0)
  } finally {
   candidate?.recycle();rgba.release();gray.release();filtered.release();blur.release()
  }
 }
}
