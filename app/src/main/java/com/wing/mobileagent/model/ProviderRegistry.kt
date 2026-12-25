package com.wing.mobileagent.model

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File

@Serializable
data class ModelConfig(
    val name: String,
    val enabled: Boolean = false,
    val context_window: Int? = null,
    val fee: String? = null,
)

@Serializable
data class ProviderConfig(
    val name: String,
    val base_url: String? = null,
    val api_key: String? = null,
    val description: String? = null,
    val reasoning_param: String? = null,
    val models: List<ModelConfig> = emptyList(),
)

@Serializable
data class AsrProviderConfig(
    val name: String,
    val base_url: String? = null,
    val api_key: String? = null,
    val model: String? = null,
    val language: String? = null,
    val description: String? = null,
)

@Serializable
data class T9nProviderConfig(
    val name: String,
    val base_url: String? = null,
    val api_key: String? = null,
    val models: List<ModelConfig> = emptyList(),
    val description: String? = null,
)

/**
 * A web service for the web tools (provider type "web", agent-specs v2
 * config/web.md). `model` names its API, not a model: tavily, bocha, brave or searxng.
 */
@Serializable
data class WebProviderConfig(
    val name: String,
    val base_url: String? = null,
    val api_key: String? = null,
    val model: String? = null,
    val description: String? = null,
)

data class SearchTarget(val kind: String, val baseUrl: String, val apiKey: String)

data class ModelTarget(
    val providerName: String,
    val model: String,
    val baseUrl: String,
    val apiKey: String,
    val contextWindow: Int?,
    val reasoningParam: String = "reasoning_effort",
)

data class AsrTarget(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val language: String?,
)

data class T9nTarget(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
)

class ProviderRegistry(
    private val llmFile: File,
    private val asrFile: File,
    private val t9nFile: File,
    private val webFile: File,
) {
    private val json = JsonCodec.json

    private inline fun <reified T> loadList(file: File, default: List<T> = emptyList()): List<T> {
        if (!file.exists()) return default
        return runCatching { json.decodeFromString<List<T>>(file.readText()) }.getOrDefault(emptyList())
    }

    private inline fun <reified T> saveList(file: File, list: List<T>) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(list))
    }

    fun listLlm(): List<ProviderConfig> = loadList(llmFile)

    fun listAsr(): List<AsrProviderConfig> = loadList(asrFile)

    fun listT9n(): List<T9nProviderConfig> = loadList(t9nFile)

    fun saveLlm(list: List<ProviderConfig>) = saveList(llmFile, list)

    fun saveAsr(list: List<AsrProviderConfig>) = saveList(asrFile, list)

    fun saveT9n(list: List<T9nProviderConfig>) = saveList(t9nFile, list)

    fun listWeb(): List<WebProviderConfig> = loadList(webFile)

    fun saveWeb(list: List<WebProviderConfig>) = saveList(webFile, list)

    /** The first usable search service. SearXNG needs no key; the others do. */
    fun resolveSearch(): SearchTarget {
        val provider = listWeb().firstOrNull { p ->
            !p.base_url.isNullOrBlank() && (p.kind() == "searxng" || !p.api_key.isNullOrBlank())
        } ?: throw IllegalStateException(tr("未配置搜索服务，请在 设置 › Provider 配置 › WEB 添加并填写 API Key", "No search service set up; add one with its API key under Settings › Providers › WEB"))
        return SearchTarget(provider.kind(), provider.base_url!!.trim().trimEnd('/'), provider.api_key?.trim().orEmpty())
    }

    private fun WebProviderConfig.kind(): String = (model ?: name).trim().lowercase()

    fun resolve(providerName: String?, modelName: String?): ModelTarget {
        val provider = if (!providerName.isNullOrBlank()) {
            listLlm().firstOrNull { it.name == providerName }
        } else {
            listLlm().firstOrNull { p -> p.models.any { m -> m.enabled } }
        } ?: throw IllegalStateException(tr("未配置可用的 LLM provider，请先在设置中填写", "No usable LLM provider; set one up in Settings first"))

        val model = if (!modelName.isNullOrBlank()) {
            provider.models.firstOrNull { it.name == modelName }
        } else {
            provider.models.firstOrNull { it.enabled }
        } ?: throw IllegalStateException(tr("provider ${provider.name} 没有可用模型", "provider ${provider.name} has no enabled model"))

        val baseUrl = provider.base_url?.trim()?.trimEnd('/')
        if (baseUrl.isNullOrEmpty()) {
            throw IllegalStateException(tr("provider ${provider.name} 缺少 base_url", "provider ${provider.name} has no base_url"))
        }
        val apiKey = provider.api_key?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            throw IllegalStateException(tr("provider ${provider.name} 缺少 api_key", "provider ${provider.name} has no api_key"))
        }
        return ModelTarget(
            providerName = provider.name,
            model = model.name,
            baseUrl = baseUrl,
            apiKey = apiKey,
            contextWindow = model.context_window,
            reasoningParam = provider.reasoning_param?.takeIf { it.isNotBlank() } ?: "reasoning_effort",
        )
    }

    fun resolveAsr(providerName: String?): AsrTarget {
        val provider = if (!providerName.isNullOrBlank()) {
            listAsr().firstOrNull { it.name == providerName }
        } else {
            listAsr().firstOrNull { !it.model.isNullOrBlank() }
        } ?: throw IllegalStateException(tr("未配置 ASR provider，请先在设置中添加 ASR Provider", "No ASR provider; add one in Settings first"))

        val model = provider.model?.trim()
        if (model.isNullOrEmpty()) {
            throw IllegalStateException(tr("ASR provider ${provider.name} 缺少 model", "ASR provider ${provider.name} has no model"))
        }
        val baseUrl = provider.base_url?.trim()?.trimEnd('/')
        if (baseUrl.isNullOrEmpty()) {
            throw IllegalStateException(tr("ASR provider ${provider.name} 缺少 base_url", "ASR provider ${provider.name} has no base_url"))
        }
        val apiKey = provider.api_key?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            throw IllegalStateException(tr("ASR provider ${provider.name} 缺少 api_key", "ASR provider ${provider.name} has no api_key"))
        }
        return AsrTarget(
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            language = provider.language?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    fun resolveT9n(providerName: String?): T9nTarget {
        val provider = if (!providerName.isNullOrBlank()) {
            listT9n().firstOrNull { it.name == providerName }
        } else {
            listT9n().firstOrNull { p -> p.models.any { it.enabled } }
        } ?: throw IllegalStateException(tr("未配置 T9N provider，请先在设置中添加 T9N Provider", "No T9N provider; add one in Settings first"))

        val model = provider.models.firstOrNull { it.enabled }?.name?.trim()
        if (model.isNullOrEmpty()) {
            throw IllegalStateException(tr("T9N provider ${provider.name} 没有可用模型", "T9N provider ${provider.name} has no enabled model"))
        }
        val baseUrl = provider.base_url?.trim()?.trimEnd('/')
        if (baseUrl.isNullOrEmpty()) {
            throw IllegalStateException(tr("T9N provider ${provider.name} 缺少 base_url", "T9N provider ${provider.name} has no base_url"))
        }
        val apiKey = provider.api_key?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            throw IllegalStateException(tr("T9N provider ${provider.name} 缺少 api_key", "T9N provider ${provider.name} has no api_key"))
        }
        return T9nTarget(baseUrl = baseUrl, apiKey = apiKey, model = model)
    }

}
