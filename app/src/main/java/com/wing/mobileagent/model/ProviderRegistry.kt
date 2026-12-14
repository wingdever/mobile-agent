package com.wing.mobileagent.model

import com.wing.mobileagent.config.JsonCodec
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

data class ModelTarget(
    val providerName: String,
    val model: String,
    val baseUrl: String,
    val apiKey: String,
    val contextWindow: Int?,
    val reasoningParam: String = "reasoning_effort",
)

class ProviderRegistry(private val file: File) {
    private val json = JsonCodec.json
    private var providers: List<ProviderConfig> = emptyList()

    init {
        load()
    }

    private fun load() {
        if (!file.exists()) {
            providers = defaultProviders()
            save(providers)
            return
        }
        providers = runCatching {
            json.decodeFromString<List<ProviderConfig>>(file.readText())
        }.getOrDefault(emptyList())
    }

    fun list(): List<ProviderConfig> = providers

    fun save(next: List<ProviderConfig>) {
        providers = next
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString<List<ProviderConfig>>(next))
    }

    fun resolve(providerName: String?, modelName: String?): ModelTarget {
        val provider = if (!providerName.isNullOrBlank()) {
            providers.firstOrNull { it.name == providerName }
        } else {
            providers.firstOrNull { p -> p.models.any { m -> m.enabled } }
        } ?: throw IllegalStateException("未配置可用的 provider，请先在设置中填写")

        val model = if (!modelName.isNullOrBlank()) {
            provider.models.firstOrNull { it.name == modelName }
        } else {
            provider.models.firstOrNull { it.enabled }
        } ?: throw IllegalStateException("provider ${provider.name} 没有可用模型")

        val baseUrl = provider.base_url?.trim()?.trimEnd('/')
        if (baseUrl.isNullOrEmpty()) {
            throw IllegalStateException("provider ${provider.name} 缺少 base_url")
        }
        val apiKey = provider.api_key?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            throw IllegalStateException("provider ${provider.name} 缺少 api_key")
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

    private fun defaultProviders(): List<ProviderConfig> = listOf(
        ProviderConfig(
            name = "deepseek",
            base_url = "https://api.deepseek.com",
            api_key = "",
            models = listOf(ModelConfig(name = "deepseek-chat", enabled = true)),
        ),
    )
}
