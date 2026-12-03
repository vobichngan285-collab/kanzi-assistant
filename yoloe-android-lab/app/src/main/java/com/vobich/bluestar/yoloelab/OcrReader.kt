package com.vobich.bluestar.yoloelab

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Minimal CPU recognizer port of the frozen OpenOCR v0.1.11 Reader.readOfficial path.
 * The recognition model, dictionary, geometry and CTC greedy decoder are unchanged.
 * GPU/MNN cooperative paths are deliberately not imported into this first integration.
 */
class OcrReader(context: Context, asset: String = "rep.onnx", threads: Int = 4) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val chars = listOf("") +
        context.assets.open("chars.txt").bufferedReader(Charsets.UTF_8).use { it.readLines() } +
        listOf(" ")
    private val session: OrtSession

    init {
        val options = OrtSession.SessionOptions()
        try {
            options.setIntraOpNumThreads(threads)
            session = environment.createSession(context.assets.open(asset).use { it.readBytes() }, options)
        } finally {
            options.close()
        }
    }

    data class Answer(
        val text: String,
        val confidence: Float,
        val width: Int,
        val minConfidence: Float = 0f
    )

    private data class Prepared(val width: Int, val pixels: FloatArray)

    private fun prepareOfficial(source: Mat, box: TextLocator.Box): Prepared? {
        val points = box.points
        val cropWidth = OfficialGeometry.cropWidth(points)
        val cropHeight = OfficialGeometry.cropHeight(points)
        if (cropWidth < 1 || cropHeight < 1) return null

        val src = MatOfPoint2f(*Array(4) { i ->
            Point(points[2 * i].toDouble(), points[2 * i + 1].toDouble())
        })
        val dst = MatOfPoint2f(
            Point(0.0, 0.0),
            Point(cropWidth.toDouble(), 0.0),
            Point(cropWidth.toDouble(), cropHeight.toDouble()),
            Point(0.0, cropHeight.toDouble())
        )
        val crop = Mat()
        val rotated = Mat()
        val resized = Mat()
        val transform = Imgproc.getPerspectiveTransform(src, dst)
        try {
            Imgproc.warpPerspective(
                source, crop, transform,
                Size(cropWidth.toDouble(), cropHeight.toDouble()),
                Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE
            )
            val view = if (cropHeight.toDouble() / cropWidth >= 1.5) {
                Core.rotate(crop, rotated, Core.ROTATE_90_COUNTERCLOCKWISE)
                rotated
            } else crop
            val width = OfficialGeometry.recWidth(view.cols(), view.rows())
            val actualWidth = min(width, ceil(48.0 * view.cols() / view.rows()).toInt()).coerceAtLeast(1)
            Imgproc.resize(
                view, resized, Size(actualWidth.toDouble(), 48.0),
                0.0, 0.0, Imgproc.INTER_LINEAR
            )
            val bytes = ByteArray(actualWidth * 48 * 3)
            resized.get(0, 0, bytes)
            val data = FloatArray(3 * 48 * width)
            for (channel in 0..2) {
                for (y in 0 until 48) {
                    for (x in 0 until actualWidth) {
                        data[(channel * 48 + y) * width + x] =
                            ((bytes[(y * actualWidth + x) * 3 + channel].toInt() and 255) / 255f - .5f) / .5f
                    }
                }
            }
            return Prepared(width, data)
        } finally {
            src.release()
            dst.release()
            transform.release()
            crop.release()
            rotated.release()
            resized.release()
        }
    }

    val officialBatchSize: Int
        get() {
            val shape = (session.inputInfo.values.first().info as TensorInfo).shape
            return if (shape[0] <= 0) 6 else 1
        }

    fun readOfficial(source: Mat, boxes: List<TextLocator.Box>): List<Answer> {
        if (boxes.isEmpty()) return emptyList()
        val result = MutableList(boxes.size) { Answer("", 0f, 0, 0f) }
        val prepared = boxes.mapIndexedNotNull { index, box ->
            prepareOfficial(source, box)?.let { index to it }
        }
        for (chunk in prepared.chunked(officialBatchSize)) {
            if (chunk.isEmpty()) continue
            val width = chunk.maxOf { it.second.width }
            val count = chunk.size
            val buffer = ByteBuffer.allocateDirect(count * 3 * 48 * width * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
            for ((_, item) in chunk) {
                for (channel in 0..2) {
                    for (y in 0 until 48) {
                        buffer.put(item.pixels, (channel * 48 + y) * item.width, item.width)
                        repeat(width - item.width) { buffer.put(0f) }
                    }
                }
            }
            buffer.rewind()
            OnnxTensor.createTensor(
                environment, buffer, longArrayOf(count.toLong(), 3, 48, width.toLong())
            ).use { input ->
                session.run(mapOf(session.inputNames.single() to input)).use { outputs ->
                    val tensor = outputs[0] as OnnxTensor
                    val shape = tensor.info.shape
                    require(
                        shape.size == 3 && shape[0] == count.toLong() &&
                            shape[2] == chars.size.toLong()
                    ) { "Unexpected OpenOCR CTC shape " + shape.contentToString() }
                    val values = tensor.floatBuffer
                    values.rewind()
                    for ((index, _) in chunk) {
                        var last = -1
                        val text = StringBuilder()
                        var confidenceSum = 0f
                        var characterCount = 0
                        var minConfidence = 1f
                        repeat(shape[1].toInt()) {
                            var best = 0
                            var bestValue = -Float.MAX_VALUE
                            repeat(chars.size) { charIndex ->
                                val value = values.get()
                                if (value > bestValue) {
                                    best = charIndex
                                    bestValue = value
                                }
                            }
                            if (best != 0 && best != last) {
                                text.append(chars[best])
                                confidenceSum += bestValue
                                minConfidence = min(minConfidence, bestValue)
                                characterCount++
                            }
                            last = best
                        }
                        result[index] = Answer(
                            text = text.toString(),
                            confidence = if (characterCount > 0) confidenceSum / characterCount else 0f,
                            width = width,
                            minConfidence = if (characterCount > 0) minConfidence else 0f
                        )
                    }
                }
            }
        }
        return result
    }

    override fun close() {
        runCatching { session.close() }
    }
}
