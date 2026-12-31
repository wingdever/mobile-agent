package com.wing.mobileagent.core

import com.wing.mobileagent.agents.AgentProfile
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.tr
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
    suspend fun route(text: String, withOperator: Boolean = false, pageContext: String? = null): Route {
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

        if (text.isBlank()) return result(main, tr("消息为空", "empty message"), false)
        if (candidates.size <= 1) return result(main, tr("只有一个可选智能体", "only one agent to choose from"), false)
        val answer = try {
            val target = providers.resolve(null, null)
            model = "${target.providerName}/${target.model}"
            llm.askJson(target, systemPrompt(candidates, pageContext), input)
        } catch (e: CancellationException) {
            throw e // a stop is not a routing failure: never fall back to main for it
        } catch (e: Exception) {
            return result(main, tr("路由失败：${e.message ?: e::class.java.simpleName}", "routing failed: ${e.message ?: e::class.java.simpleName}").take(80), false)
        }
        val id = answer?.string("agent")?.trim()
            ?: return result(main, tr("模型未给出有效选择", "the model gave no valid choice"), false)
        val chosen = candidates.firstOrNull { it.id == id }
            ?: return result(main, tr("未知智能体：${id.take(32)}", "unknown agent: ${id.take(32)}"), false)
        return result(chosen, answer.string("reason").orEmpty().trim().take(40), true)
    }

    companion object {
        private const val MAX_INPUT = 2000

        /** Routing priority, highest first. The manager ranks above the operator; main is the last resort. */
        private val PRIORITY = listOf("record", "todo", "ideas", "manager", "operator", "workspace", "translator", "ssh")

        private fun rank(id: String): Int = when (id) {
            ProfileRegistry.MAIN -> Int.MAX_VALUE
            else -> PRIORITY.indexOf(id).let { if (it >= 0) it else PRIORITY.size }
        }

        /** User-created agents sit between the built-ins and main, in id order. */
        private fun ordered(candidates: List<AgentProfile>): List<AgentProfile> =
            candidates.sortedWith(compareBy({ rank(it.id) }, { it.id }))

        fun systemPrompt(candidates: List<AgentProfile>, pageContext: String? = null): String = buildString {
            val main = ProfileRegistry.MAIN
            val operator = AgentCore.OPERATOR
            val manager = "manager"
            append(tr("你是消息路由器：为用户的这条消息选择最合适的一个智能体来处理。\n", "You are a message router: pick the one agent best suited to handle the user's message.\n"))
            append(tr("候选智能体按优先级从高到低排列（id：名称 — 用途）：\n", "Agents are listed in priority order, highest first (id: name — purpose):\n"))
            ordered(candidates).forEach { p ->
                append("- ").append(p.id).append(tr("：", ": ")).append(p.name)
                if (p.description.isNotBlank()) append(" — ").append(p.description)
                append('\n')
            }
            append(tr("各智能体的用途里写了「用于」和「不用于」，按它们判断。\n", "Each purpose says what the agent is for and not for; decide by those.\n"))
            append(tr("规则：\n", "Rules:\n"))
            append(tr(
                "1. 从上到下检查，选第一个用途与消息匹配的智能体；前面的匹配后不再考虑后面的。\n",
                "1. Check the list from top to bottom and choose the first agent whose purpose matches; once an earlier one matches, ignore the rest.\n",
            ))
            append(tr(
                "2. $main 是最后兜底：只有其他智能体的用途都不匹配时才选它。一般问答、闲聊或不确定，不能成为跳过已匹配专门智能体的理由。\n",
                "2. $main is the last resort: choose it only when no other agent's purpose matches. General questions, small talk or uncertainty are not reasons to skip a matching specialized agent.\n",
            ))
            append(tr(
                "3. 只有一两个字的简短陈述，只要是在说用户自己的状态或动态，仍按用途匹配专门智能体（如报个状态交给日常记录），不因像打招呼而选 $main。\n",
                "3. A very short statement about the user's own state or activity still counts as a match for the specialized agent (e.g. a status update goes to Journal); do not pick $main just because it looks like a greeting.\n",
            ))
            if (candidates.any { it.id == operator }) {
                append(tr(
                    "4. 应用管家排在界面助手之前：两者都能处理时（如改设置）选管家；打开页面、回到某个会话、切换界面开关这类纯界面操作只有界面助手能做，选界面助手。\n",
                    "4. The App Manager ranks above the UI Assistant: when both could handle a message (e.g. changing a setting), choose the manager; pure screen actions (opening a page, returning to a chat, flipping a screen switch) are only possible for the UI Assistant, so choose it for those.\n",
                ))
            }
            if (!pageContext.isNullOrBlank()) {
                append(tr(
                    "用户消息来自应用内某个管理页面的底部输入框，发起时的页面上下文如下：\n$pageContext\n" +
                        "判断意图时参考它：用户想了解、介绍或操作这个页面相关的内容（如「介绍一下当前页面」「这个页面怎么用」），选 $manager；" +
                        "用户要打开页面、切换界面开关或返回某个界面，选 $operator。\n",
                    "The user message came from a management page's bottom composer. Page context at send time:\n$pageContext\n" +
                        "Use it to read intent: for understanding, introducing or working with that page (e.g. \"introduce this page\"), choose $manager; " +
                        "for opening pages, flipping screen switches or going back, choose $operator.\n",
                ))
            }
            append(tr(
                "只输出一个 JSON 对象，不要其他文字：{\"agent\":\"<id>\",\"reason\":\"<10 字以内的理由>\"}",
                "Output only one JSON object and nothing else: {\"agent\":\"<id>\",\"reason\":\"<reason, under 8 words>\"}",
            ))
        }
    }
}
