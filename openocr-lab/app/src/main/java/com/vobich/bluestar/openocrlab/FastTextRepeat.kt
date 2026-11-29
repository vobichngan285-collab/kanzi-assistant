package com.vobich.bluestar.openocrlab

import java.text.Normalizer
import java.util.Locale

/** Fast reading only. Multiset bigram overlap relative to the shorter text.
 * OCR noise, dropped rows and punctuation do not restart long passages.
 * For short labels, preserve actual changes in numbers/prices.
 */
internal object FastTextRepeat {
 const val DEFAULT_PERCENT=65
 private val numbers=Regex("[\\p{Sc}]?[+-]?\\d+(?:[.,]\\d+)*%?")
 private val hanDigits="零〇一二三四五六七八九十百千万亿两"
 data class Decision(val repeat:Boolean,val percent:Int,val reason:String)
 private fun canonical(s:String)=Normalizer.normalize(s,Normalizer.Form.NFKC).lowercase(Locale.ROOT)
 private fun norm(s:String)=s.filter{it.isLetterOrDigit()}
 private fun num(s:String)=numbers.findAll(s).map{it.value}.toList()
 fun same(a:String,b:String,threshold:Int=DEFAULT_PERCENT)=decide(a,b,threshold).repeat
 fun decide(a:String,b:String,threshold:Int=DEFAULT_PERCENT):Decision{
  val aa=canonical(a);val bb=canonical(b)
  val x=norm(aa);val y=norm(bb)
  if(x.isEmpty()||y.isEmpty())return Decision(false,0,"empty")
  val shorter=minOf(x.length,y.length)
  val longer=maxOf(x.length,y.length)
  // Scope numeric override to short labels, not hundreds of characters of OCR.
  // A missing/noisy number in a long passage must not force a full restart.
  if(longer<=60&&(num(aa)!=num(bb)||aa.filter{it in hanDigits}!=bb.filter{it in hanDigits}))
   return Decision(false,0,"short_numeric_change")
  if(x==y)return Decision(true,100,"exact")
  // Do not conflate different short words, room numbers or signs.
  if(shorter<3)return Decision(false,0,"short_different")
  if(x.contains(y)||y.contains(x))return Decision(true,100,"contained")
  val counts=HashMap<String,Int>()
  for(i in 0 until x.length-1){
   val key=x.substring(i,i+2);counts[key]=(counts[key]?:0)+1
  }
  var shared=0
  for(i in 0 until y.length-1){
   val key=y.substring(i,i+2);val n=counts[key]?:0
   if(n>0){shared++;counts[key]=n-1}
  }
  val score=shared*100L/(shorter-1)
  return Decision(score>=threshold.coerceIn(30,100),score.toInt(),"overlap")
 }
}
