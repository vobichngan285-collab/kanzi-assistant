package com.vobich.bluestar.openocrlab
import org.junit.Test
import org.junit.Assert.*
class FastReadGateTest {
 private fun stripes(x:Int,y:Int)=if((x/4+y/4)%2==0)20 else 230
 @Test fun firstClearAndChangedFrameHaveNoGlobalDelay(){
  val g=FastReadGate()
  assertTrue(g.accept(256,160,0,2,luma=::stripes))
  assertFalse(g.accept(256,160,90,2,luma=::stripes))
  assertTrue(g.accept(256,160,180,2){x,y->250-stripes(x,y)})
 }
 @Test fun staticFrameSafetyRefresh(){
  val g=FastReadGate()
  assertTrue(g.accept(256,160,0,2,luma=::stripes))
  assertFalse(g.accept(256,160,2700,2,luma=::stripes))
  assertTrue(g.accept(256,160,2800,2,luma=::stripes))
 }
 @Test fun blurredFramesDoNotTriggerAndFirstClearDoes(){
  val g=FastReadGate()
  assertFalse(g.accept(256,160,0,0){_,_->100})
  assertTrue(g.accept(256,160,90,4,luma=::stripes))
 }
 @Test fun forceStillRequiresClarity(){
  val g=FastReadGate()
  assertTrue(g.accept(256,160,0,0,luma=::stripes))
  assertTrue(g.accept(256,160,1,0,true,::stripes))
  assertFalse(g.accept(256,160,2,0,true){_,_->100})
 }
 @Test fun clarityLevelsAreIncreasing(){
  for(level in 0..4){
   val g=FastReadGate()
   assertEquals(level<=1,g.accept(256,160,0,level){x,y->if((x/4+y/4)%2==0)100 else 106})
  }
 }
 @Test fun repeatKeepsPriceChanges(){
  assertFalse(FastTextRepeat.same("本店特价牛奶19.9元","本店特价牛奶29.9元"))
  assertFalse(FastTextRepeat.same("温度二十度","温度三十度"))
  assertFalse(FastTextRepeat.same("简爱","红楼"))
  assertTrue(FastTextRepeat.same("欢迎阅读唐诗三百首详细注析本","欢迎阅读唐诗三百首详细注释本"))
  assertTrue(FastTextRepeat.same("本店供应新鲜优质牛奶","新鲜优质牛奶"))
 }
}
