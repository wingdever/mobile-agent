package com.wing.mobileagent.core

import com.wing.mobileagent.agents.AgentProfile
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ProviderRegistry

/**
 * Picks which agent should own a new conversation from its first message.
 * Candidates are the visible profiles, described by their own name and
 * description, so a new agent is routable as soon as it exists. Anything
 * uncertain or malformed falls back to main: routing never fails a send.
 */
class AgentRouter(
    private val providers: ProviderRegistry,
    private val llm: LlmClient,
    private val profiles: ProfileRegistry,
) {
    /**
     * The decision and what it was made from. [routed] is false when the
     * router fell back to main; [reason] then says why.
     */
    data class Route(
        val profile: AgentProfile,
        val reason: String,
        val routed: Boolean,
        val text: String,
        val candidates: List<String>,
        val model: String?,
        val latencyMs: Long,
    )

    suspend fun route(text: String): Route {
        val started = System.currentTimeMillis()
        val input = text.take(MAX_INPUT)
        val candidates = profiles.list().filter { !it.hidden }
        val ids = candidates.map { it.id }
        val main = candidates.firstOrNull { it.id == ProfileRegistry.MAIN } ?: profiles.get(ProfileRegistry.MAIN)
        var model: String? = null
        fun result(profile: AgentProfile, reason: String, routed: Boolean) =
            Route(profile, reason, routed, input, ids, model, System.currentTimeMillis() - started)

        if (text.isBlank()) return result(main, "消息为空", false)
        if (candidates.size <= 1) return result(main, "只有一个可选智能体", false)
        val answer = try {
            val target = providers.resolve(null, null)
            model = "${target.providerName}/${target.model}"
            llm.askJson(target, systemPrompt(candidates), input)
        } catch (e: Exception) {
            return result(main, "路由失败：${e.message ?: e::class.java.simpleName}".take(80), false)
        }
        val id = answer?.string("agent")?.trim()
            ?: return result(main, "模型未给出有效选择", false)
        val chosen = candidates.firstOrNull { it.id == id }
            ?: return result(main, "未知智能体：${id.take(32)}", false)
        return result(chosen, answer.string("reason").orEmpty().trim().take(40), true)
    }

    companion object {
        private const val MAX_INPUT = 2000

        fun systemPrompt(candidates: List<AgentProfile>): String = buildString {
            append("你是消息路由器：为用户的这条消息选择最合适的一个智能体来处理。\n")
            append("可选智能体（id：名称 — 用途）：\n")
            candidates.forEach { p ->
                append("- ").append(p.id).append("：").append(p.name)
                if (p.description.isNotBlank()) append(" — ").append(p.description)
                append('\n')
            }
            append("规则：只有当消息明显属于某个专门智能体的用途时才选它；一般问答、闲聊、不确定时选 ")
            append(ProfileRegistry.MAIN).append("。\n")
            append("只输出一个 JSON 对象，不要其他文字：{\"agent\":\"<id>\",\"reason\":\"<10 字以内的理由>\"}")
        }
    }
}
