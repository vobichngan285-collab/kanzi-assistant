package com.vobich.bluestar.yoloelab

import java.util.Locale
import kotlin.math.ceil

data class ArbitrationResult(
    val state: String,
    val selected: Detection?,
    val displayLabel: String,
    val ocrText: String,
    val ocrConfidence: Float,
    val promotedFromReserve: Boolean,
    val speechText: String,
    val matchKind: String = "NONE",
    val matchedAlias: String = "",
    val matchCoverage: Float = 0f
)

object OcrArbitrator {
    const val RELIABLE_LINE_CONFIDENCE = 0.50f
    const val MIN_PARTIAL_CJK_CHARS = 3
    const val MIN_PARTIAL_ALIAS_COVERAGE = 0.75f
    const val MIN_PARTIAL_VISUAL_CONFIDENCE = 0.60f

    private data class AliasMatch(
        val candidate: Detection,
        val alias: String,
        val matchedText: String,
        val coverage: Float
    )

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
        "biology laboratory" to "生物实验室",
        "gadget" to "电子设备",
        "gel" to "凝胶",
        "insulated cup" to "保温杯",
        "pint" to "杯子"
    )

    fun unavailable(group: DetectionGroup): ArbitrationResult {
        val top = group.classCandidates.firstOrNull()
        val speech = when {
            top == null -> "文字识别模块暂不可用，当前没有足够证据确认物体身份。"
            group.classCandidates.size > 1 ->
                "发现一个物体，外观更接近\${displayName(top.name)}，但视觉类别仍有歧义；文字识别模块暂不可用。"
            else -> "发现疑似\${displayName(top.name)}，但文字识别模块暂不可用，暂不确认。"
        }
        return ArbitrationResult(
            state = "OCR_UNAVAILABLE",
            selected = null,
            displayLabel = "",
            ocrText = "",
            ocrConfidence = 0f,
            promotedFromReserve = false,
            speechText = speech
        )
    }

    fun decide(group: DetectionGroup, evidence: GroupOcrEvidence): ArbitrationResult {
        val rawText = evidence.text
        val reliableLines = evidence.lines.filter { it.confidence >= RELIABLE_LINE_CONFIDENCE }
        val reliableText = reliableLines.joinToString(" ") { it.text.trim() }.trim()
        val normalizedText = normalize(reliableText)

        val exactMatches = group.allClassCandidates.mapNotNull { candidate ->
            val candidateAliases = aliases[candidate.name.lowercase(Locale.ROOT)] ?: listOf(candidate.name)
            val best = candidateAliases.map(::normalize)
                .filter { it.length >= 3 && normalizedText.contains(it) }
                .maxByOrNull { it.length } ?: return@mapNotNull null
            AliasMatch(candidate, best, best, 1f)
        }
        if (exactMatches.size == 1) {
            return exactResult(group, exactMatches.single(), rawText, reliableText, evidence.meanConfidence)
        }
        if (exactMatches.size > 1) {
            return ArbitrationResult(
                state="OCR_AMBIGUOUS", selected=null, displayLabel="", ocrText=rawText,
                ocrConfidence=evidence.meanConfidence, promotedFromReserve=false,
                speechText="文字证据同时对应多个视觉类别，暂时无法确认。",
                matchKind="MULTIPLE_EXACT", matchCoverage=1f
            )
        }

        // Partial matching is deliberately limited to Chinese aliases:
        // >=3 Han characters, >=75% alias coverage, unique candidate, visual >=0.60.
        val partialMatches = group.allClassCandidates.mapNotNull candidateLoop@{ candidate ->
            if (candidate.confidence < MIN_PARTIAL_VISUAL_CONFIDENCE) return@candidateLoop null
            val candidateAliases = aliases[candidate.name.lowercase(Locale.ROOT)] ?: listOf(candidate.name)
            candidateAliases.mapNotNull aliasLoop@{ alias ->
                val normalizedAlias = normalize(alias)
                if (!alias.any { it in '\u4E00'..'\u9FFF' }) return@aliasLoop null
                val minChars = maxOf(MIN_PARTIAL_CJK_CHARS,
                    ceil(normalizedAlias.length * MIN_PARTIAL_ALIAS_COVERAGE).toInt())
                val matchedLength = (minChars until normalizedAlias.length)
                    .filter { length -> normalizedText.contains(normalizedAlias.take(length)) }
                    .maxOrNull() ?: return@aliasLoop null
                AliasMatch(candidate, normalizedAlias, normalizedAlias.take(matchedLength),
                    matchedLength.toFloat() / normalizedAlias.length)
            }.maxByOrNull { it.coverage }
        }

        if (partialMatches.size == 1) {
            val match = partialMatches.single()
            val selected = match.candidate
            val promoted = group.classCandidates.none { it.classId == selected.classId }
            val label = displayName(selected.name)
            val state = if (promoted) "OCR_SUPPORTED_RESERVE" else "OCR_PARTIAL_SUPPORTED"
            val speech = "疑似\${label}。文字只识别到“\${match.matchedText}”，未完整读出名称；视觉候选提供支持，仍需进一步确认。"
            return ArbitrationResult(
                state=state, selected=selected, displayLabel="疑似\${label}（待复核）",
                ocrText=rawText, ocrConfidence=evidence.meanConfidence,
                promotedFromReserve=promoted, speechText=speech,
                matchKind="CJK_PREFIX", matchedAlias=match.matchedText, matchCoverage=match.coverage
            )
        }
        if (partialMatches.size > 1) {
            return ArbitrationResult(
                state="OCR_AMBIGUOUS", selected=null, displayLabel="", ocrText=rawText,
                ocrConfidence=evidence.meanConfidence, promotedFromReserve=false,
                speechText="文字片段与多个视觉类别存在部分匹配，暂时无法确认。",
                matchKind="MULTIPLE_PARTIAL"
            )
        }

        val state: String
        val speech: String
        when {
            rawText.isNotBlank() && reliableLines.isEmpty() -> {
                state="OCR_WEAK"
                speech="检测到文字，但识别置信度不足，暂不依据文字判断物体身份。"
            }
            reliableText.isNotBlank() -> {
                state="OCR_UNMATCHED"
                speech="读到文字“\${reliableText}”，但暂时无法与视觉类别建立可靠对应，物体身份暂不确认。"
            }
            else -> {
                state="NO_TEXT"
                val top=group.classCandidates.firstOrNull()
                speech=when {
                    top==null -> "发现一个物体，但没有可用的视觉类别和文字证据。"
                    group.classCandidates.size>1 ->
                        "发现一个物体，外观更接近\${displayName(top.name)}，但视觉类别仍有歧义，没有读到可确认的文字。"
                    else -> "发现疑似\${displayName(top.name)}，但没有读到可用于确认的文字。"
                }
            }
        }
        return ArbitrationResult(
            state=state, selected=null, displayLabel="", ocrText=rawText,
            ocrConfidence=evidence.meanConfidence, promotedFromReserve=false, speechText=speech
        )
    }

    private fun exactResult(
        group: DetectionGroup, match: AliasMatch, rawText: String, reliableText: String, confidence: Float
    ): ArbitrationResult {
        val selected=match.candidate
        val promoted=group.classCandidates.none { it.classId==selected.classId }
        val label=displayName(selected.name)
        return ArbitrationResult(
            state="OCR_CONFIRMED", selected=selected, displayLabel=label, ocrText=rawText,
            ocrConfidence=confidence, promotedFromReserve=promoted,
            speechText="识别到\${label}，标签文字为\${reliableText.trim()}。",
            matchKind="EXACT_ALIAS", matchedAlias=match.alias, matchCoverage=1f
        )
    }

    fun displayName(name: String): String = displayNames[name.lowercase(Locale.ROOT)] ?: name
    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"), "")
}
