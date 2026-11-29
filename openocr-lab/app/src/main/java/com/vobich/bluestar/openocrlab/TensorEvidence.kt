package com.vobich.bluestar.openocrlab

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Opt-in evidence only. Read duplicates, never modify inference buffers.
 * No extra inference, no GPU calls, no change to published recognition.
 * Bounded synchronous pre-dispatch writes retain evidence if the GPU worker dies.
 */
internal object TensorEvidence {
 private const val MAX_TENSOR_BYTES = 256L*1024*1024
 private const val MIN_FREE = 256L*1024*1024
 private const val MAX_EVIDENCE_BYTES = 1024L*1024*1024
 private fun writeFloats(file:File,source:FloatBuffer){
  val src=source.duplicate().apply{rewind()}
  val tmp=File(file.parentFile,file.name+".tmp")
  try{
   val buffer=ByteBuffer.allocate(64*1024).order(ByteOrder.LITTLE_ENDIAN)
   tmp.outputStream().buffered().use{out->
    while(src.hasRemaining()){
     buffer.clear()
     while(src.hasRemaining()&&buffer.remaining()>=4)buffer.putFloat(src.get())
     out.write(buffer.array(),0,buffer.position())
    }
   }
   check(tmp.renameTo(file))
  }finally{if(tmp.exists())tmp.delete()}
 }
 private fun allowed(run:EvidenceRun,bytes:Long):Boolean{
  val root=run.dir.parentFile?:return false
  if(bytes<=0||bytes>MAX_TENSOR_BYTES||root.usableSpace<MIN_FREE+bytes)return false
  var total=0L;var tensors=0L
  for(f in root.walkTopDown().filter{it.isFile}){
   total+=f.length()
   if(f.name.endsWith(".f32"))tensors+=f.length()
   if(total+bytes>MAX_EVIDENCE_BYTES||tensors+bytes>MAX_TENSOR_BYTES)return false
  }
  return true
 }
 fun input(run:EvidenceRun?,ordinal:Int,ids:List<Int>,shape:LongArray,source:FloatBuffer):String?{
  if(run==null)return null
  val start=SystemClock.elapsedRealtime()
  val id="gpu_batch_"+ordinal+"_"+SystemClock.elapsedRealtimeNanos()
  return runCatching{
   val count=source.duplicate().apply{rewind()}.remaining()
   check(shape.fold(1L){a,b->a*b}==count.toLong())
   if(!allowed(run,count.toLong()*4)){
    run.event("TENSOR_EVIDENCE_SKIPPED id="+id+" reason=storage_limit")
    return null
   }
   val file=File(run.dir,id+"_input.f32")
   writeFloats(file,source)
   run.put(id+"_input.json",JSONObject().put("ordinal",ordinal).put("ids",JSONArray(ids))
    .put("shape",JSONArray(shape.toList())).put("dtype","float32_le").put("layout","NCHW")
    .put("bytes",file.length()).put("sha256",file.inputStream().use{ExperimentHistory.sampleHash(it)})
    .put("capture_ms",SystemClock.elapsedRealtime()-start).toString(2))
   run.event("TENSOR_INPUT_SAVED id="+id+" capture_ms="+(SystemClock.elapsedRealtime()-start))
   id
  }.onFailure{run.event("TENSOR_INPUT_FAILED id="+id+" reason="+it.javaClass.simpleName)}.getOrNull()
 }
 fun output(run:EvidenceRun?,id:String?,shape:IntArray,values:FloatArray){
  if(run==null||id==null)return
  runCatching{
   if(!allowed(run,values.size.toLong()*4)){run.event("TENSOR_OUTPUT_SKIPPED id="+id+" reason=storage_limit");return}
   val file=File(run.dir,id+"_output.f32")
   writeFloats(file,FloatBuffer.wrap(values))
   run.put(id+"_output.json",JSONObject().put("shape",JSONArray(shape.toList())).put("dtype","float32_le")
    .put("layout","N,T,2:index_score").put("bytes",file.length())
    .put("sha256",file.inputStream().use{ExperimentHistory.sampleHash(it)}).toString(2))
   run.event("TENSOR_OUTPUT_SAVED id="+id)
  }.onFailure{run.event("TENSOR_OUTPUT_FAILED id="+id+" reason="+it.javaClass.simpleName)}
 }
 fun failure(run:EvidenceRun?,id:String?,error:Throwable){
  if(run!=null&&id!=null)run.event("TENSOR_GPU_FAILED id="+id+" type="+error.javaClass.simpleName)
 }
}
