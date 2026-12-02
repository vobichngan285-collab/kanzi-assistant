package com.vobich.bluestar.openocrlab

import java.util.Locale

/** Text-only matching for the first Smart Finder baseline; no semantic guessing. */
object TargetSearchPolicy {
    fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).filterNot {
            it.isWhitespace() || it in "，。,.!?！？:：;；、·-_()（）[]【】"
        }

    fun matches(recognizedText: String, target: String): Boolean {
        val needle = normalize(target)
        return needle.isNotEmpty() && normalize(recognizedText).contains(needle)
    }
}
