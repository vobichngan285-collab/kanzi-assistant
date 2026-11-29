package com.vobich.bluestar.openocrlab

import org.junit.Assert.*
import org.junit.Test

class LatestTaskTest {
 @Test fun latestOnly(){
  val t=LatestTask();t.resume()
  val a=t.next();val b=t.next()
  assertFalse(t.accepts(a));assertTrue(t.accepts(b))
  val c=t.mode(true);assertTrue(t.automatic);assertFalse(t.accepts(b))
  t.pause();assertFalse(t.accepts(c));t.resume();assertFalse(t.accepts(c))
 }
 @Test fun repeatsProtectNumbers(){
  assertTrue(AutoTextRepeat.same("这是一个非常清楚的商品说明文字","这是一个非常清晰的商品说明文字"))
  assertFalse(AutoTextRepeat.same("这是商品的完整说明价格99元","这是商品的完整说明价格98元"))
  assertFalse(AutoTextRepeat.same("这是商品的完整说明价格九十九元","这是商品的完整说明价格九十八元"))
  assertFalse(AutoTextRepeat.same("",""))
 }
}
