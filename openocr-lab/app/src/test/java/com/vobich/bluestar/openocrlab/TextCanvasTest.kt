package com.vobich.bluestar.openocrlab
import org.junit.Test
import org.junit.Assert.*
class TextCanvasTest{
 @Test fun columnsPreservePrice(){
  val c=listOf(TextCanvas.Cell(0f,0f,80f,20f,"推拿"),TextCanvas.Cell(150f,0f,200f,20f,"一小时"),TextCanvas.Cell(300f,0f,350f,20f,"90元"),TextCanvas.Cell(150f,30f,200f,50f,"半小时"),TextCanvas.Cell(300f,30f,350f,50f,"50元"))
  val r=TextCanvas.render(c.reversed())
  assertTrue(r.text.lines().any{it.contains("一小时")&&it.contains("90元")})
  assertTrue(r.text.lines().any{it.contains("半小时")&&it.contains("50元")})
  assertEquals(0,r.collisions)
 }
 @Test fun collisionNeverDropsText(){
  val a=TextCanvas.Cell(0f,0f,10f,10f,"甲乙丙")
  val r=TextCanvas.render(listOf(a,a.copy(text="90元")))
  assertTrue(r.text.contains("甲乙丙"));assertTrue(r.text.contains("90元"));assertEquals(1,r.collisions)
 }
 @Test fun empty(){assertEquals("",TextCanvas.render(emptyList()).text)}
}
