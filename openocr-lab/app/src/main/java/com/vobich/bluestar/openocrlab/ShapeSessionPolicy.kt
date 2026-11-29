package com.vobich.bluestar.openocrlab

/** Diagnostic A/B: a fresh interpreter before a change of exact tensor shape.
 * Never pad, reorder, alter precision, or substitute CPU output.
 * Each policy instance belongs to one serialized worker session. */
internal class ShapeSessionPolicy(private val isolate:Boolean) {
 private var previous:LongArray?=null
 fun needsFresh(next:LongArray):Boolean=isolate&&previous?.let{!it.contentEquals(next)}==true
 fun completed(shape:LongArray){previous=shape.copyOf()}
 fun reset(){previous=null}
 fun previousLabel():String=previous?.contentToString()?:"none"
}
