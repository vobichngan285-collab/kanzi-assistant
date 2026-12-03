package com.vobich.bluestar.visionarena

import android.os.SystemClock
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class LiteRtLmRunner {
    companion object {
        const val ARENA_PROMPT = "请用简洁中文描述图像中可见的物体和整体场景。只描述能够直接观察到的内容，不要猜测；不要读取、转录或解释图像中的文字；不要推断精确位置或距离。尽量列出画面中不同的物体，避免重复。"
    }

    @OptIn(ExperimentalApi::class)
    fun run(spec: ModelSpec, modelFile: File, imageFile: File): ModelResult {
        val started = SystemClock.elapsedRealtime()
        val modelSha = ReportWriter.sha256(modelFile)
        val loadStarted = SystemClock.elapsedRealtime()
        val engineConfig = if (spec.id == "fastvlm05b") {
            EngineConfig(
                modelPath = modelFile.absolutePath,
                backend = Backend.CPU(),
                visionBackend = Backend.GPU()
            )
        } else {
            // Gemma 4 uses the LiteRT-LM EngineConfig defaults without backend overrides.
            EngineConfig(modelPath = modelFile.absolutePath)
        }
        val engine = Engine(engineConfig)
        var conversation: com.google.ai.edge.litertlm.Conversation? = null
        try {
            engine.initialize()
            val loadMs = SystemClock.elapsedRealtime() - loadStarted
            conversation = engine.createConversation()
            val latch = CountDownLatch(1)
            val error = AtomicReference<Throwable?>(null)
            val output = StringBuilder()
            var firstTextMs = -1L
            conversation.sendMessageAsync(
                Contents.of(listOf(Content.ImageFile(imageFile.absolutePath), Content.Text(ARENA_PROMPT))),
                object : MessageCallback {
                    override fun onMessage(message: Message) {
                        val chunk = message.toString()
                        if (chunk.isNotEmpty()) {
                            synchronized(output) {
                                if (firstTextMs < 0 && chunk.isNotBlank()) {
                                    firstTextMs = SystemClock.elapsedRealtime() - started
                                }
                                output.append(chunk)
                            }
                        }
                    }
                    override fun onDone() {
                        latch.countDown()
                    }
                    override fun onError(throwable: Throwable) {
                        error.set(throwable)
                        latch.countDown()
                    }
                }
            )
            if (!latch.await(300, TimeUnit.SECONDS)) {
                throw IllegalStateException("LiteRT-LM 推理等待超时（300 秒）")
            }
            error.get()?.let { throw it }
            val totalMs = SystemClock.elapsedRealtime() - started
            return ModelResult(
                spec = spec,
                modelFile = modelFile,
                modelSha256 = modelSha,
                modelBytes = modelFile.length(),
                loadMs = loadMs,
                inferenceMs = (totalMs - loadMs).coerceAtLeast(0L),
                firstTextMs = firstTextMs,
                backend = if (spec.id == "fastvlm05b") {
                    "LiteRT-LM / model-card Android example: CPU language + GPU vision"
                } else {
                    "LiteRT-LM / EngineConfig defaults: CPU backend, visionBackend unset"
                },
                rawText = synchronized(output) { output.toString() }
            )
        } finally {
            try { conversation?.close() } catch (_: Throwable) {}
            try { engine.close() } catch (_: Throwable) {}
        }
    }
}
