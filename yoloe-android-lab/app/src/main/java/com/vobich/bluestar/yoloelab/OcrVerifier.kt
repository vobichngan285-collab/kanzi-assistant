package com.vobich.bluestar.yoloelab

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

data class OcrTextLine(
    val text: String,
    val confidence: Float,
    val minConfidence: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class GroupOcrEvidence(
    val lines: List<OcrTextLine>,
    val detectorBoxCount: Int
) {
    val text: String get() = lines.joinToString(" ") { it.text.trim() }.trim()
    val meanConfidence: Float get() =
        if (lines.isEmpty()) 0f else lines.map { it.confidence }.average().toFloat()
}

data class OcrRunResult(
    val groupEvidence: List<GroupOcrEvidence>,
    val detectorBoxCount: Int,
    val dbMs: Long,
    val recognitionMs: Long,
    val totalMs: Long,
    val error: String? = null
)

class OcrVerifier(
    context: Context,
    private val dbLongSide: Int = 1600,
    threads: Int = 4
) : AutoCloseable {
    private val detector = DbLocator(context, threads)
    private val recognizer = OcrReader(context, "rep.onnx", threads)

    fun recognize(bitmap: Bitmap, groups: List<DetectionGroup>): OcrRunResult {
        val totalStart = SystemClock.elapsedRealtime()
        if (groups.isEmpty()) {
            return OcrRunResult(emptyList(), 0, 0, 0, SystemClock.elapsedRealtime() - totalStart)
        }

        val dbStart = SystemClock.elapsedRealtime()
        val boxes = detector.locate(bitmap, dbLongSide, true)
        val dbMs = SystemClock.elapsedRealtime() - dbStart
        if (boxes.isEmpty()) {
            return OcrRunResult(
                List(groups.size) { GroupOcrEvidence(emptyList(), 0) },
                0, dbMs, 0, SystemClock.elapsedRealtime() - totalStart
            )
        }

        val ordered = OfficialGeometry.order(boxes)
        val rgba = Mat()
        val bgr = Mat()
        try {
            Utils.bitmapToMat(bitmap, rgba)
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
            val recStart = SystemClock.elapsedRealtime()
            val answers = recognizer.readOfficial(bgr, ordered)
            val recognitionMs = SystemClock.elapsedRealtime() - recStart

            val assigned = Array(groups.size) { mutableListOf<OcrTextLine>() }
            for ((box, answer) in ordered.zip(answers)) {
                val text = answer.text.trim()
                if (text.isEmpty()) continue
                val groupIndex = assignToGroup(box, groups) ?: continue
                assigned[groupIndex] += OcrTextLine(
                    text = text,
                    confidence = answer.confidence,
                    minConfidence = answer.minConfidence,
                    left = box.rect.left,
                    top = box.rect.top,
                    right = box.rect.right,
                    bottom = box.rect.bottom
                )
            }
            val evidence = assigned.map { lines ->
                GroupOcrEvidence(lines.sortedWith(compareBy<OcrTextLine> { it.top }.thenBy { it.left }), lines.size)
            }
            return OcrRunResult(
                groupEvidence = evidence,
                detectorBoxCount = boxes.size,
                dbMs = dbMs,
                recognitionMs = recognitionMs,
                totalMs = SystemClock.elapsedRealtime() - totalStart
            )
        } finally {
            rgba.release()
            bgr.release()
        }
    }

    private fun assignToGroup(box: TextLocator.Box, groups: List<DetectionGroup>): Int? {
        val rect = box.rect
        val cx = (rect.left + rect.right) / 2f
        val cy = (rect.top + rect.bottom) / 2f
        val containing = groups.indices.filter { index ->
            val group = groups[index]
            val marginX = max(8f, (group.right - group.left) * 0.06f)
            val marginY = max(8f, (group.bottom - group.top) * 0.06f)
            cx >= group.left - marginX && cx <= group.right + marginX &&
                cy >= group.top - marginY && cy <= group.bottom + marginY
        }
        if (containing.isNotEmpty()) {
            return containing.minByOrNull { index ->
                max(1f, (groups[index].right - groups[index].left) *
                    (groups[index].bottom - groups[index].top))
            }
        }

        val textArea = max(1f, (rect.right - rect.left) * (rect.bottom - rect.top))
        val overlaps = groups.mapIndexedNotNull { index, group ->
            val intersection = max(0f, min(rect.right, group.right) - max(rect.left, group.left)) *
                max(0f, min(rect.bottom, group.bottom) - max(rect.top, group.top))
            val ratio = intersection / textArea
            if (ratio >= 0.50f) index to ratio else null
        }
        return overlaps.maxByOrNull { it.second }?.first
    }

    override fun close() {
        runCatching { detector.close() }
        runCatching { recognizer.close() }
    }
}
