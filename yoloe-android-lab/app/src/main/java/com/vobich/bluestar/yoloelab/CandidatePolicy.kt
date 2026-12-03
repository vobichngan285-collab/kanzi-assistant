package com.vobich.bluestar.yoloelab

import kotlin.math.max
import kotlin.math.min

data class Detection(
    val classId: Int,
    val name: String,
    val confidence: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val anchorIndex: Int
)

data class DetectionGroup(
    /** Every retained box assigned to this physical-object hypothesis. */
    val candidates: List<Detection>,
    /** One best box per class, retained internally for OCR text rescue. */
    val allClassCandidates: List<Detection>,
    /** User-facing visual shortlist. At most five unique classes. */
    val classCandidates: List<Detection>,
    /** ROI is the highest-confidence representative box, not the union of a chain. */
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val state: String,
    val label: String
)

data class CandidateGroupingResult(
    val objectGroups: List<DetectionGroup>,
    /** Large scene/background hypotheses are retained for diagnostics, not OCR object ROIs. */
    val sceneContextCandidates: List<Detection>
)

object CandidatePolicy {
    const val MAX_PRIMARY_CLASSES_PER_OBJECT = 5
    const val GROUP_IOU = 0.50f

    fun groupCandidates(
        candidates: List<Detection>,
        imageWidth: Int,
        imageHeight: Int
    ): CandidateGroupingResult {
        if (candidates.isEmpty()) return CandidateGroupingResult(emptyList(), emptyList())

        val scene = candidates.filter { isSceneContext(it, imageWidth, imageHeight) }
        val objectCandidates = candidates.filterNot { isSceneContext(it, imageWidth, imageHeight) }
            .sortedByDescending { it.confidence }

        // Greedy seed-based grouping intentionally avoids transitive A-B-C chains.
        // A candidate must overlap the group's highest-confidence representative,
        // rather than merely touching any low-confidence member of the group.
        val clusters = mutableListOf<MutableList<Detection>>()
        for (candidate in objectCandidates) {
            val target = clusters.firstOrNull { members ->
                val seed = members.first()
                candidate.anchorIndex == seed.anchorIndex || intersectionOverUnion(candidate, seed) >= GROUP_IOU
            }
            if (target == null) clusters += mutableListOf(candidate) else target += candidate
        }

        val groups = clusters.map { members ->
            val byClass = members.groupBy { it.classId }
                .values
                .map { sameClass -> sameClass.maxBy { it.confidence } }
                .sortedByDescending { it.confidence }
            val representative = members.maxBy { it.confidence }
            val primary = byClass.take(MAX_PRIMARY_CLASSES_PER_OBJECT)
            val state = when {
                byClass.size > 1 -> "VISUAL_AMBIGUOUS"
                representative.confidence >= 0.60f -> "VISUAL_SINGLE_HIGH"
                else -> "VISUAL_SINGLE_LOW"
            }
            val label = if (primary.isEmpty()) "未命名候选" else
                "视觉候选：" + primary.joinToString(" / ") {
                    it.name + " " + percent(it.confidence)
                }
            DetectionGroup(
                candidates = members.sortedByDescending { it.confidence },
                allClassCandidates = byClass,
                classCandidates = primary,
                left = representative.left,
                top = representative.top,
                right = representative.right,
                bottom = representative.bottom,
                state = state,
                label = label
            )
        }.sortedByDescending { it.classCandidates.firstOrNull()?.confidence ?: 0f }

        val sceneByClass = scene.groupBy { it.classId }
            .values
            .map { sameClass -> sameClass.maxBy { it.confidence } }
            .sortedByDescending { it.confidence }

        return CandidateGroupingResult(groups, sceneByClass)
    }

    fun isSceneContext(d: Detection, imageWidth: Int, imageHeight: Int): Boolean {
        if (imageWidth <= 0 || imageHeight <= 0) return false
        val width = max(0f, d.right - d.left)
        val height = max(0f, d.bottom - d.top)
        val areaRatio = (width * height) / (imageWidth.toFloat() * imageHeight.toFloat())
        val marginX = max(4f, imageWidth * 0.015f)
        val marginY = max(4f, imageHeight * 0.015f)
        val touchedEdges = listOf(
            d.left <= marginX,
            d.top <= marginY,
            d.right >= imageWidth - marginX,
            d.bottom >= imageHeight - marginY
        ).count { it }
        val aspect = width / max(1f, height)

        return areaRatio >= 0.72f ||
            (areaRatio >= 0.40f && touchedEdges >= 3) ||
            (areaRatio >= 0.35f && touchedEdges >= 2 && aspect in 0.75f..1.35f)
    }

    fun intersectionOverUnion(first: Detection, second: Detection): Float {
        val left = max(first.left, second.left)
        val top = max(first.top, second.top)
        val right = min(first.right, second.right)
        val bottom = min(first.bottom, second.bottom)
        val intersection = max(0f, right - left) * max(0f, bottom - top)
        val areaFirst = max(0f, first.right - first.left) * max(0f, first.bottom - first.top)
        val areaSecond = max(0f, second.right - second.left) * max(0f, second.bottom - second.top)
        val union = areaFirst + areaSecond - intersection
        return if (union > 0f) intersection / union else 0f
    }

    private fun percent(value: Float): String =
        (value * 100f).toInt().toString() + "%"
}
