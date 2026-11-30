package com.vobich.bluestar.openocrlab

import kotlin.math.*

/** Geometry-only rasterization of OCR boxes into a sparse monospace text canvas.
 * No semantic reading order, no text corrections, no new neural network. */
internal object TextCanvas {
 data class Cell(val left:Float,val top:Float,val right:Float,val bottom:Float,val text:String)
 data class Rendered(val text:String,val rows:Int,val columns:Int,val collisions:Int,val xStep:Double,val yStep:Double)
 private fun glyphWidth(cp:Int):Int=if(cp in 0x1100..0x115f||cp in 0x2e80..0xa4cf||cp in 0xac00..0xd7a3||cp in 0xf900..0xfaff||cp in 0xfe10..0xfe6f||cp in 0xff01..0xff60||cp in 0xffe0..0xffe6||cp>=0x20000)2 else 1
 private fun width(s:String):Int=s.codePoints().toArray().sumOf{glyphWidth(it)}.coerceAtLeast(1)
 private fun clean(s:String)=s.replace('\n',' ').replace('\r',' ').replace('\t',' ')
 private fun quantile(x:List<Double>,q:Double):Double{val a=x.sorted();return a[((a.size-1)*q).roundToInt()]}
 private data class Item(val col:Int,val text:String,val end:Int)
 fun render(input:List<Cell>):Rendered{
  if(input.isEmpty())return Rendered("",0,0,0,0.0,0.0)
  require(input.all{it.left.isFinite()&&it.top.isFinite()&&it.right.isFinite()&&it.bottom.isFinite()&&it.right>=it.left&&it.bottom>=it.top})
  val x0=input.minOf{it.left}.toDouble();val y0=input.minOf{(it.top.toDouble()+it.bottom)/2}
  val spanX=input.maxOf{it.right}.toDouble()-x0
  val spanY=input.maxOf{(it.top.toDouble()+it.bottom)/2}-y0
  // A display cell is half a typical CJK character. Smaller pitch quantile
  // preserves gaps; cap geometry grid, never truncate any recognized text.
  val pitch=input.map{((it.right-it.left).toDouble()/width(clean(it.text))).coerceAtLeast(1.0)}
  val heights=input.map{(it.bottom-it.top).toDouble().coerceAtLeast(1.0)}
  val dx=max(max(1.0,quantile(pitch,.25)),spanX/240.0)
  val dy=max(max(1.0,quantile(heights,.5)*.8),spanY/200.0)
  val bands=sortedMapOf<Int,MutableList<Item>>()
  for(c in input){
   val col=((c.left-x0)/dx).roundToInt().coerceAtLeast(0)
   val row=(((c.top.toDouble()+c.bottom)/2-y0)/dy).roundToInt().coerceAtLeast(0)
   val t=clean(c.text);bands.getOrPut(row){mutableListOf()}.add(Item(col,t,col+width(t)))
  }
  val out=mutableListOf<String>();var collisions=0;var prev=-1;var columns=0
  for((row,items) in bands){
   repeat((row-prev-1).coerceAtLeast(0)){out.add("")}
   val lanes=mutableListOf<StringBuilder>();val ends=mutableListOf<Int>()
   for(it in items.sortedBy{it.col}){
    var j=ends.indexOfFirst{end->end+1<=it.col}
    if(j<0){j=lanes.size;if(j>0)collisions++;lanes.add(StringBuilder());ends.add(0)}
    val sb=lanes[j];repeat((it.col-ends[j]).coerceAtLeast(0)){sb.append(' ')}
    sb.append(it.text);ends[j]=it.end;columns=max(columns,it.end)
   }
   lanes.forEach{out.add(it.toString())};prev=row
  }
  return Rendered(out.joinToString("\n"),out.size,columns,collisions,dx,dy)
 }
}
