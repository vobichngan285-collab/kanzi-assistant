package com.vobich.bluestar.openocrlab

import android.app.Service
import android.content.*
import android.os.*
import android.system.OsConstants
import java.io.File
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// Native GPU lives in a separate process: previous RepSVTR OpenCL crashed.
// Every handle stays on the same service HandlerThread.
internal class NativeMnn(path:String,backend:Int,threads:Int,cachePath:String,tuning:GpuTuning):AutoCloseable{
 companion object { init{System.loadLibrary("ocr_mnn_jni")} }
 private external fun open(path:String,backend:Int,threads:Int,cachePath:String,tuning:Int):Long
 private external fun run(handle:Long,input:FloatBuffer,shape:LongArray):FloatArray
 private external fun inspectNative(handle:Long,input:FloatBuffer,shape:LongArray):String
 private external fun compareNative(old:Long,fresh:Long,input:FloatBuffer,shape:LongArray):String
 private external fun info(handle:Long):String
 private external fun outputShape(handle:Long):IntArray
 private external fun close(handle:Long)
 private val handle=open(path,backend,threads,cachePath,tuning.wire).also{check(it!=0L)}
 fun infer(input:FloatBuffer,shape:LongArray)=run(handle,input,shape)
 fun inspect(input:FloatBuffer,shape:LongArray)=inspectNative(handle,input,shape)
 fun compare(fresh:NativeMnn,input:FloatBuffer,shape:LongArray)=compareNative(handle,fresh.handle,input,shape)
 fun details()=info(handle)
 fun shape()=outputShape(handle)
 override fun close(){close(handle)}
}
class GpuWorker:Service(){
 private lateinit var thread:HandlerThread
 private lateinit var handler:Handler
 private var engine:NativeMnn?=null
 private var file:File?=null
 private var tuning=GpuTuning.FAST
 private var threadCount=6
 private var diagnosed=false
 private var verifiedTarget=false
 private var sessionTargetChecked=false
 private data class Captured(val shape:LongArray,val data:ByteArray,val hash:String)
 private val recent=java.util.ArrayDeque<Captured>()
 private var recentBytes=0
 private fun remember(bytes:java.nio.ByteBuffer,shape:LongArray):Captured {
  val source=bytes.duplicate().apply{rewind()}
  val data=ByteArray(source.remaining());source.get(data)
  return Captured(shape.copyOf(),data,inputDigest(bytes))
 }
 private fun push(c:Captured){
  recent.addLast(c);recentBytes+=c.data.size
  while(recent.size>8||recentBytes>24*1024*1024){recentBytes-=recent.removeFirst().data.size}
 }
 private fun clearRecent(){recent.clear();recentBytes=0;sessionTargetChecked=false}
 private fun direct(c:Captured):FloatBuffer=java.nio.ByteBuffer.allocateDirect(c.data.size).order(ByteOrder.nativeOrder()).apply{put(c.data);rewind()}.asFloatBuffer()
 private fun countNonzero(v:FloatArray)= (v.indices step 2).count{v[it]!=0f}
 private fun sameIds(a:FloatArray,b:FloatArray)=a.size==b.size&&(a.indices step 2).all{a[it]==b[it]}
 override fun onCreate(){
  super.onCreate()
  thread=HandlerThread("OpenOCR-OpenCL").apply{start()}
  handler=Handler(thread.looper){m->
   val reply=Message.obtain(null,m.what)
   val b=Bundle()
   try{
    when(m.what){
     1->{
      // A replacement client may bind before Android destroys the prior service.
      // All native handles remain serialized on this HandlerThread.
      val old=engine;engine=null;old?.close();file?.delete();file=null
      tuning=GpuTuning.fromWire(m.arg2)
      threadCount=m.arg1;diagnosed=false;verifiedTarget=false;clearRecent()
      val stage=SystemClock.elapsedRealtime()
      val f=File.createTempFile("rep-compact-", ".mnn",cacheDir);file=f
      assets.open("rep-compact.mnn").use{src->f.outputStream().use{src.copyTo(it)}}
      val loaded=SystemClock.elapsedRealtime()
      val cache=File(cacheDir,tuning.cacheName)
      val before=cache.length()
      engine=NativeMnn(f.absolutePath,3,m.arg1,cache.absolutePath,tuning)
      b.putString("detail","worker_pid="+android.os.Process.myPid()+" stage_ms="+(loaded-stage)+" load_ms="+(SystemClock.elapsedRealtime()-loaded)+" cache_before_bytes="+before+" "+engine!!.details())
     }
     2->{
      val e=engine?:error("GPU not initialized")
      @Suppress("DEPRECATION") val mem=m.data.getParcelable<SharedMemory>("tensor")?:error("missing shared tensor")
      try{
       val shape=m.data.getLongArray("shape")?:error("missing input shape")
       require(shape.size==4&&shape.all{it in 1..4096}&&shape[1]==3L&&shape[2]==48L)
       val count=shape.fold(1L){a,v->a*v}
       require(count*4==mem.size.toLong()&&count<=32L*1024*1024)
       val bytes=mem.mapReadOnly()
       try{
        val input=bytes.order(ByteOrder.nativeOrder()).asFloatBuffer()
        val captured=remember(bytes,shape)
        val history=recent.toList()
        var diagnostic=""
        val out=try{e.infer(input,shape)}catch(t:Exception){
         if(!diagnosed){diagnosed=true;diagnostic=diagnoseSession(e,captured,history,t.toString(),null)}
         throw IllegalStateException(t.toString()+"\n"+diagnostic,t)
        }
        val dims=e.shape()
        val originalDetail=e.details()
        val invalid=out.size%2!=0||(out.indices step 2).any{i->
         val id=out[i];val score=out[i+1]
         !id.isFinite()||id<0f||id>=6625f||id!=id.toInt().toFloat()||!score.isFinite()
        }
        val allBlank=shape[0]>1&&out.isNotEmpty()&&out.size%2==0&&(out.indices step 2).all{out[it]==0f}
        val ioError=Regex("cl_io_errors=([0-9]+)").find(originalDetail)?.groupValues?.get(1)?.toIntOrNull()?.let{it>0}?:false
        if((invalid||allBlank||ioError)&&!diagnosed){
         diagnosed=true
         val firstBad=(0 until out.size/2).firstOrNull{i->val x=out[2*i];val y=out[2*i+1];!x.isFinite()||x<0f||x>=6625f||x!=x.toInt().toFloat()||!y.isFinite()}
         val reason=if(invalid)"invalid_compact first_bad_step=$firstBad pair="+(firstBad?.let{listOf(out[it*2],out[it*2+1])}) else if(ioError)"opencl_transfer_error" else "all_blank_batch"
         diagnostic=diagnoseSession(e,captured,history,reason,out)
        }
        require(dims.size==3&&dims[0].toLong()==shape[0]&&dims[2]==2&&out.size<=65536&&dims.fold(1L){a,v->a*v}==out.size.toLong())
        // Trace the exact previously failing input once, even if now valid.
        // Preserve original ordinary-path output and detail; diagnostics are not timed benchmarks.
        if(!invalid&&!ioError&&!verifiedTarget&&tuning==GpuTuning.NONE_LOW&&shape.contentEquals(longArrayOf(1,3,48,423))){
         val hash=inputDigest(bytes)
         if(hash=="d946c68f2fff12f21a9c65f3c28d41486e5d1b2ee72bdc8e0ef7d0e0da34f580"){
          verifiedTarget=true
          val trace=try{e.inspect(bytes.duplicate().order(ByteOrder.nativeOrder()).apply{rewind()}.asFloatBuffer(),shape)}catch(t:Exception){"MEAN_FIX_TRACE_ERROR "+t}
          diagnostic+="\nMEAN_FIX_TARGET original_input_sha256=$hash ordinary_output_finite=1 diagnostic_timing_not_benchmark=1\n"+trace.take(140000)
         }else diagnostic+="\nMEAN_FIX_SHAPE_MATCH input_sha256=$hash target_match=0"
        }
        // The exact observed failing crop is checked once even when it succeeds.
        val target=captured.hash=="ede55814fc2e0641b75fdbd253975db869a0e43fc1612caa629faae7a66ee015"
        if(target&&!sessionTargetChecked){
         sessionTargetChecked=true
         if(diagnostic.isEmpty())diagnostic=diagnoseSession(e,captured,history,"known_target_control",out)
        }
        push(captured)
        val details=originalDetail+" SESSION_INPUT sha256="+captured.hash+" prefix_widths="+history.map{it.shape[3]}+" target_match="+target+" "+diagnostic
        val commands=Regex("executed_commands_by_backend=([^ ]*)").find(details)?.groupValues?.get(1).orEmpty()
        check(Regex("(?:^|,)3:[1-9][0-9]*(?:,|$)").containsMatchIn(commands)){"OpenCL did not execute any traced command: "+details}
        if(invalid)throw IllegalStateException("ROOT_ORIGINAL_INVALID "+diagnostic)
        // Preserve original result for evidence. Do not silently substitute reference values.
        b.putFloatArray("values",out);b.putIntArray("dims",dims);b.putString("detail",details+" cache_bytes="+File(cacheDir,tuning.cacheName).length())
        b.putLong("pss",Debug.getPss())
       }finally{SharedMemory.unmap(bytes)}
      }finally{mem.close()}
     }
     3->{
      // Fresh interpreter/session, same process and persistent cache.
      val f=file?:error("model not staged")
      val started=SystemClock.elapsedRealtime()
      val old=engine;engine=null;old?.close();clearRecent();diagnosed=false
      val cache=File(cacheDir,tuning.cacheName)
      val before=cache.length()
      engine=NativeMnn(f.absolutePath,3,m.arg1,cache.absolutePath,tuning)
      b.putString("detail","worker_pid="+android.os.Process.myPid()+" session_reset_ms="+(SystemClock.elapsedRealtime()-started)+" cache_before_bytes="+before+" "+engine!!.details())
     }
     else->error("unknown GPU message")
    }
   }catch(t:Throwable){b.putString("error",t.toString())}
   reply.data=b
   runCatching{m.replyTo.send(reply)}
   true
  }
 }
 // Replay the actual recent tensor bytes, not regenerated crops or synthetic text.
 private fun diagnoseSession(old:NativeMnn,target:Captured,history:List<Captured>,reason:String,original:FloatArray?):String {
  val log=StringBuilder()
  fun line(s:String){log.append(s).append('\n')}
  fun summary(out:FloatArray)="steps="+out.size/2+" nonzero="+countNonzero(out)+" invalid="+(out.indices step 2).count{i->!out[i].isFinite()||!out[i+1].isFinite()||out[i]<0f||out[i]>=6625f||out[i]!=out[i].toInt().toFloat()}
  val sequence=history+target
  line("SESSION_DIAG_BEGIN reason=$reason precision=$tuning target_sha256="+target.hash+" target_shape="+target.shape.contentToString()+" captured_prefix="+history.size+" original="+(original?.let{summary(it)}?:"unavailable"))
  for((i,v) in sequence.withIndex())line("SESSION_SEQUENCE step=$i shape="+v.shape.contentToString()+" sha256="+v.hash)
  var repeated:FloatArray?=null
  try{val r=old.infer(direct(target),target.shape);repeated=r;line("SESSION_OLD_REPEAT "+summary(r)+" same_original_ids="+(original?.let{sameIds(it,r)}?:"unknown"))}catch(t:Exception){line("SESSION_OLD_REPEAT_ERROR "+t)}
  val f=file?:return log.toString()
  // Fresh direct control: isolated empty cache, same precision, same exact input.
  var directCache:File?=null
  var reference:FloatArray?=null
  try{
   directCache=File.createTempFile("session-direct-", ".cache",cacheDir).also{it.delete()}
   NativeMnn(f.absolutePath,3,threadCount,directCache.absolutePath,tuning).use{fresh->
    val result=fresh.infer(direct(target),target.shape);reference=result
    line("SESSION_FRESH_DIRECT "+summary(result)+" same_original_ids="+(original?.let{sameIds(it,result)}?:"unknown"))
    // Compare normal-path results first; callbacks may alter synchronization.
    if(repeated!=null&&!sameIds(repeated!!,result)){
     line(old.compare(fresh,direct(target),target.shape))
     val oldAfter=old.infer(direct(target),target.shape)
     val freshAfter=fresh.infer(direct(target),target.shape)
     line("SESSION_POST_TRACE old="+summary(oldAfter)+" fresh="+summary(freshAfter)+" old_same_before="+sameIds(repeated!!,oldAfter)+" fresh_same_before="+sameIds(result,freshAfter))
    }else line("PAIR_SKIPPED reason=ordinary_ids_match_or_old_repeat_unavailable")
   }
  }catch(t:Exception){line("SESSION_FRESH_DIRECT_ERROR "+t)}
  finally{directCache?.delete()}
  // Recreate the observed sequence in another independent session.
  var replayCache:File?=null
  try{
   replayCache=File.createTempFile("session-replay-", ".cache",cacheDir).also{it.delete()}
   NativeMnn(f.absolutePath,3,threadCount,replayCache.absolutePath,tuning).use{replay->
    for((i,v) in sequence.withIndex()){
     val result=replay.infer(direct(v),v.shape)
     line("SESSION_REPLAY step=$i shape="+v.shape.contentToString()+" "+summary(result)+" target="+(i==sequence.lastIndex)+" same_direct_ids="+(if(i==sequence.lastIndex&&reference!=null)sameIds(reference!!,result).toString() else "n/a"))
    }
   }
  }catch(t:Exception){line("SESSION_REPLAY_ERROR "+t)}
  finally{replayCache?.delete()}
  line("SESSION_DIAG_END diagnostic_timing_not_benchmark=1 original_result_not_replaced=1 prefix_is_bounded_history=1")
  return log.toString().take(190000)
 }
 // Only one anomaly per client session; normal healthy batches keep their path.
 private fun inputDigest(bytes:java.nio.ByteBuffer):String =
  java.security.MessageDigest.getInstance("SHA-256").apply{update(bytes.duplicate().apply{rewind()})}.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
 private fun diagnose(e:NativeMnn,bytes:java.nio.ByteBuffer,shape:LongArray,reason:String):String{
  val log=StringBuilder()
  val digest=inputDigest(bytes)
  fun input()=bytes.duplicate().order(ByteOrder.nativeOrder()).apply{rewind()}.asFloatBuffer()
  fun line(s:String){log.append(s).append('\n')}
  fun summary(out:FloatArray):String{
   val n=out.size/2
   var invalidIndex=0;var badScore=0;var blank=0
   for(i in 0 until n){val x=out[i*2];val y=out[i*2+1];if(!x.isFinite()||x<0f||x>=6625f||x!=x.toInt().toFloat())invalidIndex++;if(!y.isFinite())badScore++;if(x==0f)blank++}
   return "steps=$n invalid_index=$invalidIndex invalid_score=$badScore zero_index=$blank first="+out.take(8)
  }
  line("ROOT_DIAG_BEGIN reason=$reason precision=$tuning shape="+shape.contentToString()+" input_sha256="+digest)
  // Repeat the ordinary path first. Callback readbacks change synchronization.
  try{val out=e.infer(input(),shape);line("ROOT_SAME_SESSION "+summary(out)+" "+e.details())}
  catch(t:Exception){line("ROOT_SAME_SESSION error="+t)}
  try{line(e.inspect(input(),shape))}catch(t:Exception){line("ROOT_TRACE_EXCEPTION "+t)}
  val f=file
  if(f!=null)for(policy in listOf(tuning,GpuTuning.NONE,GpuTuning.NONE_NORMAL).distinct()){
   // Separate interpreter and unique cache. No re-cropping or padding.
   var cache:File?=null
   try{
    cache=File.createTempFile("rootdiag-", ".cache",cacheDir).also{it.delete()}
    NativeMnn(f.absolutePath,3,threadCount,cache.absolutePath,policy).use{fresh->
     try{val out=fresh.infer(input(),shape);line("ROOT_FRESH precision=$policy "+summary(out)+" "+fresh.details())}
     catch(t:Exception){line("ROOT_FRESH precision=$policy error="+t)}
    }
   }catch(t:Exception){line("ROOT_FRESH precision=$policy setup_error="+t)}
   finally{cache?.delete()}
  }
  line("ROOT_DIAG_END diagnostic_timing_not_benchmark=1")
  return log.toString().take(160000)
 }
 override fun onBind(i:Intent?):IBinder=Messenger(handler).binder
 override fun onDestroy(){
  handler.post{try{engine?.close()}finally{engine=null;file?.delete();thread.quitSafely()}}
  super.onDestroy()
 }
}

