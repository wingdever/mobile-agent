package com.wing.mobileagent.core

import com.wing.mobileagent.agents.AgentProfile
import com.wing.mobileagent.config.Lang
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelJsonTest {
    @Test fun findsTheObjectInsideProseAndFences() {
        val text = "好的，选择如下：\n```json\n{\"agent\":\"record\",\"reason\":\"含时间 {明天}\"}\n```"
        val obj = extractJsonObject(text)!!
        assertEquals("record", obj["agent"]!!.jsonPrimitive.content)
        assertEquals("含时间 {明天}", obj["reason"]!!.jsonPrimitive.content)
    }

    @Test fun skipsBrokenBracesAndReturnsNullWithoutAnObject() {
        assertEquals("main", extractJsonObject("{oops} then {\"agent\":\"main\"}")!!["agent"]!!.jsonPrimitive.content)
        assertNull(extractJsonObject("no json here"))
    }

    @Test fun routerPromptListsEveryCandidateAndTheFallback() {
        val prompt = AgentRouter.systemPrompt(listOf(
            AgentProfile(id = "main", name = "Chat", description = "General chat"),
            AgentProfile(id = "record", name = "Journal", description = "Logs everyday events"),
        ))
        assertTrue(prompt.contains("- main: Chat — General chat"))
        assertTrue(prompt.contains("- record: Journal — Logs everyday events"))
        assertTrue(prompt.contains("main is the last resort"))
        assertTrue(prompt.contains("A very short statement about the user's own state"))
        assertTrue(!prompt.contains("operator"))
        // The Chinese UI gets the Chinese prompt.
        Lang.code = Lang.ZH
        try {
            val zh = AgentRouter.systemPrompt(listOf(AgentProfile(id = "main", name = "对话", description = "通用对话")))
            assertTrue(zh.contains("- main：对话 — 通用对话"))
            assertTrue(zh.contains("main 是最后兜底"))
            assertTrue(zh.contains("只有一两个字的简短陈述"))
        } finally {
            Lang.code = Lang.EN
        }
    }

    @Test fun routerPromptPutsTodosBeforeIdeas() {
        val prompt = AgentRouter.systemPrompt(listOf(
            AgentProfile(id = "main", name = "Chat", description = "General chat"),
            AgentProfile(id = "ideas", name = "Ideas", description = "Ideas to keep"),
            AgentProfile(id = "record", name = "Journal", description = "Events that happened"),
            AgentProfile(id = "todo", name = "Todos", description = "Things to do"),
        ))
        assertTrue(prompt.indexOf("- record:") < prompt.indexOf("- todo:"))
        assertTrue(prompt.indexOf("- todo:") < prompt.indexOf("- ideas:"))
        assertTrue(prompt.indexOf("- ideas:") < prompt.indexOf("- main:"))
    }

    @Test fun routerPromptExplainsTheOperatorWhenOffered() {
        val prompt = AgentRouter.systemPrompt(listOf(
            AgentProfile(id = "main", name = "Chat", description = "General chat"),
            AgentProfile(id = "operator", name = "UI Assistant", description = "Operates the screen"),
        ))
        assertTrue(prompt.contains("- operator: UI Assistant — Operates the screen"))
        assertTrue(prompt.contains("pure screen actions"))
    }
}
