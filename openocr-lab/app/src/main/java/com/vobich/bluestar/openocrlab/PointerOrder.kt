package com.vobich.bluestar.openocrlab

import android.content.Context
import android.net.Uri
import android.graphics.RectF
import ai.onnxruntime.*
import java.io.File
import java.nio.LongBuffer
import java.security.MessageDigest
import kotlin.math.*

/** Worker-owned independent FP32 pointer. No OCR state or model weights modified. */
internal class PointerOrder(private val context:Context):AutoCloseable{
 private val env=OrtEnvironment.getEnvironment()
 private var session:OrtSession?=null
 val isReady get()=session!=null
 data class Sorted(val indices:List<Int>,val inferMs:Double,val postMs:Double,val totalMs:Double)
 fun load(uri:Uri):String{
  val tmp=File.createTempFile("pointer-import-", ".onnx", context.cacheDir)
  val dst=File(context.filesDir,"pointer-manual.onnx")
  try{
   val md=MessageDigest.getInstance("SHA-256");var count=0L
   val start=System.nanoTime()
   context.contentResolver.openInputStream(uri)?.use{input->tmp.outputStream().use{out->
    val buffer=ByteArray(262144)
    while(true){val n=input.read(buffer);if(n<0)break;count+=n;require(count<=83081220L){"模型过大，请选择原 ONNX"};md.update(buffer,0,n);out.write(buffer,0,n)}
   }}?:error("无法打开模型")
   val hash=md.digest().joinToString(""){ "%02x".format(it.toInt() and 255) }
   require(count==83081220L&&hash=="b3e31bd605227d7f46f6bca5d990a5c408cc6e390de25da952547cf4aa2c1ebe"){"模型大小或 SHA256 不一致"}
   val candidate=OrtSession.SessionOptions().use{o->o.setIntraOpNumThreads(4);o.setInterOpNumThreads(1);o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);env.createSession(tmp.absolutePath,o)}
   try{
    require(candidate.inputNames==setOf("boxes","labels")&&candidate.outputNames.contains("logits"))
    infer(candidate,longArrayOf(20,20,200,40))
    java.nio.file.Files.move(tmp.toPath(),dst.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING)
   }catch(t:Throwable){candidate.close();throw t}
   session?.close();session=candidate
   return "指针模型已手动导入（校验通过） "+((System.nanoTime()-start)/1e6).toInt()+" ms"
  }finally{tmp.delete()}
 }
 private fun infer(s:OrtSession,flat:LongArray):Array<FloatArray>{
  val n=flat.size/4
  OnnxTensor.createTensor(env,LongBuffer.wrap(flat),longArrayOf(1,n.toLong(),4)).use{b->
   OnnxTensor.createTensor(env,LongBuffer.wrap(LongArray(n){2L}),longArrayOf(1,n.toLong())).use{l->
    s.run(mapOf("boxes" to b,"labels" to l)).use{r->
     @Suppress("UNCHECKED_CAST")
     val z=r[0].value as Array<Array<FloatArray>>
     require(z.size==1&&z[0].size==n&&z[0].all{it.size==n&&it.all{v->v.isFinite()}}){"指针输出异常"}
     return z[0]
    }
   }
  }
 }
 fun sort(boxes:List<RectF>,width:Int,height:Int):Sorted{
  val start=System.nanoTime();val n=boxes.size
  if(n==0)return Sorted(emptyList(),0.0,0.0,0.0)
  require(n<=300){"指针实验最多支持300框，实际："+n}
  val s=session?:error("请手动导入指针模型")
  val flat=LongArray(n*4)
  fun norm(v:Float,scale:Int)=((v.toDouble()*1000/scale).roundToLong()).coerceIn(0,1000)
  boxes.forEachIndexed{i,r->
   val x=norm(r.left,width);val y=norm(r.top,height)
   flat[i*4]=x;flat[i*4+1]=y;flat[i*4+2]=norm(r.right,width);flat[i*4+3]=norm(r.bottom,height)
   require(flat[i*4+2]>=x&&flat[i*4+3]>=y){"无效文字框"}
  }
  val a=System.nanoTime();val z=infer(s,flat);val b=System.nanoTime()
  val votes=DoubleArray(n)
  for(i in 0 until n)for(j in i+1 until n){val q=1.0/(1.0+exp(-z[i][j].toDouble()));votes[j]+=q;votes[i]+=1-q}
  val ids=(0 until n).sortedWith(compareBy<Int>{votes[it]}.thenBy{it})
  val end=System.nanoTime()
  return Sorted(ids,(b-a)/1e6,(end-b)/1e6,(end-start)/1e6)
 }
 override fun close(){session?.close();session=null}
}
