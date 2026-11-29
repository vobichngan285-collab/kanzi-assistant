package com.vobich.bluestar.openocrlab
import org.junit.Assert.*
import org.junit.Test
class LocalTextLayoutTest{
 private fun c(s:String,x:Int,y:Int,w:Int=100)=LocalTextLayout.Cell(s,x.toFloat(),y.toFloat(),(x+w).toFloat(),(y+20).toFloat())
 @Test fun menuKeepsPricesOnTheirRows(){
  val a=listOf(c("12元",300,60),c("鸡蛋面",10,60),c("15元",300,10),c("牛肉面",10,10))
  assertEquals("牛肉面 15元\n\n鸡蛋面 12元",LocalTextLayout.organize(a,500).text)
 }
 @Test fun columnsStayInReadingOrder(){
  val left=(0..2).map{c("左栏第"+it+"行这是一段完整的文章文字内容",10,it*30,160)}
  val right=(0..2).map{c("右栏第"+it+"行这是一段完整的文章文字内容",300,it*30,160)}
  val r=LocalTextLayout.organize((left+right).reversed(),500)
  assertEquals("conservative_two_columns",r.policy)
  assertTrue(r.text.indexOf(left[2].text)<r.text.indexOf(right[0].text))
 }
 @Test fun preserveInvalidGeometry(){
  val x=LocalTextLayout.Cell("￥9.99",1f,1f,0f,0f)
  assertEquals("￥9.99",LocalTextLayout.organize(listOf(x),500).text)
 }
 @Test fun preserveEachTextExactlyOnce(){
  val a=listOf(c("1.1%",10,0),c("￥50",250,0),c("A-B",10,30))
  val r=LocalTextLayout.organize(a,500).text
  for(x in a)assertEquals(1,Regex(Regex.escape(x.text)).findAll(r).count())
 }
}
