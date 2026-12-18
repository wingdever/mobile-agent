package com.wing.mobileagent.model

import com.wing.mobileagent.config.tr
import kotlinx.serialization.Serializable

@Serializable
data class ProviderPreset(
    val type: String,
    val name: String,
    val displayName: String,
    val base_url: String,
    val model: String,
    val language: String? = null,
)

// Built-in provider presets, aligned with the agent project's
// providers/{llm,asr,t9n}/ adapters. Kept as a separate copy on both sides;
// adding a vendor requires updating both lists.
object ProviderPresets {
    private val presets get() = listOf(
        ProviderPreset("llm", "deepseek", "DeepSeek", "https://api.deepseek.com", "deepseek-flash"),
        ProviderPreset("llm", "radeon", "AMD Radeon", "https://developer.amd.com.cn/radeon/api/v1", "Clef"),
        ProviderPreset("llm", "xf-yun", tr("讯飞星火", "iFlytek Spark"), "https://maas-api.cn-huabei-1.xf-yun.com/v2", "spark-x2.6-4b"),
        ProviderPreset("asr", "silicon-flow", tr("硅基流动", "SiliconFlow"), "https://api.siliconflow.cn/v1", "FunAudioLLM/SenseVoiceSmall"),
        ProviderPreset("web", "bocha", tr("博查", "Bocha"), "https://api.bochaai.com/v1", "bocha"),
        ProviderPreset("web", "tavily", "Tavily", "https://api.tavily.com", "tavily"),
        ProviderPreset("web", "brave", "Brave Search", "https://api.search.brave.com/res/v1", "brave"),
        ProviderPreset("t9n", "bilibili", tr("哔哩哔哩", "Bilibili"), "https://index-translate.bilibili.com/v1", "Index-Translate-35B-A3B"),
    )

    fun forType(type: String): List<ProviderPreset> = presets.filter { it.type == type }
}
