package com.wing.mobileagent.core

import com.wing.mobileagent.agents.AgentProfile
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
            AgentProfile(id = "main", name = "对话", description = "通用对话"),
            AgentProfile(id = "record", name = "日常记录", description = "把日常事件记成带时间的条目"),
        ))
        assertTrue(prompt.contains("- main：对话 — 通用对话"))
        assertTrue(prompt.contains("- record：日常记录 — 把日常事件记成带时间的条目"))
        assertTrue(prompt.contains("不确定时选 main"))
    }
}
