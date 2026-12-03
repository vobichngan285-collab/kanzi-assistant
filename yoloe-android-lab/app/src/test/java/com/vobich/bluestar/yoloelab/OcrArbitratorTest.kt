package com.vobich.bluestar.yoloelab

import org.junit.Assert.*
import org.junit.Test

class OcrArbitratorTest {
    private fun candidate(id: Int, name: String, score: Float) =
        Detection(id, name, score, 10f, 10f, 200f, 300f, id)

    @Test fun cocaColaTextCanRescueCokeOutsidePrimaryTopFive() {
        val all = listOf(
            candidate(1, "tabasco sauce", .92f),
            candidate(2, "cup", .89f),
            candidate(3, "gel", .76f),
            candidate(4, "insulated cup", .75f),
            candidate(5, "pint", .73f),
            candidate(6, "coke", .72f)
        )
        val group = DetectionGroup(all, all, all.take(5), 10f, 10f, 200f, 300f, "VISUAL_AMBIGUOUS", "")
        val evidence = GroupOcrEvidence(
            listOf(OcrTextLine("COCA-COLA", .91f, .82f, 20f, 30f, 150f, 70f)), 1
        )
        val result = OcrArbitrator.decide(group, evidence)
        assertEquals("OCR_CONFIRMED", result.state)
        assertEquals("coke", result.selected?.name)
        assertTrue(result.promotedFromReserve)
    }

    @Test fun weakOcrCannotForceAClassDecision() {
        val c = candidate(1, "coke", .72f)
        val group = DetectionGroup(listOf(c), listOf(c), listOf(c), 10f, 10f, 200f, 300f, "VISUAL_SINGLE_HIGH", "")
        val evidence = GroupOcrEvidence(
            listOf(OcrTextLine("COCA-COLA", .32f, .20f, 20f, 30f, 150f, 70f)), 1
        )
        assertEquals("OCR_WEAK", OcrArbitrator.decide(group, evidence).state)
    }
}
