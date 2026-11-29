package com.vobich.bluestar.openocrlab
import org.junit.Test
import org.junit.Assert.*
class AutoSpeechPartsTest{
 @Test fun separatesRowsAndKeepsOrder(){
  assertEquals(listOf("第一行","第二行","第三行"),AutoSpeechParts.split("第一行\n第二行\n\n第三行",4000))
 }
 @Test fun boundsLongRowWithoutDroppingText(){
  val input="甲乙丙丁".repeat(100)
  val chunks=AutoSpeechParts.split(input,4000)
  assertTrue(chunks.all{it.length<=120})
  assertEquals(input,chunks.joinToString(""))
 }
 @Test fun preservesEngineLimitAndSurrogatePairs(){
  val input="甲😀乙丙"
  val chunks=AutoSpeechParts.split(input,2)
  assertEquals(input,chunks.joinToString(""))
  assertTrue(chunks.all{it.length<=2})
 }
 @Test fun blankIsSilent(){assertTrue(AutoSpeechParts.split(" \n\t",4000).isEmpty())}
}
