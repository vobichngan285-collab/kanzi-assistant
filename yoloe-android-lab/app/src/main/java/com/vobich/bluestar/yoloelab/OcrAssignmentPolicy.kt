package com.vobich.bluestar.yoloelab

import kotlin.math.max
import kotlin.math.min

/**
 * Assign each OCR quadrilateral to the object ROI that contains the greatest
 * fraction of the text box. This prevents a small nested false-positive object
 * from stealing text that belongs to a larger package/product ROI.
 */
object OcrAssignmentPolicy {
    fun assign(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        groups: List<DetectionGroup>
    ): Int? {
        val textArea = max(1f, (right - left) * (bottom - top))
        val centerX = (left + right) * 0.5f
        val centerY = (top + bottom) * 0.5f

        data class Candidate(
            val index: Int,
            val coverage: Float,
            val centerInside: Boolean,
            val area: Float
        )

        val candidates = groups.mapIndexedNotNull { index, group ->
            val intersectionWidth = max(
                0f,
                min(right, group.right) - max(left, group.left)
            )
            val intersectionHeight = max(
                0f,
                min(bottom, group.bottom) - max(top, group.top)
            )
            val coverage = intersectionWidth * intersectionHeight / textArea
            val marginX = max(8f, (group.right - group.left) * 0.06f)
            val marginY = max(8f, (group.bottom - group.top) * 0.06f)
            val centerInside =
                centerX >= group.left - marginX && centerX <= group.right + marginX &&
                centerY >= group.top - marginY && centerY <= group.bottom + marginY

            if (coverage < 0.15f && !centerInside) {
                null
            } else {
                Candidate(
                    index = index,
                    coverage = coverage,
                    centerInside = centerInside,
                    area = max(1f, (group.right - group.left) * (group.bottom - group.top))
                )
            }
        }

        // Prefer the ROI covering most of the OCR box. If coverage ties, prefer
        // a centered match, then the more specific (smaller) object ROI.
        return candidates.maxWithOrNull(
            compareBy<Candidate> { it.coverage }
                .thenBy { if (it.centerInside) 1 else 0 }
                .thenBy { -it.area }
        )?.index
    }
}
