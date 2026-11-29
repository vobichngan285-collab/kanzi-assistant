package com.vobich.bluestar.openocrlab
import org.junit.Test
import org.junit.Assert.*
import java.io.ByteArrayOutputStream
class TombstoneSummaryTest {
 private fun v(x:Long):ByteArray{var n=x;val out=ByteArrayOutputStream();while(n ushr 7!=0L){out.write(((n and 127) or 128).toInt());n=n ushr 7};out.write(n.toInt());return out.toByteArray()}
 private fun n(id:Int,x:Long)=v((id*8).toLong())+v(x)
 private fun b(id:Int,x:ByteArray)=v((id*8+2).toLong())+v(x.size.toLong())+x
 private fun s(id:Int,x:String)=b(id,x.toByteArray())
 @Test fun crashThreadAndFrame(){
  val frame=n(1,0x1234)+s(4,"run")+s(6,"libMNN.so")+s(8,"abc")
  val thread=n(1,8)+s(2,"OpenOCR-OpenCL")+b(4,frame)
  val raw=n(5,7)+n(6,8)+s(9,"pkg:gpu_worker")+b(10,n(1,11)+s(2,"SIGSEGV")+n(8,1)+n(9,0xdead))+b(16,n(1,8)+b(2,thread))+s(101,"ignored")
  val result=TombstoneSummary.parse(raw)
  assertEquals(7,result.pid);assertEquals(8,result.tid);assertTrue(result.text.contains("rel_pc=0x1234"));assertTrue(result.text.contains("fault_address=0xdead"));assertTrue(result.text.contains("build_id=abc"))
 }
 @Test(expected=IllegalArgumentException::class) fun truncated(){TombstoneSummary.parse(byteArrayOf(42,127))}
}
