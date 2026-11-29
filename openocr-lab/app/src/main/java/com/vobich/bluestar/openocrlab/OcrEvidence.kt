package com.vobich.bluestar.openocrlab

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.*

/** Full evidence is opt-in. Raw bytes stay on the device; never used by cloud transport. */
internal class EvidenceSource(val name:String,val info:JSONObject,val open:()->InputStream,val expectedHash:String?=null){
 companion object{
  fun camera(frame:PhoneCamera.Frame):EvidenceSource{
   val info=JSONObject().put("source",if(frame.jpeg)"camera_jpeg" else "camera_yuv420_packed_nv21")
    .put("native_width",frame.width).put("native_height",frame.height)
    .put("requested_width",frame.requestedWidth).put("requested_height",frame.requestedHeight)
    .put("rotation_degrees",frame.rotation).put("raw_bytes",frame.bytes.size)
    .put("acquired_elapsed_ms",frame.acquiredAt).put("sensor_timestamp_ns",frame.sensorTimestamp)
   return EvidenceSource(if(frame.jpeg)"01_original.jpg"else "01_original.nv21",info,{frame.bytes.inputStream()})
  }
  fun album(c:Context,uri:Uri,hash:String?):EvidenceSource{
   val resolver=c.applicationContext.contentResolver
   val mime=resolver.getType(uri).orEmpty()
   val ext=when(mime){"image/jpeg"->"jpg";"image/png"->"png";"image/webp"->"webp";"image/heic"->"heic";"image/heif"->"heif";else->"bin"}
   return EvidenceSource("01_original."+ext,JSONObject().put("source","album").put("mime",mime)
    .put("original_reopened_for_evidence",true).put("expected_sha256",hash?:JSONObject.NULL),
    {resolver.openInputStream(uri)?:error("无法重新读取相册原文件")},hash)
  }
 }
}
internal class EvidenceRun(val dir:File,val id:String){
 private val lock=Any()
 fun put(name:String,text:String){synchronized(lock){
  runCatching{
   val f=File(dir,name);val tmp=File(dir,name+".tmp")
   tmp.writeText(text,Charsets.UTF_8);check(tmp.renameTo(f)){"取证文件写入失败"}
  }.onFailure{android.util.Log.e("OcrEvidence","file_write_failed "+id+" "+name)}
 }}
 fun append(name:String,text:String){synchronized(lock){
  runCatching{File(dir,name).appendText(text+"\n",Charsets.UTF_8)}.onFailure{android.util.Log.e("OcrEvidence","file_append_failed "+id+" "+name)}
 }}
 fun event(text:String)=append("events.txt",SystemClock.elapsedRealtime().toString()+" "+text)
 fun tts(index:String,chunk:String){append("08_tts_text.txt",chunk);event("TTS_SUBMIT id="+index+" chars="+chunk.length)}
}
internal object OcrEvidence{
 // One image job at a time, no unbounded full-resolution bitmap queue.
 private val writer=Executors.newSingleThreadExecutor()
 private val imageBusy=AtomicBoolean(false)
 private const val MIN_FREE=256L*1024*1024
 private const val MAX_TOTAL=1024L*1024*1024
 fun root(c:Context)=File(c.filesDir,"ocr-evidence")
 fun mode(c:Context)=OcrPreferences.index(c,"diagnostic_mode",2,3)
 fun stats(c:Context):Pair<Int,Int>{
  val dirs=root(c).listFiles()?.filter{it.isDirectory}.orEmpty()
  val good=dirs.count{File(it,"02_ocr_input.png").isFile&&File(it,"03_detection_boxes.png").isFile&&runCatching{File(it,"image_status.txt").readText().startsWith("COMPLETE")}.getOrDefault(false)}
  return Pair(good,dirs.size-good)
 }
 fun begin(c:Context,id:String,meta:JSONObject):EvidenceRun?{
  if(mode(c)!=2)return null
  return runCatching{
   val dir=File(root(c),id);check(dir.mkdirs()||dir.isDirectory)
   EvidenceRun(dir,id).also{it.put("10_metadata.json",meta.toString(2));it.event("RUN_BEGIN")}
  }.onFailure{android.util.Log.e("OcrEvidence","begin_failed",it)}.getOrNull()
 }
 private fun png(b:Bitmap,f:File){val tmp=File(f.parentFile,f.name+".tmp");tmp.outputStream().use{check(b.compress(Bitmap.CompressFormat.PNG,100,it))};check(tmp.renameTo(f))}
 private fun gray(c:Int)=((Color.red(c)*77+Color.green(c)*150+Color.blue(c)*29) shr 8).toDouble()
 // Native-pixel sampled Laplacian variance. Not a universal pass/fail threshold.
 private fun quality(b:Bitmap):JSONObject{
  val step=max(1,max(b.width,b.height)/512);var n=0L;var sum=0.0;var sq=0.0;var lum=0.0;var dark=0L;var light=0L
  for(y in 1 until b.height-1 step step)for(x in 1 until b.width-1 step step){
   val g=gray(b.getPixel(x,y));val v=gray(b.getPixel(x-1,y))+gray(b.getPixel(x+1,y))+gray(b.getPixel(x,y-1))+gray(b.getPixel(x,y+1))-4*g
   n++;sum+=v;sq+=v*v;lum+=g;if(g<=8)dark++;if(g>=247)light++
  }
  val d=n.coerceAtLeast(1).toDouble()
  return JSONObject().put("sample_count",n).put("sample_step_px",step)
   .put("laplacian_variance_native_neighbors",max(0.0,sq/d-(sum/d)*(sum/d)))
   .put("mean_luminance",lum/d).put("dark_fraction",dark/d).put("bright_fraction",light/d)
   .put("interpretation","comparison only; resolution does not guarantee focus")
 }
 fun images(c:Context,run:EvidenceRun?,source:EvidenceSource?,bm:Bitmap,boxes:List<FloatArray>){
  if(run==null)return
  if(!imageBusy.compareAndSet(false,true)){run.event("IMAGE_EVIDENCE_SKIPPED writer_busy");run.put("image_status.txt","SKIPPED: previous full-resolution image job still writing");return}
  val started=SystemClock.elapsedRealtime()
  val snapshot=try{bm.copy(Bitmap.Config.ARGB_8888,true)?:error("Bitmap复制失败")}catch(t:Throwable){
   imageBusy.set(false);run.put("image_status.txt","FAILED: snapshot "+t.javaClass.simpleName);return
  }
  val sourceMeta=JSONObject().put("ocr_width",bm.width).put("ocr_height",bm.height)
   .put("ocr_config",bm.config?.name?: "unknown").put("snapshot_config","ARGB_8888")
   .put("snapshot_copy_ms",SystemClock.elapsedRealtime()-started)
   .put("ocr_pixels",bm.width.toLong()*bm.height).put("db_internal_resize_is_separate",true)
   .put("capture",source?.info?:JSONObject.NULL)
  val points=boxes.map{it.copyOf()}
  run.put("image_status.txt","PENDING");run.event("IMAGE_SNAPSHOT copy_ms="+sourceMeta.optLong("snapshot_copy_ms"))
  val root=root(c.applicationContext)
  writer.execute{
   try{
    val used=root.walkTopDown().filter{it.isFile}.sumOf{it.length()}
    check(root.usableSpace>=MIN_FREE&&used<MAX_TOTAL){"取证空间不足：请先导出再清理"}
    if(source!=null){
     try{
      val raw=File(run.dir,source.name);val tmp=File(run.dir,source.name+".tmp")
      source.open().use{input->tmp.outputStream().use{input.copyTo(it)}}
      val hash=tmp.inputStream().use{ExperimentHistory.sampleHash(it)}
      val matched=source.expectedHash==null||source.expectedHash==hash
      sourceMeta.put("original_sha256",hash).put("original_bytes",tmp.length()).put("original_hash_match",matched)
      if(matched)check(tmp.renameTo(raw))else{tmp.delete();run.event("ORIGINAL_HASH_MISMATCH")}
     }catch(t:Throwable){run.event("ORIGINAL_WRITE_FAILED "+t.javaClass.simpleName);sourceMeta.put("original_error",t.javaClass.simpleName)}
    }else sourceMeta.put("original_error","source unavailable")
    sourceMeta.put("quality",quality(snapshot))
    png(snapshot,File(run.dir,"02_ocr_input.png"))
    sourceMeta.put("ocr_input_png_sha256",File(run.dir,"02_ocr_input.png").inputStream().use{ExperimentHistory.sampleHash(it)})
    val canvas=Canvas(snapshot);val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.CYAN;style=Paint.Style.STROKE;strokeWidth=max(2f,snapshot.width/500f)}
    val label=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.YELLOW;textSize=max(14f,snapshot.width/95f)}
    for((i,p) in points.withIndex())if(p.size==8){
     val path=Path();path.moveTo(p[0],p[1]);for(j in 1..3)path.lineTo(p[j*2],p[j*2+1]);path.close();canvas.drawPath(path,paint);canvas.drawText((i+1).toString(),p[0],max(label.textSize,p[1]),label)
    }
    png(snapshot,File(run.dir,"03_detection_boxes.png"))
    sourceMeta.put("boxes",points.size)
    run.put("image_status.txt",if(sourceMeta.has("original_error")||sourceMeta.optBoolean("original_hash_match",true)==false)"PARTIAL: input/boxes saved; original unavailable or changed"else "COMPLETE")
   }catch(t:Throwable){run.put("image_status.txt","FAILED: "+t.javaClass.simpleName+" "+t.message.orEmpty());run.event("IMAGE_WRITE_FAILED "+t.javaClass.simpleName)}
   finally{run.put("image_metadata.json",sourceMeta.toString(2));snapshot.recycle();imageBusy.set(false)}
  }
 }
 fun export(c:Context,history:ExperimentHistory,out:OutputStream,done:(String?)->Unit){
  val root=root(c.applicationContext)
  writer.execute{
   try{ZipOutputStream(out.buffered()).use{z->
    z.putNextEntry(ZipEntry("README.txt"));z.write(("Local OCR diagnostic evidence. Original camera JPEG bytes or packed NV21; PNG is the actual upright bitmap snapshot (ARGB_8888). No API keys or HTTP authorization headers. Image evidence can be partial/skipped; inspect image_status.txt. Times are elapsed monotonic milliseconds. Sharpness is a comparative sample, not a calibrated threshold. PSS is sampled, not absolute peak.\n").toByteArray());z.closeEntry()
    z.putNextEntry(ZipEntry("09_diagnostics.txt"));history.copyTo(z);z.closeEntry()
    val counts=stats(c);z.putNextEntry(ZipEntry("evidence_manifest.txt"));z.write(("mode="+mode(c)+"\ncomplete_image_runs="+counts.first+"\npartial_or_pending_runs="+counts.second+"\n"+(if(counts.first==0)"NO_COMPLETE_IMAGE_EVIDENCE: enable full image evidence before capture and retry.\n"else "")).toByteArray());z.closeEntry()
    CrashEvidence(c.applicationContext).appendTo(z)
    if(root.isDirectory)for(f in root.walkTopDown().filter{it.isFile&&!it.name.endsWith(".tmp")}){
     z.putNextEntry(ZipEntry("runs/"+f.relativeTo(root).invariantSeparatorsPath));f.inputStream().use{it.copyTo(z)};z.closeEntry()
    }
   };done(null)}catch(t:Throwable){runCatching{out.close()};done(t.message?:t.javaClass.simpleName)}
  }
 }
 fun clear(c:Context,done:(Boolean)->Unit){val root=root(c.applicationContext);writer.execute{done(!root.exists()||root.deleteRecursively())}}
}
