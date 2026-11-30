package com.vobich.bluestar.openocrlab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Original camera JPEG is untouched in original mode. Grayscale uses the
 * verified V0.3.0 RGBA2GRAY -> opaque ARGB8888 -> Android JPEG pipeline. */
internal object CloudPhotoCodec {
 const val ORIGINAL=100
 fun quality(value:Int)=if(value==50||value==70||value==ORIGINAL)value else 70
 fun encode(frame:PhoneCamera.Frame,quality:Int):ByteArray {
  require(frame.jpeg){"云端需要原生JPEG照片"}
  require(quality in listOf(50,70,ORIGINAL))
  if(quality==ORIGINAL)return frame.bytes
  check(OpenCVLoader.initLocal()){"OpenCV初始化失败"}
  val raw=BitmapFactory.decodeByteArray(frame.bytes,0,frame.bytes.size,BitmapFactory.Options().apply{
   inScaled=false;inPreferredConfig=Bitmap.Config.ARGB_8888;inPreferredColorSpace=android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
  })?:error("JPEG解码失败")
  var upright=raw
  try {
   val exif=ExifInterface(ByteArrayInputStream(frame.bytes))
   val orientation=exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_UNDEFINED)
   val angle=when(orientation){
    ExifInterface.ORIENTATION_ROTATE_90->90
    ExifInterface.ORIENTATION_ROTATE_180->180
    ExifInterface.ORIENTATION_ROTATE_270->270
    ExifInterface.ORIENTATION_NORMAL->0
    else->if(raw.width==frame.width&&raw.height==frame.height)frame.rotation else 0
   }
   if(angle!=0)upright=Bitmap.createBitmap(raw,0,0,raw.width,raw.height,Matrix().apply{postRotate(angle.toFloat())},false)
   val w=upright.width;val h=upright.height
   val rgba=Mat();val g=Mat()
   val gray=ByteArray(w*h)
   try{Utils.bitmapToMat(upright,rgba);Imgproc.cvtColor(rgba,g,Imgproc.COLOR_RGBA2GRAY);rgba.release();g.get(0,0,gray)}
   finally{rgba.release();g.release()}
   val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
   try{
    val row=IntArray(w)
    for(y in 0 until h){for(x in 0 until w){val v=gray[y*w+x].toInt() and 255;row[x]=0xff000000.toInt() or (v shl 16) or (v shl 8) or v};bitmap.setPixels(row,0,w,0,y,w,1)}
    val bytes=ByteArrayOutputStream()
    check(bitmap.compress(Bitmap.CompressFormat.JPEG,quality,bytes)){"JPEG编码失败"}
    return bytes.toByteArray()
   }finally{bitmap.recycle()}
  }finally{if(upright!==raw)upright.recycle();raw.recycle()}
 }
}
