package com.vobich.bluestar.openocrlab

/** Small bounded reader for the stable AOSP debuggerd/proto/tombstone.proto fields.
 * Unknown fields are skipped. Not a generic protobuf decoder; raw data is retained.
 * Source: https://android.googlesource.com/platform/system/core/+/refs/heads/main/debuggerd/proto/tombstone.proto
 */
internal object TombstoneSummary {
 private data class Field(val id:Int,val wire:Int,val number:Long=0,val from:Int=0,val end:Int=0)
 private class Wire(val bytes:ByteArray,val start:Int=0,val end:Int=bytes.size){
  private var pos=start
  private fun v():Long{
   var value=0L
   for(i in 0..9){
    require(pos<end){"truncated varint"}
    val b=bytes[pos++].toInt() and 255
    require(i!=9||b<=1){"varint overflow"}
    value=value or ((b and 127).toLong() shl (i*7))
    if(b and 128==0)return value
   }
   error("varint overflow")
  }
  private fun advance(n:Int):Int{require(n>=0&&n<=end-pos){"truncated field"};val p=pos;pos+=n;return p}
  fun fields():List<Field>{
   val out=ArrayList<Field>()
   while(pos<end){
    require(out.size<200000){"too many fields"}
    val key=v();require(key>0&&key ushr 3<=536870911L){"invalid key"}
    val id=(key ushr 3).toInt();val wire=(key and 7).toInt()
    require(id>0)
    out.add(when(wire){
     0->Field(id,wire,v())
     1->{val p=advance(8);Field(id,wire,from=p,end=pos)}
     2->{val n=v();require(n in 0..Int.MAX_VALUE.toLong());val p=advance(n.toInt());Field(id,wire,from=p,end=pos)}
     5->{val p=advance(4);Field(id,wire,from=p,end=pos)}
     else->error("unsupported wire type "+wire)
    })
   }
   return out
  }
  fun nested(f:Field):Wire{require(f.wire==2);return Wire(bytes,f.from,f.end)}
  fun string(f:Field):String{require(f.wire==2);return String(bytes,f.from,minOf(f.end-f.from,4096),Charsets.UTF_8).replace('\n',' ').replace('\r',' ')}
 }
 private fun List<Field>.num(id:Int):Long=lastOrNull{it.id==id&&it.wire==0}?.number?:0
 private fun Wire.str(fs:List<Field>,id:Int):String=fs.lastOrNull{it.id==id&&it.wire==2}?.let{string(it)}.orEmpty()
 private fun hex(n:Long)=java.lang.Long.toUnsignedString(n,16)
 data class Result(val pid:Int,val tid:Int,val command:String,val text:String)
 fun parse(bytes:ByteArray):Result{
  val root=Wire(bytes);val f=root.fields();val pid=f.num(5).toInt();val tid=f.num(6).toInt()
  require(pid>0&&tid>0){"missing tombstone pid/tid"}
  val command=root.str(f,9)
  val s=StringBuilder("TOMBSTONE pid=$pid tid=$tid command=$command timestamp="+root.str(f,4)+"\n")
  for(sig in f.filter{it.id==10&&it.wire==2}){val w=root.nested(sig);val sf=w.fields()
   s.append("TOMBSTONE_SIGNAL number="+sf.num(1).toInt()+" name="+w.str(sf,2)+" code="+sf.num(3).toInt()+" code_name="+w.str(sf,4)+" fault_address="+(if(sf.num(8)!=0L)"0x"+hex(sf.num(9)) else "unavailable")+"\n")
  }
  val abort=root.str(f,14);if(abort.isNotEmpty())s.append("TOMBSTONE_ABORT "+abort+"\n")
  for(c in f.filter{it.id==15&&it.wire==2}.take(32)){val w=root.nested(c);s.append("TOMBSTONE_CAUSE "+w.str(w.fields(),1)+"\n")}
  var found=false;var frames=0
  for(entry in f.filter{it.id==16&&it.wire==2}){
   val ew=root.nested(entry);val ef=ew.fields()
   if(ef.num(1).toInt()!=tid)continue
   val value=ef.lastOrNull{it.id==2&&it.wire==2}?:continue
   val tw=ew.nested(value);val tf=tw.fields();found=true
   s.append("TOMBSTONE_THREAD tid=$tid name="+tw.str(tf,2)+"\n")
   for(frame in tf.filter{it.id==4&&it.wire==2}.take(256)){
    val fw=tw.nested(frame);val ff=fw.fields()
    s.append("TOMBSTONE_FRAME #"+frames+" rel_pc=0x"+hex(ff.num(1))+" pc=0x"+hex(ff.num(2))+" file="+fw.str(ff,6)+" function="+fw.str(ff,4)+" function_offset=0x"+hex(ff.num(5))+" map_offset=0x"+hex(ff.num(7))+" build_id="+fw.str(ff,8)+"\n")
    frames++
   }
   break
  }
  s.append("TOMBSTONE_END crashing_thread_found=$found frames=$frames\n")
  return Result(pid,tid,command,s.toString())
 }
}