// Transport loss is separate from engine errors and timeouts. Only a known
// pre-dispatch loss may be recovered before the first GPU inference of a page.
internal class GpuTransportLost(message:String,val beforeSend:Boolean):IllegalStateException(message)
internal class GpuClient(private val context:Context,threads:Int,val tuning:GpuTuning):AutoCloseable{
 data class Output(val values:FloatArray,val shape:IntArray,val detail:String)
 private val connected=CountDownLatch(1)
 private val responses=ArrayBlockingQueue<Bundle>(1)
 private val replies=HandlerThread("OpenOCR-GPU-reply").apply{start()}
 private val reply=Messenger(Handler(replies.looper){m->responses.offer(m.data);true})
 private val linkLock=Any()
 @Volatile private var remote:Messenger?=null
 @Volatile private var failureReason:String?=null
 @Volatile private var transportLost=false
 @Volatile private var closed=false
 @Volatile var completedInferences=0L
  private set
 private var bound=false
 private var linkedBinder:IBinder?=null
 private val death=IBinder.DeathRecipient{disconnected("binder_death")}
 private fun disconnected(reason:String){
  synchronized(linkLock){
   if(closed||failureReason!=null)return
   transportLost=true
   failureReason=reason
   remote=null
   connected.countDown()
   responses.offer(Bundle().apply{putString("error","GPU transport lost: "+reason);putBoolean("local_transport_lost",true)})
  }
 }
 private fun engineFailed(reason:String){
  synchronized(linkLock){if(failureReason==null)failureReason=reason}
 }
 private val conn=object:ServiceConnection{
  override fun onServiceConnected(n:ComponentName,b:IBinder){
   synchronized(linkLock){
    // A client generation is permanently invalid after death. Never adopt
    // Android's automatic reconnect into an already initialized client.
    if(closed||failureReason!=null)return
    if(linkedBinder!=null&&linkedBinder!==b){
     disconnected("unexpected_reconnect");return
    }
    try{
     if(linkedBinder==null){b.linkToDeath(death,0);linkedBinder=b}
     if(!b.isBinderAlive){disconnected("binder_not_alive");return}
     remote=Messenger(b);connected.countDown()
    }catch(t:RemoteException){disconnected("link_to_death_failed")}
   }
  }
  override fun onServiceDisconnected(n:ComponentName){disconnected("service_disconnected")}
  override fun onBindingDied(n:ComponentName){disconnected("binding_died")}
  override fun onNullBinding(n:ComponentName){disconnected("null_binding")}
 }
 val loadDetail:String
 init{
  try{
   // Keep the worker at the client's importance while bound; Android may
   // still reclaim it, especially when the photo picker backgrounds us.
   bound=context.bindService(Intent(context,GpuWorker::class.java),conn,Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
   check(bound&&connected.await(20,TimeUnit.SECONDS)&&remote!=null&&failureReason==null){"GPU service connection failed: "+failureReason}
   loadDetail=call(1,Bundle(),threads).getString("detail").orEmpty()
  }catch(t:Throwable){close();throw t}
 }
 // Called on the OCR executor, never on the UI thread. A live binder is not
 // proof of a healthy GPU engine; engine failures invalidate the client too.
 fun unavailableReason(probe:Boolean=false):String?{
  if(closed)return "closed"
  failureReason?.let{return it}
  val r=remote?:return "not_connected"
  if(!r.binder.isBinderAlive||(probe&&!r.binder.pingBinder())){
   disconnected("binder_not_alive")
   return failureReason?:"binder_not_alive"
  }
  return failureReason
 }
 private fun call(kind:Int,b:Bundle,threads:Int=0):Bundle{
  unavailableReason()?.let{
   if(transportLost)throw GpuTransportLost("GPU transport lost before send: "+it,true)
   error("GPU worker unavailable: "+it)
  }
  val r=remote?:throw GpuTransportLost("GPU connection lost before send",true)
  val m=Message.obtain(null,kind);m.arg1=threads;m.arg2=tuning.wire;m.data=b;m.replyTo=reply
  try{r.send(m)}catch(t:RemoteException){
   disconnected("send_remote_exception")
   throw GpuTransportLost("GPU transport lost during send: "+t,false)
  }
  val result=responses.poll(120,TimeUnit.SECONDS)?:run{engineFailed("response_timeout");error("GPU worker timed out after 120s")}
  if(result.getBoolean("local_transport_lost"))throw GpuTransportLost(result.getString("error").orEmpty(),false)
  result.getString("error")?.let{engineFailed("engine_error");error(it)}
  return result
 }
 fun resetSession(threads:Int):String=call(3,Bundle(),threads).getString("detail").orEmpty()
 fun infer(input:FloatBuffer,shape:LongArray):Output{
  val start=SystemClock.elapsedRealtime()
  val data=input.duplicate().apply{rewind()}
  val bytes=Math.multiplyExact(data.remaining(),4)
  require(bytes.toLong()==shape.fold(4L){a,v->a*v})
  val mem=SharedMemory.create("ocr-tensor",bytes)
  try{
   val buffer=mem.mapReadWrite()
   try{buffer.order(ByteOrder.nativeOrder()).asFloatBuffer().put(data)}finally{SharedMemory.unmap(buffer)}
   check(mem.setProtect(OsConstants.PROT_READ))
   val copied=SystemClock.elapsedRealtime()
   val result=call(2,Bundle().apply{putParcelable("tensor",mem);putLongArray("shape",shape)})
   val out=Output(result.getFloatArray("values")?:error("missing compact values"),result.getIntArray("dims")?:error("missing compact shape"),
    "ipc_input_copy_ms="+(copied-start)+" ipc_roundtrip_ms="+(SystemClock.elapsedRealtime()-copied)+" gpu_process_pss_kb="+result.getLong("pss")+" "+result.getString("detail"))
   completedInferences++
   return out
  }finally{mem.close()}
 }
 override fun close(){
  synchronized(linkLock){
   if(closed)return
   closed=true;remote=null;connected.countDown()
   linkedBinder?.let{runCatching{it.unlinkToDeath(death,0)}};linkedBinder=null
   responses.offer(Bundle().apply{putString("error","GPU client closed");putBoolean("local_transport_lost",true)})
  }
  if(bound)runCatching{context.unbindService(conn)}
  bound=false;replies.quitSafely()
 }
}
