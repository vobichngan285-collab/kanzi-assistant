package com.vobich.bluestar.yoloelab

import java.util.Locale

data class ArbitrationResult(
    val state: String,
    val selected: Detection?,
    val displayLabel: String,
    val ocrText: String,
    val ocrConfidence: Float,
    val promotedFromReserve: Boolean,
    val speechText: String
)

object OcrArbitrator {
    private val aliases = mapOf(
        "coke" to listOf("coke", "coca cola", "coca-cola", "可口可乐"),
        "tabasco sauce" to listOf("tabasco sauce", "tabasco"),
        "cup" to listOf("cup", "杯子"),
        "ruler" to listOf("ruler", "尺子"),
        "laptop" to listOf("laptop", "notebook", "笔记本电脑"),
        "computer" to listOf("computer", "电脑"),
        "crt screen" to listOf("crt screen", "monitor", "显示器"),
        "matchbox" to listOf("matchbox", "火柴盒"),
        "lego" to listOf("lego", "乐高"),
        "domino" to listOf("domino", "多米诺"),
        "hot sauce" to listOf("hot sauce"),
        "chocolate milk" to listOf("chocolate milk", "巧克力牛奶"),
        "root beer" to listOf("root beer"),
        "stationery" to listOf("stationery", "文具"),
        "biology laboratory" to listOf("biology laboratory", "biology lab", "生物实验室")
    )

    private val displayNames = mapOf(
        "coke" to "可乐",
        "tabasco sauce" to "塔巴斯科辣酱",
        "cup" to "杯子",
        "ruler" to "尺子",
        "laptop" to "笔记本电脑",
        "computer" to "电脑",
        "crt screen" to "显示器",
        "matchbox" to "火柴盒",
        "lego" to "乐高积木",
        "domino" to "多米诺骨牌",
        "hot sauce" to "辣酱",
        "chocolate milk" to "巧克力牛奶",
        "root beer" to "根汁汽水",
        "stationery" to "文具",
        "biology laboratory" to "生物实验室"
    )

    fun unavailable(group: DetectionGroup, reason: String): ArbitrationResult {
        val possible = group.classCandidates.take(3)
            .joinToString("、") { displayName(it.name) }
            .ifBlank { "未知物体" }
        return ArbitrationResult(
            state = "OCR_UNAVAILABLE",
            selected = null,
            displayLabel = "",
            ocrText = "",
            ocrConfidence = 0f,
            promotedFromReserve = false,
            speechText = "文字识别模块暂不可用，视觉候选为$possible，暂不确认。"
        )
    }

    fun decide(group: DetectionGroup, evidence: GroupOcrEvidence): ArbitrationResult {
        val rawText = evidence.text
        val reliableLines = evidence.lines.filter { it.confidence >= 0.50f }
        val reliableText = reliableLines.joinToString(" ") { it.text }
        val normalizedText = normalize(reliableText)

        val matches = if (normalizedText.isBlank()) emptyList() else
            group.allClassCandidates.mapNotNull { candidate ->
                val candidateAliases = aliases[candidate.name.lowercase(Locale.ROOT)]
                    ?: listOf(candidate.name)
                val matchedAlias = candidateAliases
                    .map(::normalize)
                    .filter { it.length >= 3 && normalizedText.contains(it) }
                    .maxByOrNull { it.length }
                if (matchedAlias == null) null else candidate to matchedAlias.length
            }

        if (matches.size == 1) {
            val selected = matches.single().first
            val rescued = group.classCandidates.none { it.classId == selected.classId }
            val label = displayName(selected.name)
            val speech = "识别到$label，标签文字为${reliableText.trim()}。"
            return ArbitrationResult(
                "OCR_CONFIRMED", selected, label, rawText, evidence.meanConfidence, rescued, speech
            )
        }

        val top = group.classCandidates.take(3)
        val possible = top.joinToString("、") { displayName(it.name) }.ifBlank { "未知物体" }
        val state: String
        val speech: String
        when {
            matches.size > 1 -> {
                state = "OCR_AMBIGUOUS"
                speech = "文字证据对应多个可能类别：$possible，暂时无法确认。"
            }
            rawText.isNotBlank() && reliableLines.isEmpty() -> {
                state = "OCR_WEAK"
                speech = "读到文字$rawText，但文字识别置信度不足；视觉候选为$possible，暂时无法确认。"
            }
            rawText.isNotBlank() -> {
                state = "OCR_UNMATCHED"
                speech = "读到文字$rawText，但它与视觉候选没有明确匹配；可能是$possible，暂时无法确认。"
            }
            else -> {
                state = "NO_TEXT"
                speech = "发现疑似$possible，但没有读到可用于确认的文字。"
            }
        }
        return ArbitrationResult(
            state = state,
            selected = null,
            displayLabel = "",
            ocrText = rawText,
            ocrConfidence = evidence.meanConfidence,
            promotedFromReserve = false,
            speechText = speech
        )
    }

    fun displayName(name: String): String =
        displayNames[name.lowercase(Locale.ROOT)] ?: name

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"), "")
}
