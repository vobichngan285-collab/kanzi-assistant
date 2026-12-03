package com.vobich.bluestar.yoloelab

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrAssignmentPolicyTest {
    private fun group(
        name: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ): DetectionGroup {
        val detection = Detection(
            classId = name.hashCode(),
            name = name,
            confidence = 0.9f,
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            anchorIndex = name.hashCode()
        )
        return DetectionGroup(
            candidates = listOf(detection),
            allClassCandidates = listOf(detection),
            classCandidates = listOf(detection),
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            state = "VISUAL_SINGLE_HIGH",
            label = name
        )
    }

    @Test
    fun textInsideBottleAndNestedFalsePositiveBelongsToBottleWhenBottleCoversMore() {
        val groups = listOf(
            group("coke", 1097f, 1030f, 2069f, 2760f),
            group("energy", 1227f, 2084f, 1686f, 2240f)
        )

        val assigned = OcrAssignmentPolicy.assign(
            left = 1191f,
            top = 2054f,
            right = 1709f,
            bottom = 2277f,
            groups = groups
        )

        assertEquals(0, assigned)
    }

    @Test
    fun fullyContainedTextPrefersSpecificObjectWhenCoverageTies() {
        val groups = listOf(
            group("table", 0f, 0f, 1000f, 1000f),
            group("bottle", 200f, 200f, 600f, 700f)
        )

        val assigned = OcrAssignmentPolicy.assign(
            left = 300f,
            top = 300f,
            right = 500f,
            bottom = 350f,
            groups = groups
        )

        assertEquals(1, assigned)
    }
}
