package com.vobich.bluestar.openocrlab
import org.junit.Test
import org.junit.Assert.*
class FastTextRepeatTest {
 private val page="今天我们走进一座历史悠久的城市，沿着街道来到博物馆。这里收藏了大量珍贵文物，每一件文物背后都有值得探索的故事。参观结束以后我们还去了附近的书店，看到很多介绍传统文化的书籍。"
 @Test fun longPassageWithNoisyDigitsDoesNotRestart(){
  val a=page+"门票20元，开放时间9点。"
  val b=page.replace("城市","城巿").replace("书店","书占")+"门票28元，开放时间8点。"
  assertTrue(FastTextRepeat.same(a,b))
 }
 @Test fun partialPageAndPunctuation(){
  assertTrue(FastTextRepeat.same(page,page.substring(15,55)))
  assertTrue(FastTextRepeat.same("欢迎来到图书馆。","欢迎来到 图书馆！"))
 }
 @Test fun shortNumericChangeStillReads(){
  assertFalse(FastTextRepeat.same("本店特价牛奶19.9元","本店特价牛奶29.9元",30))
  assertFalse(FastTextRepeat.same("温度二十度","温度三十度",30))
  assertFalse(FastTextRepeat.same("商品价格19.9元","商品价格199元",30))
 }
 @Test fun thresholdActuallyControlsDecision(){
  val a="甲乙丙丁戊己庚辛壬癸"
  val b="甲乙丙丁戊己庚辛子丑"
  val low=FastTextRepeat.decide(a,b,65)
  assertEquals(77,low.percent)
  assertTrue(low.repeat)
  assertFalse(FastTextRepeat.same(a,b,85))
 }
 @Test fun unrelatedWordsAndPagesAreNew(){
  assertFalse(FastTextRepeat.same("简爱","红楼"))
  assertFalse(FastTextRepeat.same(page,"新鲜水果蔬菜今日供应"))
 }
 @Test fun exactAndEmpty(){
  assertTrue(FastTextRepeat.same(page,page,100))
  assertFalse(FastTextRepeat.same(page,""))
 }
}
