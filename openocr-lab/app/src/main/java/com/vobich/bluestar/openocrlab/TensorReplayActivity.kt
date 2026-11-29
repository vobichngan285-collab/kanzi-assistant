package com.vobich.bluestar.openocrlab

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.widget.*
import ai.onnxruntime.*
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

/** Independent process; no camera, TTS, cloud, DB, or ordinary GPU worker changes. */
class TensorReplayActivity:Activity(){
 private val worker=Executors.newSingleThreadExecutor()
 private val running=AtomicBoolean(false)
 private val cancelled=AtomicBoolean(false)
 private lateinit var status:TextView
 private lateinit var start:Button
 private lateinit var cancel:Button
 private lateinit var export:Button
 private lateinit var experiment:Spinner
 private val modes=listOf("1 原始故障对照（详细取证）","2 GEMM 执行条件修正","3 清除残留前后处理内核","4 清除完整旧 GEMM 状态","5 每次按尺寸重选 GEMM","6 重选 GEMM（轻量长循环）")
 private val report get()=File(filesDir,"historical-tensor-replay.txt")
 private val queueTrace get()=File(filesDir,"historical-tensor-queue.txt")
 private data class Batch(val key:String,val shape:LongArray,val sha:String,val ids:IntArray,val stamp:Long)
 private data class Compact(val ids:IntArray,val steps:Int,val rows:Int,val invalid:Int,val blanks:Int)
 override fun onCreate(state:Bundle?){
  super.onCreate(state)
  val bg=Color.rgb(8,27,50);val white=Color.rgb(243,248,255)
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;fitsSystemWindows=true;setPadding(24,24,24,24);setBackgroundColor(bg)}
  val title=TextView(this).apply{text="历史张量重放实验 v0.2.18";textSize=23f;setTextColor(white)};root.addView(title)
  fun button(label:String,action:()->Unit)=Button(this).apply{text=label;isAllCaps=false;setOnClickListener{action()};root.addView(this)}
  root.addView(TextView(this).apply{text="选择实验组（点击下拉菜单）";textSize=16f;setTextColor(white)})
  experiment=Spinner(this).apply{
   adapter=object:ArrayAdapter<String>(this@TensorReplayActivity,android.R.layout.simple_spinner_item,modes){
    override fun getView(position:Int,convertView:android.view.View?,parent:android.view.ViewGroup):android.view.View =
     (super.getView(position,convertView,parent) as TextView).apply{setTextColor(white);textSize=16f;setPadding(12,20,12,20)}
    override fun getDropDownView(position:Int,convertView:android.view.View?,parent:android.view.ViewGroup):android.view.View =
     (super.getDropDownView(position,convertView,parent) as TextView).apply{setTextColor(Color.BLACK);setBackgroundColor(Color.WHITE);textSize=16f;setPadding(16,24,16,24)}
   }.apply{setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)}
   backgroundTintList=android.content.res.ColorStateList.valueOf(white)
   setSelection(getPreferences(MODE_PRIVATE).getInt("mode",0).coerceIn(0,modes.lastIndex))
   root.addView(this)
  }
  start=button("选择历史诊断 ZIP 并开始"){
   startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},41)
  }
  cancel=button("停止实验"){cancelled.set(true);status.text="将在当前推理返回后停止"}
  export=button("导出重放结果 TXT"){
   startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{type="text/plain";addCategory(Intent.CATEGORY_OPENABLE);putExtra(Intent.EXTRA_TITLE,"BlueStar_Tensor_Replay_0.2.18.txt")},42)
  }
  cancel.isEnabled=false;export.isEnabled=report.isFile
  status=TextView(this).apply{textSize=16f;setTextColor(white);text=if(report.isFile)"已有重放记录，可直接导出。再次运行将追加记录。" else "选择原始 Diagnostics (10).zip，依次运行六组。每组使用独立进程及 Session，完成后会自动退出实验界面。重新进入后选择下一组，日志追加保存。实验不修改正常识别。"}
  root.addView(ScrollView(this).apply{addView(status)},LinearLayout.LayoutParams(-1,0,1f))
  setContentView(root)
 }
 override fun onActivityResult(req:Int,res:Int,data:Intent?){
  super.onActivityResult(req,res,data)
  if(res!=RESULT_OK)return
  val uri=data?.data?:return
  if(req==42){try{contentResolver.openOutputStream(uri)?.use{out->report.inputStream().use{it.copyTo(out)};if(queueTrace.isFile){out.write("\nQUEUE_TRACE_BEGIN\n".toByteArray());queueTrace.inputStream().use{it.copyTo(out)};out.write("\nQUEUE_TRACE_END\n".toByteArray())}}?:error("无法打开导出文件");Toast.makeText(this,"已导出",Toast.LENGTH_SHORT).show()}catch(t:Exception){status.text=t.toString()};return}
  if(req!=41||!running.compareAndSet(false,true))return
  val mode=experiment.selectedItemPosition.coerceIn(0,modes.lastIndex)
  getPreferences(MODE_PRIVATE).edit().putInt("mode",mode).apply()
  cancelled.set(false);start.isEnabled=false;experiment.isEnabled=false;cancel.isEnabled=true;export.isEnabled=false;status.text="正在读取 ZIP"
  worker.execute{
   val dir=File(cacheDir,"replay-"+SystemClock.elapsedRealtimeNanos()).apply{mkdirs()}
   var fatalIO=false
   try{
    val marker="mode="+mode+" label="+modes[mode]+" pid="+android.os.Process.myPid()+" start_ns="+SystemClock.elapsedRealtimeNanos()
    report.appendText("\nREPLAY_BEGIN version=0.2.18 precision=NONE_LOW cpu_threads=6 isolated_process=1 sequential_cpu_gpu=1 pre_read_finish=1 transfer_guard=1 gemm_state_experiment=1 segments=0 "+marker+"\n")
    queueTrace.appendText("\nTRIAL_QUEUE_BEGIN "+marker+"\n")
    val zip=File(dir,"archive.zip")
    contentResolver.openInputStream(uri)?.use{src->zip.outputStream().use{dst->
     val b=ByteArray(65536);var total=0L
     while(true){check(!cancelled.get()){"cancelled"};val n=src.read(b);if(n<0)break;total+=n;require(total<=1100L*1024*1024){"ZIP exceeds 1100 MiB"};dst.write(b,0,n)}
    }}?:error("无法读取 ZIP")
    replay(zip,dir,mode)
    line("REPLAY_END completed=1")
   }catch(t:Throwable){fatalIO=t.toString().contains("GPU_FATAL_IO");line("REPLAY_END completed=0 error="+t);if(fatalIO)line("REPLAY_FATAL_IO controlled_process_exit=1 output_rejected=1 poisoned_session_not_destroyed=1")}
   finally{
    dir.deleteRecursively();running.set(false)
    line("TRIAL_PROCESS_EXIT reason=independent_process_per_trial fatal="+fatalIO)
    android.os.Process.killProcess(android.os.Process.myPid())
   }
  }
 }
 private fun line(s:String){
  report.appendText(s+"\n")
  if(s.startsWith("REPLAY_")||s.startsWith("TARGET")||s.startsWith("CYCLE")||s.startsWith("CPU_")||s.startsWith("FRESH"))runOnUiThread{if(!isDestroyed)status.text=s.take(1200)+"\n结果已逐条写入文件。"}
 }
 private fun readBound(z:ZipFile,name:String,limit:Int):ByteArray{
  val e=z.getEntry(name)?:error("missing "+name)
  require(!e.isDirectory&&e.size in 0L..limit.toLong()){"entry size "+name}
  return z.getInputStream(e).use{src->
   val dst=java.io.ByteArrayOutputStream();val b=ByteArray(65536)
   while(true){val n=src.read(b);if(n<0)break;require(dst.size().toLong()+n<=limit.toLong());dst.write(b,0,n)}
   dst.toByteArray().also{require(it.size.toLong()==e.size)}
  }
 }
 private fun json(z:ZipFile,name:String)=JSONObject(String(readBound(z,name,65536),Charsets.UTF_8))
 private fun hash(raw:ByteArray)=ExperimentHistory.sampleHash(raw.inputStream())
 private fun load(z:ZipFile,b:Batch):FloatBuffer{
  val n=b.shape.fold(1L){a,v->a*v}
  val raw=readBound(z,b.key+"_input.f32",(n*4).toInt())
  require(raw.size.toLong()==n*4&&hash(raw)==b.sha){"input SHA/length mismatch "+b.key}
  val src=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
  val dst=ByteBuffer.allocateDirect(raw.size).order(ByteOrder.nativeOrder()).asFloatBuffer()
  while(src.hasRemaining()){val v=src.get();require(v.isFinite()&&v>=-1.001f&&v<=1.001f){"bad input float"};dst.put(v)}
  dst.rewind();return dst
 }
 private fun compact(raw:FloatArray,rows:Int,steps:Int):Compact{
  require(rows>0&&steps>0&&raw.size.toLong()==rows.toLong()*steps*2)
  var invalid=0;var blanks=0
  val ids=IntArray(rows*steps){i->
   val x=raw[i*2];val score=raw[i*2+1]
   if(!x.isFinite()||x<0f||x>=6625f||x!=x.toInt().toFloat()||!score.isFinite()){invalid++;-1}
   else{x.toInt().also{if(it==0)blanks++}}
  }
  return Compact(ids,steps,rows,invalid,blanks)
 }
 private fun archived(z:ZipFile,b:Batch):Compact?{
  if(z.getEntry(b.key+"_output.json")==null||z.getEntry(b.key+"_output.f32")==null)return null
  val m=json(z,b.key+"_output.json");val s=m.getJSONArray("shape")
  require(m.getString("dtype")=="float32_le"&&s.length()==3&&s.getInt(0).toLong()==b.shape[0]&&s.getInt(2)==2)
  val raw=readBound(z,b.key+"_output.f32",1024*1024)
  require(hash(raw)==m.getString("sha256")&&raw.size%4==0)
  val buf=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
  val v=FloatArray(buf.remaining());buf.get(v)
  return compact(v,s.getInt(0),s.getInt(1))
 }
 private fun texts(c:Compact,chars:List<String>):List<String> = List(c.rows){row->
  val s=StringBuilder();var last=-1
  for(t in 0 until c.steps){val x=c.ids[row*c.steps+t];if(x!=0&&x!=last)s.append(chars.getOrNull(x)?:"<INVALID>");last=x}
  s.toString()
 }
 private fun desc(c:Compact,chars:List<String>):String="rows="+c.rows+" steps="+c.steps+" invalid="+c.invalid+" blank="+c.blanks+" nonblank="+(c.ids.size-c.blanks-c.invalid)+" texts="+JSONArray(texts(c,chars)).toString()
 private fun compare(a:Compact,b:Compact,chars:List<String>):String{
  val equal=a.rows==b.rows&&a.steps==b.steps&&a.ids.contentEquals(b.ids)
  val matches=if(a.rows==b.rows&&a.steps==b.steps)a.ids.indices.count{a.ids[it]==b.ids[it]}else -1
  return "ids_equal="+equal+" matched_steps="+matches+"/"+b.ids.size+" text_equal="+(texts(a,chars)==texts(b,chars))
 }
 private fun replay(zip:File,dir:File,mode:Int){
  ZipFile(zip).use{z->
   val batches=mutableListOf<Batch>()
   val entries=z.entries()
   val pattern=Regex("^runs/[^/]+/gpu_batch_[0-9]+_([0-9]+)_input\\.json$")
   var scanned=0
   while(entries.hasMoreElements()){
    check(!cancelled.get()){"cancelled"};val e=entries.nextElement();require(++scanned<=100000){"too many ZIP entries"}
    val match=pattern.matchEntire(e.name)?:continue
    val key=e.name.removeSuffix("_input.json")
    try{
     val j=json(z,e.name);val s=j.getJSONArray("shape");require(s.length()==4)
     val shape=LongArray(4){s.getLong(it)}
     require(shape.all{it in 1L..4096L}&&shape[0]<=6&&shape[1]==3L&&shape[2]==48L)
     require(shape.fold(1L){a,v->a*v}<=4L*1024*1024)
     require(j.getString("dtype")=="float32_le"&&j.getString("layout")=="NCHW")
     require(j.getLong("bytes")==shape.fold(4L){a,v->a*v})
     val ids=j.getJSONArray("ids");require(ids.length() in 1..shape[0].toInt())
     batches.add(Batch(key,shape,j.getString("sha256"),IntArray(ids.length()){ids.getInt(it)},match.groupValues[1].toLong()))
    }catch(t:Exception){line("ARCHIVE_SKIP "+key+" "+t)}
   }
   require(batches.isNotEmpty()){"ZIP contains no supported GPU input tensors; TXT alone cannot replay"}
   batches.sortBy{it.stamp}
   line("REPLAY_ARCHIVE inputs="+batches.size+" zip_bytes="+zip.length())
   val suspects=mutableListOf<Pair<Batch,String>>()
   for(b in batches){
    try{val a=archived(z,b);if(a==null)suspects.add(b to "missing_output")else if(a.invalid>0)suspects.add(b to "invalid_output")else if(a.rows>1&&a.blanks==a.ids.size)suspects.add(b to "all_blank")}
    catch(t:Exception){line("ARCHIVE_OUTPUT_SKIP "+b.key+" "+t)}
   }
   val target=suspects.firstOrNull{it.second=="all_blank"}?:suspects.firstOrNull{it.second=="invalid_output"}?:suspects.firstOrNull{it.second=="missing_output"}?:((batches.firstOrNull{it.shape[0]>1}?:batches.first()) to "no_archived_anomaly_control")
   val b=target.first
   val old=archived(z,b)
   val chars=listOf("")+assets.open("chars.txt").bufferedReader(Charsets.UTF_8).use{it.readLines()}+listOf(" ")
   require(chars.size==6625)
   line("TARGET key="+b.key+" reason="+target.second+" shape="+b.shape.contentToString()+" sha256="+b.sha+" archived_suspects="+suspects.size)
   if(old!=null)line("TARGET_ARCHIVED "+desc(old,chars))
   // Exact archived tensor, ORT full CTC output; no crop or padding changes.
   val env=OrtEnvironment.getEnvironment()
   val model=assets.open("rep.onnx").use{it.readBytes()}
   val opts=OrtSession.SessionOptions()
   val cpu=try{opts.setIntraOpNumThreads(6);env.createSession(model,opts)}finally{opts.close()}
   fun cpuReference(session:OrtSession,inputData:FloatBuffer,shape:LongArray):Compact =
    OnnxTensor.createTensor(env,inputData,shape).use{input->
     session.run(mapOf(session.inputNames.single() to input)).use{result->
      val t=result[0] as OnnxTensor;val s=t.info.shape
      require(s.size==3&&s[0]==shape[0]&&s[2]==chars.size.toLong())
      val f=t.floatBuffer.apply{rewind()};val rows=s[0].toInt();val steps=s[1].toInt()
      var blanks=0
      val ids=IntArray(rows*steps){
       var best=0;var value=-Float.MAX_VALUE
       repeat(chars.size){i->val v=f.get();require(v.isFinite());if(v>value){best=i;value=v}}
       if(best==0)blanks++;best
      }
      Compact(ids,steps,rows,0,blanks)
     }
    }
   // Exact A/B from the captured reproducible sequence. No other archive may silently substitute.
   val prior=batches.filter{it.stamp<b.stamp}.takeLast(20)
   val failure=prior.firstOrNull()?:error("missing first archived prefix")
   require(b.sha=="426211590e48b47a883789c508a73566fa87a043f32933218748b7cda8e55629"&&b.shape.contentEquals(longArrayOf(6,3,48,329))){"use original Diagnostics (10).zip"}
   require(failure.key=="runs/2fb86170-3c71-4f4d-aaca-556ff56a5883/gpu_batch_0_212078068878399"&&failure.shape.contentEquals(longArrayOf(1,3,48,320))){"missing exact failing prefix B"}
   val aData=load(z,b);val bData=load(z,failure)
   val refs=cpu.use{session->
    cpuReference(session,aData.duplicate().apply{rewind()},b.shape) to cpuReference(session,bData.duplicate().apply{rewind()},failure.shape)
   }
   val refA=refs.first;val refB=refs.second
   val nativeMode=mode+7
   val cycles=when(mode){0->1;5->10;else->3}
   line("CPU_REFERENCE_A "+desc(refA,chars))
   line("CPU_REFERENCE_B "+desc(refB,chars))
   line("TRIAL_PLAN mode="+mode+" A_shape="+b.shape.contentToString()+" B_shape="+failure.shape.contentToString()+" B_key="+failure.key+" B_sha="+failure.sha+" resource_policy="+modes[mode]+" native_mode="+nativeMode+" requested_cycles="+cycles+" segments=0 exact_endpoints=1")
   val m=File(dir,"rep.mnn");assets.open("rep-compact.mnn").use{src->m.outputStream().use{src.copyTo(it)}}
   val cache=File(dir,"replay.cache")
   val journal=File(filesDir,"replay-stage-"+android.os.Process.myPid()+"-"+SystemClock.elapsedRealtimeNanos()+".bin")
   fun run(e:NativeMnn,label:String,data:FloatBuffer,shape:LongArray,ref:Compact):Boolean{
    check(!cancelled.get()){"cancelled"}
    line("TRIAL_INFER_BEGIN label="+label+" shape="+shape.contentToString()+" mode="+mode)
    e.replaySegments(0)
    val at=SystemClock.elapsedRealtimeNanos()
    val raw=try{e.infer(data.duplicate().apply{rewind()},shape)}catch(t:Exception){line("TRIAL_GPU_FAILURE label="+label+" "+t);throw t}
    val elapsed=(SystemClock.elapsedRealtimeNanos()-at)/1000000.0
    val s=e.shape();require(s.size==3&&s[0].toLong()==shape[0]&&s[2]==2)
    val c=compact(raw,s[0],s[1])
    line("TRIAL_INFER_END label="+label+" infer_wall_ms="+elapsed+" pss_kb="+android.os.Debug.getPss()+" "+desc(c,chars)+" "+compare(c,ref,chars)+" "+e.details())
    return c.invalid==0&&c.rows==ref.rows&&c.steps==ref.steps&&c.ids.contentEquals(ref.ids)
   }
   var numericalPass=true
   var completed=0
   // Do not reuse a suspect session across trials; numerical errors stop the trial and retire process.
   NativeMnn(m.absolutePath,3,6,cache.absolutePath,GpuTuning.NONE_LOW,journal.absolutePath,nativeMode).use{e->
    line("FRESH_OPEN "+e.details()+" resource_mode="+nativeMode)
    repeat(6){i->if(numericalPass&&!run(e,"A_WARMUP_"+(i+1),aData,b.shape,refA))numericalPass=false}
    if(numericalPass){
     for(cycle in 1..cycles){
      if(!run(e,"B_"+cycle,bData,failure.shape,refB)){numericalPass=false;break}
      if(!run(e,"A_RETURN_"+cycle,aData,b.shape,refA)){numericalPass=false;break}
      completed=cycle
     }
    }
   }
   line("TRIAL_COMPLETE mode="+mode+" round_trips="+completed+" numerical_pass="+numericalPass+" requested_cycles="+cycles)

  }
 }
 override fun onDestroy(){cancelled.set(true);worker.shutdown();super.onDestroy()}
}
