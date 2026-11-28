package com.vobich.bluestar.openocrlab

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Local-only forensic evidence. Called on Activity's OCR executor, never GPU thread.
 * Raw native tombstones can contain private process memory/logs; explicit export only.
 */
internal class CrashEvidence(private val context:Context){
 private val dir=File(context.filesDir,"gpu-crash-evidence").apply{mkdirs()}
 private val maxTrace=32L*1024*1024
 fun collect(pid:Int?,note:(String)->Unit){
  if(Build.VERSION.SDK_INT<30){if(pid!=null)note("GPU_EXIT_INFO unsupported_sdk");return}
  try{
   val am=context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
   val exits=am.getHistoricalProcessExitReasons(context.packageName,pid?:0,32).filter{it.processName==context.packageName+":gpu_worker"}
   if(pid!=null&&exits.isEmpty())note("GPU_EXIT_INFO unavailable_at_query=1 pid=$pid retry_next_scan=1")
   for(e in exits){
    val key="exit-"+e.pid+"-"+e.timestamp
    val summary=File(dir,key+".txt")
    if(summary.exists()){if(pid!=null)note("GPU_EXIT_EVIDENCE already_saved="+summary.name);continue}
    val prefix="GPU_EXIT_INFO pid="+e.pid+" process="+e.processName+" reason="+e.reason+" status="+e.status+" timestamp="+e.timestamp+" pss_kb="+e.pss+" rss_kb="+e.rss+" description="+e.description+"\n"+ "GPU_STAGE unavailable=1 reason=original_native_binary_unmodified\n"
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
 }
 fun export(out:OutputStream,history:ExperimentHistory){
  ZipOutputStream(out).use{z->
   z.putNextEntry(ZipEntry("OpenOCR_CPU_GPU_history.txt"));history.copyTo(z);z.closeEntry()
   for(f in dir.listFiles().orEmpty().filter{it.isFile&&(it.name.endsWith(".pb")||it.name.endsWith(".txt"))}.sortedBy{it.name}){
    z.putNextEntry(ZipEntry(f.name));f.inputStream().use{it.copyTo(z)};z.closeEntry()
   }
  }
 }
}
