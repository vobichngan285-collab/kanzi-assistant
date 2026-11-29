package com.vobich.bluestar.openocrlab

/** Auto speaks complete accepted text in bounded rows, without changing OCR text. */
internal object AutoSpeechParts {
 fun split(text:String,engineLimit:Int):List<String>{
  val limit=minOf(engineLimit,120)
  return text.lineSequence().filter{it.isNotBlank()}.flatMap{SpeechChunks.split(it,limit).asSequence()}.filter{it.isNotBlank()}.toList()
 }
}
