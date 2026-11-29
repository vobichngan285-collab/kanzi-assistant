package com.vobich.bluestar.openocrlab

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Local-only forensic evidence. Called on Activity's OCR executor, never GPU thread.
 * Raw native tombstones can contain private process memory/logs; explicit export only.
 */
internal class CrashEvidence(private val context:Context){
 companion object {
  private val lock=Any()
  private val collector=java.util.concurrent.Executors.newSingleThreadExecutor()
  fun captureLater(context:Context,pid:Int){
   // Never hold the OCR executor or retry inference for evidence.
   runCatching{collector.execute{runCatching{CrashEvidence(context.applicationContext).collect(pid){android.util.Log.i("GpuForensics",it.take(2000))}}}}
  }
 }
 private val dir=File(context.filesDir,"gpu-crash-evidence").apply{mkdirs()}
 private val maxTrace=32L*1024*1024
 private val names=mapOf(1 to "journal_ready",2 to "open_enter",3 to "create_session",4 to "open_complete",10 to "input_received",11 to "resize_tensor",12 to "resize_session",13 to "resize_complete",14 to "input_host_alloc",15 to "upload",16 to "upload_complete",17 to "run_session",18 to "run_returned",19 to "output_host_alloc",20 to "output_sync_copy",21 to "output_copy_complete",22 to "index_lookup",23 to "index_sync_copy",24 to "index_copy_complete",25 to "cache_update",26 to "cache_update_complete",27 to "jni_return",30 to "close_enter",31 to "close_complete")
 private val stageName=Regex("stage-(\\d+)-(\\d+)\\.bin")
 private fun stageFor(pid:Int,at:Long):File?=dir.listFiles().orEmpty().mapNotNull{f->
  val m=stageName.matchEntire(f.name)?:return@mapNotNull null
  val born=m.groupValues[2].toLongOrNull()?:return@mapNotNull null
  if(m.groupValues[1].toIntOrNull()==pid&&born<=at)Pair(f,born)else null
 }.maxByOrNull{it.second}?.first
 private fun stages(f:File?):String{
  if(f==null||f.length()!=4096L)return "GPU_STAGE unavailable=1\n"
  val bb=ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
  data class Row(val seq:Long,val text:String)
  val rows=(0 until 64).mapNotNull{i->
   bb.position(i*64)
   val seq=bb.int.toLong() and 0xffffffffL
   val stage=bb.int;val pid=bb.int;val tid=bb.int;val batch=bb.int
   val b=bb.int;val c=bb.int;val h=bb.int;val w=bb.int
   val lo=bb.int.toLong() and 0xffffffffL;val hi=bb.int.toLong() and 0xffffffffL
   if(seq==0L||((seq-1)%64).toInt()!=i||pid!=stageName.matchEntire(f.name)?.groupValues?.get(1)?.toIntOrNull())null
   else Row(seq,"GPU_STAGE seq=$seq pid=$pid tid=$tid batch=$batch shape=[$b,$c,$h,$w] stage="+(names[stage]?:stage.toString())+" monotonic_ns="+((hi shl 32) or lo))
  }.sortedBy{it.seq}
  return "GPU_STAGE_JOURNAL file="+f.name+" committed="+rows.size+" association=pid_latest_start_before_exit\n"+rows.joinToString("\n"){it.text}+"\n"
 }
 fun collect(pid:Int?,note:(String)->Unit){synchronized(lock){
  if(Build.VERSION.SDK_INT<30){if(pid!=null)note("GPU_EXIT_INFO unsupported_sdk");return}
  try{
   val am=context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
   val exits=am.getHistoricalProcessExitReasons(context.packageName,pid?:0,32).filter{it.processName==context.packageName+":gpu_worker"}
   if(pid!=null&&exits.isEmpty())note("GPU_EXIT_INFO unavailable_at_query=1 pid=$pid retry_next_scan=1")
   for(e in exits){
    val key="exit-"+e.pid+"-"+e.timestamp
    val summary=File(dir,key+".txt")
    if(summary.exists()){if(pid!=null)note("GPU_EXIT_EVIDENCE already_saved="+summary.name);continue}
    val prefix="GPU_EXIT_INFO pid="+e.pid+" process="+e.processName+" reason="+e.reason+" status="+e.status+" timestamp="+e.timestamp+" pss_kb="+e.pss+" rss_kb="+e.rss+" description="+e.description+"\n"+stages(stageFor(e.pid,e.timestamp))
    if(e.reason!=ApplicationExitInfo.REASON_CRASH_NATIVE||Build.VERSION.SDK_INT<31){
     summary.writeText(prefix+"TOMBSTONE not_native_or_unsupported\n");note(summary.readText());continue
    }
    val raw=File(dir,key+".pb")
    if(!raw.exists()){
     val tmp=File(dir,key+".partial")
     try{
      val input=e.traceInputStream
      if(input==null){note(prefix+"TOMBSTONE unavailable_at_query=1 retry_next_scan=1");continue}
      input.use{src->tmp.outputStream().use{out->
       val buf=ByteArray(64*1024);var total=0L
       while(true){val n=src.read(buf);if(n<0)break;if(n==0)continue;total+=n;require(total<=maxTrace){"trace exceeds 32 MiB"};out.write(buf,0,n)}
       require(total>0){"empty trace"}
      }}
      check(tmp.renameTo(raw)){"raw rename failed"}
     }catch(t:Exception){tmp.delete();note(prefix+"TOMBSTONE read_error="+t.message+" retry_next_scan=1");continue}
    }
    val parsed=try{
     val t=TombstoneSummary.parse(raw.readBytes())
     if(t.pid!=e.pid||(t.command.isNotEmpty()&&t.command!=e.processName))"TOMBSTONE identity_mismatch raw_retained=1 parsed_pid="+t.pid+" command="+t.command+"\n"
     else t.text
    }catch(t:Exception){"TOMBSTONE parse_error="+t.message+" raw_retained=1\n"}
    val result=prefix+"TOMBSTONE_RAW file="+raw.name+" bytes="+raw.length()+"\n"+parsed
    summary.writeText(result);note(result)
   }
  }catch(t:Exception){note("GPU_EXIT_EVIDENCE error="+t.toString())}
 }}
 fun appendTo(z:ZipOutputStream){
  synchronized(lock){
   // Retry tombstones that were not available immediately after Binder death.
   val scan=StringBuilder()
   collect(null){scan.append(it).append('\n')}
   z.putNextEntry(ZipEntry("gpu-native/collection_status.txt"));z.write(scan.toString().toByteArray(Charsets.UTF_8));z.closeEntry()
   for(f in dir.listFiles().orEmpty().filter{it.isFile&&(it.name.endsWith(".pb")||it.name.endsWith(".txt")||it.name.endsWith(".bin"))}.sortedBy{it.name}){
    z.putNextEntry(ZipEntry("gpu-native/"+f.name));f.inputStream().use{it.copyTo(z)};z.closeEntry()
   }
  }
 }
 fun export(out:OutputStream,history:ExperimentHistory){
  ZipOutputStream(out).use{z->
   z.putNextEntry(ZipEntry("OpenOCR_CPU_GPU_history.txt"));history.copyTo(z);z.closeEntry()
   for(f in dir.listFiles().orEmpty().filter{it.isFile&&(it.name.endsWith(".pb")||it.name.endsWith(".txt")||it.name.endsWith(".bin"))}.sortedBy{it.name}){
    z.putNextEntry(ZipEntry(f.name));f.inputStream().use{it.copyTo(z)};z.closeEntry()
   }
  }
 }
}
