package com.vobich.bluestar.openocrlab

import android.content.Context
import ai.onnxruntime.*
import org.opencv.core.*
import org.opencv.core.Point
import org.opencv.imgproc.Imgproc
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.io.File
import kotlin.math.*

/** Separate experimental FP32 CPU backend, using the official ScriptMoE ratio
 * shapes and greedy EOS decoding. Original DB quads and perspective crop retained. */
internal class ScriptMoEReader(context:Context, threads:Int):AutoCloseable {
 private val env=OrtEnvironment.getEnvironment()
 private val chars=listOf("")+context.assets.open("model-lab/script-chars.txt").bufferedReader(Charsets.UTF_8).use{it.readLines()}+listOf(" ")
 private val bos=chars.size
 private val enc:OrtSession
 private val dec:OrtSession
 init {
  val opt=OrtSession.SessionOptions()
  opt.setIntraOpNumThreads(threads)
  var first:OrtSession?=null
  fun open(name:String):OrtSession {
   val dir=File(context.filesDir,"scriptmoe-v010");check(dir.mkdirs()||dir.isDirectory)
   val f=File(dir,name)
   if(!f.isFile){
    val tmp=File(dir,name+".tmp")
    context.assets.open("model-lab/"+name).use{input->tmp.outputStream().use{input.copyTo(it)}}
    check(tmp.renameTo(f))
   }
   return env.createSession(f.absolutePath,opt)
  }
  try{val e=open("script-encoder.onnx");first=e;dec=open("script-step.onnx");enc=e}catch(t:Throwable){first?.close();throw t}finally{opt.close()}
 }
 private fun read(source:Mat,box:TextLocator.Box):Reader.Answer {
  val p=box.points;val cw=OfficialGeometry.cropWidth(p);val ch=OfficialGeometry.cropHeight(p)
  if(cw<1||ch<1)return Reader.Answer("",0f,0,0f)
  val src=MatOfPoint2f(*Array(4){i->Point(p[2*i].toDouble(),p[2*i+1].toDouble())})
  val dst=MatOfPoint2f(Point(0.0,0.0),Point(cw.toDouble(),0.0),Point(cw.toDouble(),ch.toDouble()),Point(0.0,ch.toDouble()))
  val crop=Mat();val rot=Mat();val rgb=Mat();val resized=Mat();val trans=Imgproc.getPerspectiveTransform(src,dst)
  try {
   Imgproc.warpPerspective(source,crop,trans,Size(cw.toDouble(),ch.toDouble()),Imgproc.INTER_CUBIC,Core.BORDER_REPLICATE)
   val view=if(ch.toDouble()/cw>=1.5){Core.rotate(crop,rot,Core.ROTATE_90_COUNTERCLOCKWISE);rot}else crop
   val r=Math.rint(view.cols().toDouble()/view.rows()).toInt().coerceIn(1,20)
   val (w,h)=when(r){1->64 to 64;2->96 to 48;3->112 to 40;4->128 to 32;else->32*r to 32}
   Imgproc.cvtColor(view,rgb,Imgproc.COLOR_BGR2RGB)
   Imgproc.resize(rgb,resized,Size(w.toDouble(),h.toDouble()),0.0,0.0,Imgproc.INTER_CUBIC)
   val bytes=ByteArray(w*h*3);resized.get(0,0,bytes)
   val f=FloatArray(3*w*h)
   for(c in 0..2)for(i in 0 until w*h)f[c*w*h+i]=(bytes[i*3+c].toInt() and 255)/127.5f-1f
   val out=StringBuilder();val tokens=LongArray(101);tokens[0]=bos.toLong()
   var sum=0f;var low=1f;var count=0
   OnnxTensor.createTensor(env,FloatBuffer.wrap(f),longArrayOf(1,3,h.toLong(),w.toLong())).use{img->
    enc.run(mapOf("image" to img)).use{e->
     val memory=e[0] as OnnxTensor
     for(step in 0 until 100){
      val prefix=tokens.copyOf(step+1)
      var best=0;var score=-Float.MAX_VALUE
      OnnxTensor.createTensor(env,LongBuffer.wrap(prefix),longArrayOf(1,prefix.size.toLong())).use{t->
       dec.run(mapOf("memory" to memory,"tokens" to t)).use{result->
        val y=result[0] as OnnxTensor
        check(y.info.shape.contentEquals(longArrayOf(1,chars.size.toLong()))){"ScriptMoE vocabulary mismatch"}
        val values=y.floatBuffer.apply{rewind()}
        for(i in chars.indices){val v=values.get();if(v>score){score=v;best=i}}
       }
      }
      if(best==0)break
      out.append(chars[best]);tokens[step+1]=best.toLong();count++;sum+=score;low=min(low,score)
     }
    }
   }
   return Reader.Answer(out.toString(),if(count>0)sum/count else 0f,w,if(count>0)low else 0f)
  }finally{src.release();dst.release();crop.release();rot.release();rgb.release();resized.release();trans.release()}
 }
 fun readOfficial(source:Mat,boxes:List<TextLocator.Box>)=boxes.map{read(source,it)}
 override fun close(){try{dec.close()}finally{enc.close()}}
}
