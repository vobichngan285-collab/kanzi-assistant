package com.vobich.bluestar.openocrlab

import org.junit.Assert.*
import org.junit.Test

class OcrSpeechGateTest {
 @Test fun manualRowsReleaseImmediately(){
  val gate=OcrSpeechGate(false,"",false)
  assertEquals(listOf("第一行"),gate.accept("第一行"))
 }
 @Test fun repeatedAutomaticPageIsHeldAndDiscardable(){
  val gate=OcrSpeechGate(true,"第一行\n第二行\n价格99元",false)
  assertTrue(gate.accept("第一行").isEmpty())
  assertTrue(gate.accept("第二行").isEmpty())
  assertTrue(gate.accept("价格99元").isEmpty())
  assertTrue(gate.finish("第一行\n第二行\n价格99元",true).isEmpty())
 }
 @Test fun changedLatePriceReleasesWholeHeldPage(){
  val gate=OcrSpeechGate(true,"第一行\n第二行\n价格99元",false)
  assertTrue(gate.accept("第一行").isEmpty())
  assertTrue(gate.accept("第二行").isEmpty())
  assertEquals(listOf("第一行\n第二行\n价格98元\n"),gate.accept("价格98元"))
  assertEquals(listOf("第四行"),gate.accept("第四行"))
 }
 @Test fun bypassStreamsImmediately(){
  val gate=OcrSpeechGate(true,"完全相同",true)
  assertEquals(listOf("完全相同"),gate.accept("完全相同"))
 }
 @Test fun shorterChangedPageFlushesAtEnd(){
  val gate=OcrSpeechGate(true,"第一行\n第二行",false)
  assertTrue(gate.accept("第一行").isEmpty())
  assertEquals(listOf("第一行"),gate.finish("第一行",false))
 }
 @Test fun duplicateCanBeDiscardedAtFinish(){
  val gate=OcrSpeechGate(true,"页面内容",false)
  assertTrue(gate.accept("页面内容").isEmpty())
  assertTrue(gate.finish("页面内容",true).isEmpty())
 }
}
