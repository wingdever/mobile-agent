package com.wing.mobileagent.core

import com.wing.mobileagent.agents.AgentProfile
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ProviderRegistry
import kotlinx.coroutines.CancellationException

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

    /**
     * [withOperator]: the sender is this app's own composer, so "operate the
     * app" (open a page, flip a switch) is a choice too; the hidden operator
     * profile is offered under its own description.
     */
    suspend fun route(text: String, withOperator: Boolean = false): Route {
        val started = System.currentTimeMillis()
        val input = text.take(MAX_INPUT)
        val visible = profiles.list().filter { !it.hidden }
        val operator = if (withOperator) runCatching { profiles.get(AgentCore.OPERATOR) }.getOrNull() else null
        val candidates = visible + listOfNotNull(operator)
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
        } catch (e: CancellationException) {
            throw e // a stop is not a routing failure: never fall back to main for it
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
            append("各智能体的用途里写了「用于」和「不用于」，按它们判断。\n")
            append("规则：只有当消息明显属于某个专门智能体的用途时才选它；一般问答、闲聊、不确定时选 ")
            append(ProfileRegistry.MAIN).append("。\n")
            if (candidates.any { it.id == AgentCore.OPERATOR }) {
                append("消息是要求操作本应用界面（打开、进入、回到某个页面或会话，切换界面开关）时选 ")
                append(AgentCore.OPERATOR).append("；要改数据或设置内容的不算。\n")
            }
            append("只输出一个 JSON 对象，不要其他文字：{\"agent\":\"<id>\",\"reason\":\"<10 字以内的理由>\"}")
        }
    }
}
