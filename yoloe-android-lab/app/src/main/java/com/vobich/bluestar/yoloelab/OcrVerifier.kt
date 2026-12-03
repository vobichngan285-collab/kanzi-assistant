package com.vobich.bluestar.yoloelab

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

data class OcrTextLine(
    val text: String,
    val confidence: Float,
    val minConfidence: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val source: String = "FULL_FRAME"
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
    val error: String? = null,
    val cropPassCount: Int = 0,
    val cropDetectorBoxCount: Int = 0,
    val cropMs: Long = 0,
    val cropError: String? = null
)

class OcrVerifier(
    context: Context,
    private val dbLongSide: Int = 1600,
    threads: Int = 4
) : AutoCloseable {
    private val detector = DbLocator(context, threads)
    private val recognizer = OcrReader(context, "rep.onnx", threads)

    private val detailCropClasses = setOf(
        "coke", "bottle", "can", "tabasco sauce", "hot sauce", "soda",
        "drink", "beverage", "milk tea", "bubble tea", "root beer",
        "chocolate milk", "jar", "tin", "milkshake", "insulated cup",
        "pint", "product"
    )

    private data class CropResult(
        val lines: List<OcrTextLine>,
        val detectorBoxCount: Int
    )

    fun recognize(bitmap: Bitmap, groups: List<DetectionGroup>): OcrRunResult {
        val totalStart = SystemClock.elapsedRealtime()
        if (groups.isEmpty()) {
            return OcrRunResult(emptyList(), 0, 0, 0, SystemClock.elapsedRealtime() - totalStart)
        }

        val assigned = Array(groups.size) { mutableListOf<OcrTextLine>() }
        val dbStart = SystemClock.elapsedRealtime()
        val fullFrameBoxes = detector.locate(bitmap, dbLongSide, true)
        val dbMs = SystemClock.elapsedRealtime() - dbStart
        var recognitionMs = 0L

        if (fullFrameBoxes.isNotEmpty()) {
            val ordered = OfficialGeometry.order(fullFrameBoxes)
            val rgba = Mat()
            val bgr = Mat()
            try {
                Utils.bitmapToMat(bitmap, rgba)
                Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
                val recStart = SystemClock.elapsedRealtime()
                val answers = recognizer.readOfficial(bgr, ordered)
                recognitionMs = SystemClock.elapsedRealtime() - recStart

                for ((box, answer) in ordered.zip(answers)) {
                    val text = answer.text.trim()
                    if (text.isEmpty()) continue
                    val rect = box.rect
                    val groupIndex = OcrAssignmentPolicy.assign(
                        rect.left, rect.top, rect.right, rect.bottom, groups
                    ) ?: continue
                    addDistinct(
                        assigned[groupIndex],
                        OcrTextLine(
                            text = text,
                            confidence = answer.confidence,
                            minConfidence = answer.minConfidence,
                            left = rect.left,
                            top = rect.top,
                            right = rect.right,
                            bottom = rect.bottom,
                            source = "FULL_FRAME"
                        )
                    )
                }
            } finally {
                rgba.release()
                bgr.release()
            }
        }

        // The full-frame DB pass is retained. For packaging/product hypotheses,
        // run a second DB+recognition pass on the original-resolution object crop.
        // This recovers small brand text that can disappear after full-image resize.
        var cropPassCount = 0
        var cropDetectorBoxCount = 0
        var cropMs = 0L
        val cropErrors = mutableListOf<String>()
        for (index in groups.indices) {
            val group = groups[index]
            if (!shouldRunDetailCrop(group, bitmap.width, bitmap.height)) continue
            val cropStart = SystemClock.elapsedRealtime()
            try {
                val result = recognizeObjectCrop(bitmap, group)
                cropPassCount++
                cropDetectorBoxCount += result.detectorBoxCount
                result.lines.forEach { addDistinct(assigned[index], it) }
            } catch (t: Throwable) {
                cropErrors += "group=$index: " + (t.message ?: t.javaClass.simpleName)
            } finally {
                cropMs += SystemClock.elapsedRealtime() - cropStart
            }
        }

        val evidence = assigned.map { lines ->
            GroupOcrEvidence(
                lines = lines.sortedWith(compareBy<OcrTextLine> { it.top }.thenBy { it.left }),
                detectorBoxCount = lines.size
            )
        }
        return OcrRunResult(
            groupEvidence = evidence,
            detectorBoxCount = fullFrameBoxes.size,
            dbMs = dbMs,
            recognitionMs = recognitionMs,
            totalMs = SystemClock.elapsedRealtime() - totalStart,
            cropPassCount = cropPassCount,
            cropDetectorBoxCount = cropDetectorBoxCount,
            cropMs = cropMs,
            cropError = cropErrors.takeIf { it.isNotEmpty() }?.joinToString("; ")
        )
    }

    private fun shouldRunDetailCrop(
        group: DetectionGroup,
        imageWidth: Int,
        imageHeight: Int
    ): Boolean {
        val names = group.allClassCandidates.map { it.name.lowercase() }.toSet()
        if (names.none { it in detailCropClasses }) return false
        val width = max(0f, group.right - group.left)
        val height = max(0f, group.bottom - group.top)
        if (width < 160f || height < 160f) return false
        val imageArea = max(1f, imageWidth.toFloat() * imageHeight.toFloat())
        return width * height / imageArea < 0.72f
    }

    private fun recognizeObjectCrop(bitmap: Bitmap, group: DetectionGroup): CropResult {
        val groupWidth = max(1f, group.right - group.left)
        val groupHeight = max(1f, group.bottom - group.top)
        val marginX = max(24f, groupWidth * 0.05f)
        val marginY = max(24f, groupHeight * 0.05f)
        val left = (group.left - marginX).toInt().coerceIn(0, bitmap.width - 1)
        val top = (group.top - marginY).toInt().coerceIn(0, bitmap.height - 1)
        val right = ceil(group.right + marginX).toInt().coerceIn(left + 1, bitmap.width)
        val bottom = ceil(group.bottom + marginY).toInt().coerceIn(top + 1, bitmap.height)
        val crop = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)

        try {
            val boxes = detector.locate(crop, dbLongSide, true)
            if (boxes.isEmpty()) return CropResult(emptyList(), 0)
            val ordered = OfficialGeometry.order(boxes)
            val rgba = Mat()
            val bgr = Mat()
            try {
                Utils.bitmapToMat(crop, rgba)
                Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
                val answers = recognizer.readOfficial(bgr, ordered)
                val lines = ordered.zip(answers).mapNotNull { (box, answer) ->
                    val text = answer.text.trim()
                    if (text.isEmpty()) return@mapNotNull null
                    val rect = box.rect
                    OcrTextLine(
                        text = text,
                        confidence = answer.confidence,
                        minConfidence = answer.minConfidence,
                        left = rect.left + left,
                        top = rect.top + top,
                        right = rect.right + left,
                        bottom = rect.bottom + top,
                        source = "OBJECT_ROI"
                    )
                }
                return CropResult(lines, boxes.size)
            } finally {
                rgba.release()
                bgr.release()
            }
        } finally {
            if (crop !== bitmap) crop.recycle()
        }
    }

    private fun addDistinct(target: MutableList<OcrTextLine>, line: OcrTextLine) {
        val key = normalize(line.text)
        val duplicate = target.any { existing ->
            if (normalize(existing.text) != key) {
                false
            } else {
                val intersection = max(0f, min(line.right, existing.right) - max(line.left, existing.left)) *
                    max(0f, min(line.bottom, existing.bottom) - max(line.top, existing.top))
                val areaA = max(1f, (line.right - line.left) * (line.bottom - line.top))
                val areaB = max(1f, (existing.right - existing.left) * (existing.bottom - existing.top))
                intersection / (areaA + areaB - intersection) >= 0.35f
            }
        }
        if (!duplicate) target += line
    }

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")

    override fun close() {
        runCatching { detector.close() }
        runCatching { recognizer.close() }
    }
}
