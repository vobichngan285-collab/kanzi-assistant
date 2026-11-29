package com.vobich.bluestar.cloudprobe

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences

/** Cloud text cleanup panel. Provider endpoints and model IDs are preconfigured. */
object OcrCloudPanel {
    const val MODEL_QWEN_37 = "qwen3.7-flash"
    const val MODEL_QWEN_38 = "qwen3.8-flash"
    const val MODEL_DOUBAO_LITE = "doubao-seed-2-1-lite-260915"
    private const val PREF = "ocr_cloud_panel"
    private const val TASK = "按正常阅读顺序整理以下文字，纠正明显错字，保留原文，不增删内容。仅输出整理后的正文。"
    private const val KEY_QWEN_37 = "profile_qwen37"
    private const val KEY_QWEN_38 = "profile_qwen38"
    private const val KEY_DOUBAO = "profile_doubao_lite"
    private const val SELECTED_MODEL = "selected_model"

    private fun prefs(c: Context): SharedPreferences = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = prefs(c).getBoolean("enabled", false)
    fun setEnabled(c: Context, value: Boolean) { prefs(c).edit().putBoolean("enabled", value).apply() }

    fun selectedModel(c: Context): String =
        prefs(c).getString(SELECTED_MODEL, MODEL_QWEN_38) ?: MODEL_QWEN_38

    fun modelName(model: String): String = when (model) {
        MODEL_QWEN_37 -> "千问 3.7 Flash"
        MODEL_QWEN_38 -> "千问 3.8 Flash"
        MODEL_DOUBAO_LITE -> "豆包 Seed 2.1 Lite"
        else -> "千问 3.8 Flash"
    }

    private fun profilePref(model: String): String = when (model) {
        MODEL_QWEN_37 -> KEY_QWEN_37
        MODEL_QWEN_38 -> KEY_QWEN_38
        MODEL_DOUBAO_LITE -> KEY_DOUBAO
        else -> KEY_QWEN_38
    }

    private fun profileId(c: Context, model: String): String =
        prefs(c).getString(profilePref(model), "") ?: ""

    private fun profile(c: Context, model: String): CloudProviderStore.Profile? {
        val id = profileId(c, model)
        if (id.isEmpty()) return null
        return CloudProviderStore.find(c, id)
    }

    private fun active(c: Context): String = profileId(c, selectedModel(c))

    fun description(c: Context): String {
        val model = selectedModel(c)
        return modelName(model) + if (profile(c, model) == null) " · 未配置" else " · 已配置"
    }

    fun selectModel(c: Context, model: String) {
        if (model != MODEL_QWEN_37 && model != MODEL_QWEN_38 && model != MODEL_DOUBAO_LITE) return
        prefs(c).edit().putString(SELECTED_MODEL, model).apply()
        val id = profileId(c, model)
        if (id.isNotEmpty() && CloudProviderStore.find(c, id) != null) {
            CloudProviderStore.select(c, CloudProviderStore.VISION, id)
            CloudProviderStore.select(c, CloudProviderStore.OCR, id)
        }
    }

    private fun saveProfile(c: Context, modelId: String, name: String, endpoint: String,
                            key: String, stream: Boolean): CloudProviderStore.Profile {
        val oldId = profileId(c, modelId)
        val old = if (oldId.isEmpty()) null else CloudProviderStore.find(c, oldId)
        val raw = CloudProviderStore.Profile(
            old?.id ?: "", name, endpoint, modelId, CloudProviderStore.CHAT, stream
        )
        val saved = CloudProviderStore.save(c, raw, key)
        prefs(c).edit().putString(profilePref(modelId), saved.id).apply()
        if (modelId == MODEL_QWEN_37 || modelId == MODEL_QWEN_38) {
            CloudModelOptions.saveThinking(c, CloudProviderStore.VISION, saved.id, modelId,
                prefs(c).getBoolean("thinking_" + modelId, false))
        }
        return saved
    }

    fun saveQwenKey(c: Context, key: String) {
        require(key.isNotBlank()) { "API Key 不能为空" }
        val stream = streamingEnabled(c)
        saveProfile(c, MODEL_QWEN_37, "千问 3.7 Flash", CloudProviderStore.BAILIAN_URL, key, stream)
        saveProfile(c, MODEL_QWEN_38, "千问 3.8 Flash", CloudProviderStore.BAILIAN_URL, key, stream)
        selectModel(c, selectedModel(c))
    }

