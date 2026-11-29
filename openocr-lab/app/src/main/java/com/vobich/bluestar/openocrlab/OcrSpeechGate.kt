package com.vobich.bluestar.openocrlab

/** Hold repeated automatic pages until a genuine text change is observed.
 * Once a difference is found, replay the held prefix and stream subsequent rows. */
internal class OcrSpeechGate(auto:Boolean,previous:String,bypass:Boolean){
 private val previousCompact=previous.filterNot{it.isWhitespace()}
 private val held=StringBuilder()
 var released:Boolean = !auto||bypass||previousCompact.isBlank()
  private set
 fun accept(segment:String):List<String>{
  if(segment.isBlank())return emptyList()
  if(released)return listOf(segment)
  held.append(segment).append('\n')
  val current=held.toString().filterNot{it.isWhitespace()}
  if(!previousCompact.startsWith(current)){
   released=true
   val value=held.toString();held.setLength(0)
   return listOf(value)
  }
  return emptyList()
 }
 fun finish(finalText:String,duplicate:Boolean):List<String>{
  if(released)return emptyList()
  released=true;held.setLength(0)
  return if(duplicate||finalText.isBlank())emptyList()else listOf(finalText)
 }
}
