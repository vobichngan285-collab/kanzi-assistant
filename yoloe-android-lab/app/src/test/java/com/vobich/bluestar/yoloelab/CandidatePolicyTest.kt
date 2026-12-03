package com.vobich.bluestar.yoloelab

import org.junit.Assert.*
import org.junit.Test

class CandidatePolicyTest {
    private fun d(
        id: Int,
        name: String,
        score: Float,
        box: FloatArray = floatArrayOf(100f, 100f, 300f, 300f),
        anchor: Int = 1
    ) = Detection(id, name, score, box[0], box[1], box[2], box[3], anchor)

    @Test fun sameAnchorDifferentClassesBecomeOneObjectGroup() {
        val result = CandidatePolicy.groupCandidates(
            listOf(d(1, "coke", .92f), d(2, "cup", .88f), d(3, "tabasco sauce", .81f)),
            1000, 1000
        )
        assertEquals(1, result.objectGroups.size)
        assertEquals(3, result.objectGroups.single().allClassCandidates.size)
    }

    @Test fun primaryShortlistIsFiveButOcrReserveKeepsSixthCandidate() {
        val candidates = (0 until 6).map { d(it, "class_$it", .95f - it * .03f) }
        val group = CandidatePolicy.groupCandidates(candidates, 1000, 1000).objectGroups.single()
        assertEquals(5, group.classCandidates.size)
        assertEquals(6, group.allClassCandidates.size)
        assertEquals("class_5", group.allClassCandidates.last().name)
    }

    @Test fun fullFrameAndLargeEdgeRegionsAreSeparatedAsSceneContext() {
        val result = CandidatePolicy.groupCandidates(
            listOf(
                d(1, "biology laboratory", .97f, floatArrayOf(0f, 0f, 1000f, 1000f), 10),
                d(2, "coke", .82f, floatArrayOf(300f, 250f, 700f, 750f), 20)
            ),
            1000, 1000
        )
        assertEquals(1, result.sceneContextCandidates.size)
        assertEquals("biology laboratory", result.sceneContextCandidates.single().name)
        assertEquals(1, result.objectGroups.size)
        assertEquals("coke", result.objectGroups.single().classCandidates.single().name)
    }

    @Test fun seedBasedGroupingDoesNotMergeAChainOfDifferentObjects() {
        val result = CandidatePolicy.groupCandidates(
            listOf(
                d(1, "A", .99f, floatArrayOf(0f, 0f, 100f, 100f), 1),
                d(2, "B", .90f, floatArrayOf(30f, 0f, 130f, 100f), 2),
                d(3, "C", .80f, floatArrayOf(60f, 0f, 160f, 100f), 3)
            ),
            1000, 1000
        )
        assertEquals(2, result.objectGroups.size)
    }
}
