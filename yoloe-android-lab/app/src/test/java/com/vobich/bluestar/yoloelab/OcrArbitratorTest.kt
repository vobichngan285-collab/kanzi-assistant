package com.vobich.bluestar.yoloelab

import org.junit.Assert.*
import org.junit.Test

class OcrArbitratorTest {
    private fun candidate(id:Int,name:String,score:Float)=
        Detection(id,name,score,10f,10f,200f,300f,id)
    private fun group(all:List<Detection>,primary:List<Detection> = all.take(5))=
        DetectionGroup(all,all,primary,10f,10f,200f,300f,
            if(all.size>1) "VISUAL_AMBIGUOUS" else "VISUAL_SINGLE_HIGH","")

    @Test fun cocaColaTextCanRescueCokeOutsidePrimaryTopFive() {
        val all=listOf(candidate(1,"tabasco sauce",.92f),candidate(2,"cup",.89f),
            candidate(3,"gel",.76f),candidate(4,"insulated cup",.75f),
            candidate(5,"pint",.73f),candidate(6,"coke",.72f))
        val evidence=GroupOcrEvidence(listOf(
            OcrTextLine("COCA-COLA",.91f,.82f,20f,30f,150f,70f)),1)
        val result=OcrArbitrator.decide(group(all),evidence)
        assertEquals("OCR_CONFIRMED",result.state)
        assertEquals("coke",result.selected?.name)
        assertTrue(result.promotedFromReserve)
        assertEquals("EXACT_ALIAS",result.matchKind)
    }

    @Test fun partialChineseCocaColaTextSupportsReserveWithoutClaimingConfirmation() {
        val all=listOf(candidate(1,"tabasco sauce",.92f),candidate(2,"cup",.89f),
            candidate(3,"gel",.76f),candidate(4,"insulated cup",.75f),
            candidate(5,"pint",.73f),candidate(6,"coke",.72f))
        val evidence=GroupOcrEvidence(listOf(
            OcrTextLine("可",.993f,.993f,1160f,1464f,2011f,2061f),
            OcrTextLine("口可",.906f,.821f,1101f,1526f,1844f,1967f,"OBJECT_ROI"),
            OcrTextLine("?",.068f,.068f,1188f,1592f,1211f,1606f,"OBJECT_ROI"),
            OcrTextLine("1",.316f,.316f,1689f,1718f,1846f,1843f,"OBJECT_ROI"),
            OcrTextLine("经典美味",.996f,.991f,1191f,2054f,1709f,2277f),
            OcrTextLine("畅爽带劲",.995f,.988f,1294f,2486f,1607f,2629f)),6)
        val result=OcrArbitrator.decide(group(all),evidence)
        assertEquals("OCR_SUPPORTED_RESERVE",result.state)
        assertEquals("coke",result.selected?.name)
        assertTrue(result.promotedFromReserve)
        assertEquals("CJK_PREFIX",result.matchKind)
        assertEquals("可口可",result.matchedAlias)
        assertEquals(.75f,result.matchCoverage,.001f)
        assertTrue(result.speechText.contains("疑似可乐"))
        assertFalse(result.speechText.contains("识别到可乐"))
    }

    @Test fun weakOcrCannotForceAClassDecision() {
        val c=candidate(1,"coke",.72f)
        val evidence=GroupOcrEvidence(listOf(
            OcrTextLine("COCA-COLA",.32f,.20f,20f,30f,150f,70f)),1)
        val result=OcrArbitrator.decide(group(listOf(c)),evidence)
        assertEquals("OCR_WEAK",result.state)
        assertNull(result.selected)
        assertFalse(result.speechText.contains("COCA-COLA"))
    }

    @Test fun partialAliasCannotRescueCandidateBelowVisualSupportGate() {
        val c=candidate(1,"coke",.59f)
        val evidence=GroupOcrEvidence(listOf(
            OcrTextLine("可口可",.95f,.90f,20f,30f,150f,70f)),1)
        val result=OcrArbitrator.decide(group(listOf(c)),evidence)
        assertEquals("OCR_UNMATCHED",result.state)
        assertNull(result.selected)
    }

    @Test fun lowConfidenceNoiseIsNotIncludedInUnmatchedSpeech() {
        val c=candidate(1,"cup",.90f)
        val evidence=GroupOcrEvidence(listOf(
            OcrTextLine("经典美味",.99f,.97f,20f,30f,150f,70f),
            OcrTextLine("?",.06f,.06f,25f,35f,40f,50f)),2)
        val result=OcrArbitrator.decide(group(listOf(c)),evidence)
        assertEquals("OCR_UNMATCHED",result.state)
        assertTrue(result.speechText.contains("经典美味"))
        assertFalse(result.speechText.contains("?"))
    }

    @Test fun ambiguousNoTextSpeechDoesNotListOneObjectAsSeveralObjects() {
        val all=listOf(candidate(1,"matchbox",.95f),candidate(2,"lego",.89f),
            candidate(3,"ruler",.88f),candidate(4,"domino",.86f),
            candidate(5,"stationery",.82f))
        val result=OcrArbitrator.decide(group(all),GroupOcrEvidence(emptyList(),0))
        assertEquals("NO_TEXT",result.state)
        assertTrue(result.speechText.contains("一个物体"))
        assertFalse(result.speechText.contains("乐高"))
        assertFalse(result.speechText.contains("尺子"))
    }
}
