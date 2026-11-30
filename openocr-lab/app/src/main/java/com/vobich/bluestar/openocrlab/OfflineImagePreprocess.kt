package com.vobich.bluestar.openocrlab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.ByteArrayOutputStream

/** Independent input-only experiment. The original decoded album bitmap is
 * never changed; every variant starts from it. No scaling or OCR modifications.
 * Modes 2/3 reproduce the deployed cloud grayscale JPEG encoder and decode the
 * actual compressed JPEG back into the same RGB bitmap format for local OCR. */
internal object OfflineImagePreprocess {
 val ids=listOf("original","gray_lossless","gray_jpeg70","gray_jpeg50","gray_clahe","gray_unsharp")
 val labels=listOf("A 原始彩色（对照）","B 灰度 · 不压缩","C 灰度 JPEG 70%","D 灰度 JPEG 50%","E 灰度＋CLAHE","F 灰度＋轻度锐化")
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
   val pixels=when(mode){
    4->{val clahe=Imgproc.createCLAHE(2.0,Size(8.0,8.0));try{clahe.apply(gray,filtered)}finally{clahe.collectGarbage();clahe.clear()};filtered}
    5->{Imgproc.GaussianBlur(gray,blur,Size(0.0,0.0),1.0);Core.addWeighted(gray,1.5,blur,-0.5,0.0,filtered);filtered}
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
   if(mode!=2&&mode!=3){candidate=null;return Result(bitmap,0)}
   val jpeg=ByteArrayOutputStream()
   check(bitmap.compress(Bitmap.CompressFormat.JPEG,if(mode==2)70 else 50,jpeg)){"JPEG编码失败"}
   val encoded=jpeg.toByteArray()
   bitmap.recycle();candidate=null
   val decoded=BitmapFactory.decodeByteArray(encoded,0,encoded.size,BitmapFactory.Options().apply{
    inScaled=false;inPreferredConfig=Bitmap.Config.ARGB_8888
    inPreferredColorSpace=android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
   })?:error("JPEG解码失败")
   candidate=decoded
   check(decoded.width==w&&decoded.height==h){"实验处理改变图片尺寸"}
   candidate=null;return Result(decoded,encoded.size)
  } finally {
   candidate?.recycle();rgba.release();gray.release();filtered.release();blur.release()
  }
 }
}