    fun saveDoubaoKey(c: Context, key: String) {
        require(key.isNotBlank()) { "API Key 不能为空" }
        saveProfile(c, MODEL_DOUBAO_LITE, "豆包 Seed 2.1 Lite",
            "https://ark.cn-beijing.volces.com/api/v3/chat/completions", key, streamingEnabled(c))
        selectModel(c, selectedModel(c))
    }

    fun qwenKeyConfigured(c: Context): Boolean =
        configured(c, MODEL_QWEN_37) || configured(c, MODEL_QWEN_38)

    fun doubaoKeyConfigured(c: Context): Boolean = configured(c, MODEL_DOUBAO_LITE)

    private fun configured(c: Context, model: String): Boolean {
        val p = profile(c, model) ?: return false
        return runCatching {
            CloudProviderStore.resolveFor(c, CloudProviderStore.VISION, p.id, "").key.isNotEmpty()
        }.getOrDefault(false)
    }

    fun streamingEnabled(c: Context): Boolean {
        val model = selectedModel(c)
        val p = profile(c, model)
        return p?.stream ?: prefs(c).getBoolean("stream_default", true)
    }

    fun setStreamingEnabled(c: Context, enabled: Boolean) {
        prefs(c).edit().putBoolean("stream_default", enabled).apply()
        val model = selectedModel(c)
        val old = profile(c, model) ?: return
        val updated = CloudProviderStore.Profile(old.id, old.name, old.url, old.model, old.protocol, enabled)
        runCatching { CloudProviderStore.save(c, updated, "") }
    }

    fun thinkingAvailable(c: Context): Boolean =
        selectedModel(c) == MODEL_QWEN_37 || selectedModel(c) == MODEL_QWEN_38

    fun thinkingEnabled(c: Context): Boolean {
        val model = selectedModel(c)
        val p = profile(c, model) ?: return prefs(c).getBoolean("thinking_" + model, false)
        return CloudModelOptions.get(c, CloudProviderStore.VISION, p.id, p.model).thinking
    }

    fun setThinkingEnabled(c: Context, enabled: Boolean) {
        val model = selectedModel(c)
        prefs(c).edit().putBoolean("thinking_" + model, enabled).apply()
        val p = profile(c, model) ?: return
        CloudModelOptions.saveThinking(c, CloudProviderStore.VISION, p.id, p.model, enabled)
    }

    fun show(a: Activity, changed: () -> Unit) {
        a.startActivity(Intent(a, CloudSettingsActivity::class.java))
    }

    // Never persist credentials or raw endpoint URLs embedded in transport errors.
    fun safeError(message:String,key:String=""):String = ArkOcrPolicy.safe(message,key)
        .replace(Regex("(?i)https?://[^\\s]+"),"[接口地址]")
        .replace(Regex("(?i)Bearer\\s+[^\\s]+"),"Bearer [REDACTED]")
    class Request {
        private val cancel = CloudVisionClient.Cancellation()
        fun cancel() { cancel.cancel() }

        fun run(c: Context, text: String, onRequest: (String) -> Unit = {}, onDiagnostic: (String) -> Unit = {}, onPart: (String) -> Unit): Result {
            require(text.isNotBlank()) { "没有可上传的本地文字" }
            val id = active(c)
            onDiagnostic("CLOUD_CONFIG model="+selectedModel(c)+" profile_present="+id.isNotEmpty())
            require(id.isNotEmpty()) { "请先填写所选服务商的 API Key" }
            val cfg = try { CloudProviderStore.resolveFor(c, CloudProviderStore.VISION, id, "") } catch(e:Exception){ throw IllegalStateException("所选服务商配置或密钥不可用，请重新填写 API Key") }
            val instruction = prefs(c).getString("task", TASK).orEmpty().ifBlank { TASK }
            cancel.setDiagnostic { event -> onDiagnostic(safeError(event,cfg.key)) }
            try {
                val prompt = instruction + "\n\n" + text
                onRequest(prompt)
                val result = CloudVisionClient.organizeOcr(prompt, cfg, null, cancel) { part ->
                    onPart(part)
                }
                return Result(result.text, result.model, result.requestBytes, result.promptTokens,
                    result.completionTokens, result.networkMs, result.firstTextMs, result.firstSpeakableMs)
            } catch (error: Exception) {
                throw IllegalStateException(error.javaClass.simpleName+": "+safeError(error.message ?: "云端请求失败", cfg.key))
            }
        }
    }

    data class Result(
        val text: String, val model: String, val bytes: Int, val inputTokens: Int,
        val outputTokens: Int, val networkMs: Long, val firstTextMs: Long,
        val firstSpeakableMs: Long
    )
}
