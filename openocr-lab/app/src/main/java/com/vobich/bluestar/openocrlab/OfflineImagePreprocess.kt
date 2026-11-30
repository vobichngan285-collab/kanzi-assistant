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
 * No JPEG recompression. Gray modes use the same parameters as v0.1.0;
 * RGB unsharp uses the same sigma and amount as gray unsharp. */
internal object OfflineImagePreprocess {
 val ids=listOf("original","gray_lossless","gray_clahe","gray_unsharp","rgb_unsharp")
 val labels=listOf("A 原始彩色（对照）","B 灰度 · 不压缩","C 灰度＋CLAHE","D 灰度＋轻度锐化","E 彩色＋轻度锐化（新增）")
 fun params(mode:Int)=when(mode){2->"clip_limit=2.0 tiles=8x8";3,4->"sigma=1.0 amount=0.5";else->"none"}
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
   if(mode==4){
    // Sharpen RGB channels, keeping the color image rather than converting it to gray.
    // Album photographs are opaque; OCR receives opaque ARGB8888 as before.
    Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2RGB)
    rgba.release()
    Imgproc.GaussianBlur(gray,blur,Size(0.0,0.0),1.0)
    Core.addWeighted(gray,1.5,blur,-0.5,0.0,filtered)
    gray.release();blur.release()
    Imgproc.cvtColor(filtered,rgba,Imgproc.COLOR_RGB2RGBA)
    filtered.release()
    val rgb=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    candidate=rgb
    Utils.matToBitmap(rgba,rgb)
    check(rgb.width==w&&rgb.height==h)
    candidate=null;return Result(rgb,0)
   }
   Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY)
   rgba.release()
   val pixels=when(mode){
    2->{val clahe=Imgproc.createCLAHE(2.0,Size(8.0,8.0));try{clahe.apply(gray,filtered)}finally{clahe.collectGarbage();clahe.clear()};filtered}
    3->{Imgproc.GaussianBlur(gray,blur,Size(0.0,0.0),1.0);Core.addWeighted(gray,1.5,blur,-0.5,0.0,filtered);filtered}
    else->gray
   }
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
