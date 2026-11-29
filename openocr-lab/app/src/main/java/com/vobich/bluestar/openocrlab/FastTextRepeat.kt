package com.vobich.bluestar.openocrlab

/** Archived RealtimeSpeechGuard overlap strategy, with the current numeric-change protection. */
internal object FastTextRepeat {
 private val numbers=Regex("[\\p{Sc}]?\\d+(?:[.,．，]\\d+)*%?")
 private val hanDigits="零〇一二三四五六七八九十百千万亿两"
 private fun num(s:String)=numbers.findAll(s).map{it.value}.toList()
 private fun norm(s:String)=s.lowercase(java.util.Locale.ROOT).filterNot{it.isWhitespace()}
 fun same(a:String,b:String):Boolean{
  val x=norm(a);val y=norm(b)
  if(x.isEmpty()||y.isEmpty())return false
  if(x==y)return true
  if(num(x)!=num(y)||x.filter{it in hanDigits}!=y.filter{it in hanDigits})return false
  if(AutoTextRepeat.same(x,y))return true
  val shorter=minOf(x.length,y.length)
  if(shorter<3)return false
  if(x.contains(y)||y.contains(x))return true
  if(shorter<5)return false
  val shingles=HashMap<String,Int>()
  for(i in 0..x.length-3){val s=x.substring(i,i+3);shingles[s]=(shingles[s]?:0)+1}
  var shared=0
  for(i in 0..y.length-3){val s=y.substring(i,i+3);val n=shingles[s]?:0;if(n>0){shared++;shingles[s]=n-1}}
  val total=shorter-2
  if(shared>=3&&shared>=kotlin.math.ceil(total*.60).toInt())return true
  if(shorter<24||shared<10||shared<kotlin.math.ceil(total*.43).toInt())return false
  val anchors=(0..x.length-8).mapTo(HashSet()){x.substring(it,it+8)}
  return (0..y.length-8).any{y.substring(it,it+8) in anchors}
 }
}
