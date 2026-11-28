package com.vobich.bluestar.cloudprobe

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import java.io.File

/** Observational instrumentation only. No affinity, priority, clocks, or engine changes. */
internal class OcrRuntimeDiagnostic(private val context:Context) {
    private data class Stamp(val wall:Long,val process:Long,val thread:Long)
    private fun stamp()=Stamp(SystemClock.elapsedRealtimeNanos(),Process.getElapsedCpuTime(),Debug.threadCpuTimeNanos())
    private val start=stamp()
    private var last=start
    private var overheadNs=0L
    private val tid=Process.myTid()
    private fun safeRead(path:String):String=runCatching{File(path).readText().trim().take(4096)}.getOrDefault("unavailable")
    private fun clean(s:String)=s.replace('\n',' ').replace('\r',' ').take(500)
    private fun snapshot(label:String,note:(String)->Unit){
        val at=SystemClock.elapsedRealtimeNanos()
        runCatching {
            val am=context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mem=ActivityManager.MemoryInfo();am.getMemoryInfo(mem)
            val pm=context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val status=safeRead("/proc/self/task/$tid/status").lineSequence().filter{it.startsWith("Cpus_allowed_list:")||it.startsWith("voluntary_ctxt_switches:")||it.startsWith("nonvoluntary_ctxt_switches:")}.joinToString(";")
            val sched=safeRead("/proc/self/task/$tid/schedstat")
            val freq=runCatching{
                File("/sys/devices/system/cpu/cpufreq").listFiles()?.filter{it.name.startsWith("policy")}?.sortedBy{it.name}?.take(16)?.joinToString(";"){p->p.name+":"+safeRead(File(p,"related_cpus").path)+":"+safeRead(File(p,"scaling_cur_freq").path)}.orEmpty().ifEmpty{"unavailable"}
            }.getOrDefault("unavailable")
            note("CPU_ENV stage=$label pid="+Process.myPid()+" tid=$tid cores="+Runtime.getRuntime().availableProcessors()+" priority="+Process.getThreadPriority(tid)+" thermal="+(if(Build.VERSION.SDK_INT>=29)pm.currentThermalStatus else -1)+" power_save="+pm.isPowerSaveMode+" system_avail_kb="+mem.availMem/1024+" system_total_kb="+mem.totalMem/1024+" low_memory="+mem.lowMemory+" java_used_kb="+(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory())/1024+" native_heap_kb="+Debug.getNativeHeapAllocatedSize()/1024+" main_pss_kb="+Debug.getPss()+" gc_count="+(Debug.getRuntimeStat("art.gc.gc-count")?:"unavailable")+" gc_time_ms="+(Debug.getRuntimeStat("art.gc.gc-time")?:"unavailable")+" caller_status="+clean(status.ifEmpty{"unavailable"})+" caller_schedstat="+clean(sched)+" policy_freq_khz="+clean(freq))
        }.onFailure{note("CPU_ENV stage=$label unavailable="+it.javaClass.simpleName)}
        overheadNs+=SystemClock.elapsedRealtimeNanos()-at
    }
    fun begin(note:(String)->Unit){snapshot("after_decode",note)}
    fun phase(name:String,note:(String)->Unit){
        val now=stamp()
        note("CPU_PHASE stage=$name wall_ms="+(now.wall-last.wall)/1_000_000.0+" process_cpu_ms="+(now.process-last.process)+" caller_cpu_ms="+(if(now.thread>=0&&last.thread>=0)(now.thread-last.thread)/1_000_000.0 else -1.0)+" scope=main_process_all_threads")
        last=now
        overheadNs+=SystemClock.elapsedRealtimeNanos()-now.wall
    }
    fun finish(note:(String)->Unit){
        val end=stamp()
        snapshot("after_ocr",note)
        note("CPU_DIAG_SUMMARY wall_before_final_snapshot_ms="+(end.wall-start.wall)/1_000_000.0+" main_process_cpu_ms="+(end.process-start.process)+" caller_cpu_ms="+(if(end.thread>=0&&start.thread>=0)(end.thread-start.thread)/1_000_000.0 else -1.0)+" probe_overhead_ms="+overheadNs/1_000_000.0+" process_cpu_includes_ort_workers_and_other_app_threads=1 gpu_worker_excluded=1")
    }
    companion object {
        fun workerExit(context:Context,detail:String,trigger:String,note:(String)->Unit){
            val pid=Regex("worker_pid=([0-9]+)").find(detail)?.groupValues?.get(1)?.toIntOrNull()
            if(pid==null||Build.VERSION.SDK_INT<30){note("GPU_EXIT_INFO unavailable=pid_or_api trigger="+trigger.take(200));return}
            runCatching {
                val am=context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val records=am.getHistoricalProcessExitReasons(context.packageName,pid,4)
                if(records.isEmpty())note("GPU_EXIT_INFO worker_pid=$pid pending_or_unavailable=1 trigger="+trigger.take(200))
                for(r in records)note("GPU_EXIT_INFO worker_pid=$pid recorded_pid="+r.pid+" process="+r.processName+" timestamp_ms="+r.timestamp+" reason="+r.reason+" status="+r.status+" importance="+r.importance+" pss_kb="+r.pss+" rss_kb="+r.rss+" description="+r.description.orEmpty().replace('\n',' ').take(500)+" trigger="+trigger.take(200))
            }.onFailure{note("GPU_EXIT_INFO worker_pid=$pid unavailable="+it.javaClass.simpleName)}
        }
    }
}
