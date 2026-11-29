package com.vobich.bluestar.openocrlab

/** Fast-mode only. Adapted from the archived FrameQuality and FrameChangeGate.
 * Sample camera Y directly: no full-frame copy, bitmap, or inference for rejected frames.
 * One clear, changed frame is enough; static scenes get a safety refresh, not a global delay.
 */
internal class FastReadGate {
 private var anchor:IntArray?=null
 private var width=0
 private var height=0
 private var lastAccepted=0L
 private var lastSample:Long?=null
 fun reset(){anchor=null;width=0;height=0;lastAccepted=0;lastSample=null}
 fun accept(w:Int,h:Int,at:Long,level:Int,force:Boolean=false,luma:(Int,Int)->Int):Boolean{
  if(w<4||h<4)return false
  val prev=lastSample
  if(!force&&prev!=null&&at-prev<90L)return false
  lastSample=at
  val dx=maxOf(2,w/64);val dy=maxOf(2,h/40)
  var sum=0L;var edges=0L;var count=0
  for(y in 1 until h-dy step dy)for(x in 1 until w-dx step dx){
   val v=luma(x,y);sum+=v
   edges+=kotlin.math.abs(v-luma(x+dx,y))+kotlin.math.abs(v-luma(x,y+dy));count++
  }
  if(count==0)return false
  val threshold=listOf(3.0,5.0,7.0,9.0,11.0)[level.coerceIn(0,4)]
  if(edges/(2.0*count)<threshold)return false
  val current=IntArray(30*18){i->luma((i%30)*(w-1)/29,(i/30)*(h-1)/17)}
  val old=anchor
  if(!force&&old!=null&&width==w&&height==h){
   var substantial=0;var total=0L
   for(i in current.indices){val d=kotlin.math.abs(current[i]-old[i]);total+=d;if(d>=20)substantial++}
   val mean=total.toDouble()/current.size
   val changed=mean>=8.0||(substantial.toDouble()/current.size>=0.045&&mean>=2.5)
   if(!changed&&at-lastAccepted<2800L)return false
  }
  anchor=current;width=w;height=h;lastAccepted=at
  return true
 }
}
