package com.vobich.bluestar.openocrlab

import kotlin.math.*

/** Text-only postprocessing. Never alters detector boxes, recognizer crops,
 * recognition order used by offline speech, or recognized characters. */
internal object LocalTextLayout {
 data class Cell(val text:String,val l:Float,val t:Float,val r:Float,val b:Float){
  val h get()=(b-t).coerceAtLeast(1f)
  val cy get()=(t+b)/2
 }
 data class Result(val text:String,val policy:String,val cells:Int)
 private fun median(v:List<Float>)=v.sorted()[v.size/2]
 private data class Line(val cells:MutableList<Cell>){
  val cy get()=median(cells.map{it.cy})
  val h get()=median(cells.map{it.h})
  val top get()=cells.minOf{it.t}
  val bottom get()=cells.maxOf{it.b}
 }
 private fun lines(cells:List<Cell>):List<Line>{
  val rows=mutableListOf<Line>()
  for(c in cells.sortedWith(compareBy<Cell>{it.cy}.thenBy{it.l})){
   val line=rows.filter{abs(c.cy-it.cy)<=min(c.h,it.h)*.50f&&min(c.b,it.bottom)>max(c.t,it.top)}.minByOrNull{abs(c.cy-it.cy)}
   if(line==null)rows.add(Line(mutableListOf(c)))else line.cells.add(c)
  }
  return rows.sortedBy{it.cy}
 }
 private fun render(cells:List<Cell>,h:Float):String{
  val rows=lines(cells);val out=StringBuilder();var previous:Line?=null
  for(row in rows){
   val prev=previous
   if(prev!=null)out.append(if(row.top-prev.bottom>h*1.2f)"\n\n" else "\n")
   out.append(row.cells.sortedBy{it.l}.joinToString(" "){it.text})
   previous=row
  }
  return out.toString()
 }
 fun organize(input:List<Cell>,pageWidth:Int):Result{
  val cells=input.filter{it.text.isNotBlank()}
  if(cells.isEmpty())return Result("","empty",0)
  // Invalid geometry should not silently discard recognized text.
  if(cells.any{!it.l.isFinite()||!it.r.isFinite()||!it.t.isFinite()||!it.b.isFinite()||it.r<=it.l||it.b<=it.t})
   return Result(cells.joinToString("\n"){it.text},"original_order_invalid_geometry",cells.size)
  val h=median(cells.map{it.h})
  // Only split clear long-text columns. Keep menus, short labels and prices in rows.
  // Try vertical gutters between cell edges; spanning headers/footers are allowed,
  // but a spanning box within the common column body rejects the split.
  data class Split(val x:Float,val gap:Float,val left:List<Cell>,val right:List<Cell>,val top:List<Cell>,val bottom:List<Cell>)
  val edges=cells.flatMap{listOf(it.l,it.r)}.distinct().sorted()
  val cuts=edges.zipWithNext().map{(a,b)->(a+b)/2}.filter{it>pageWidth*.20f&&it<pageWidth*.80f}
  var best:Split?=null
  for(x in cuts){
   val left=cells.filter{it.r<=x};val right=cells.filter{it.l>=x}
   if(left.size<3||right.size<3)continue
   if(left.count{it.text.length>=12}<3||right.count{it.text.length>=12}<3)continue
   val gap=right.minOf{it.l}-left.maxOf{it.r}
   if(gap<max(h*1.8f,pageWidth*.045f))continue
   val top=max(left.minOf{it.t},right.minOf{it.t});val bottom=min(left.maxOf{it.b},right.maxOf{it.b})
   if(bottom-top<h*3)continue
   val spanning=cells.filter{it.l<x&&it.r>x}
   if(spanning.any{it.t<bottom&&it.b>top})continue
   val headers=spanning.filter{it.b<=top};val footers=spanning.filter{it.t>=bottom}
   if(headers.size+footers.size+left.size+right.size!=cells.size)continue
   if(best==null||gap>best!!.gap)best=Split(x,gap,left,right,headers,footers)
  }
  val split=best
  val text=if(split==null)render(cells,h)else listOf(split.top,split.left,split.right,split.bottom).filter{it.isNotEmpty()}.joinToString("\n\n"){render(it,h)}
  return Result(text,if(split==null)"rows"else "conservative_two_columns",cells.size)
 }
}
