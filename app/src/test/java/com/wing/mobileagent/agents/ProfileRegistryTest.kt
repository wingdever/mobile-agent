package com.wing.mobileagent.agents

import com.wing.mobileagent.config.Lang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProfileRegistryTest {
    @get:Rule val tmp = TemporaryFolder()

    // The profiles that ship in the APK, read straight from src/main/assets.
    private val shipped = DirProfileStore(File("src/main/assets/agents"))

    private fun profile(root: File, id: String, files: Map<String, String>) {
        val dir = File(root, id).apply { mkdirs() }
        files.forEach { (name, text) -> File(dir, name).writeText(text) }
    }

    @Test fun shippedProfilesParseAndMainComesFirst() {
        val profiles = ProfileRegistry(listOf(shipped)).list()
        assertEquals(listOf("main", "ideas", "manager", "operator", "record", "ssh", "todo", "translator", "workspace"), profiles.map { it.id })
        // The UI assistant ships hidden: out of the grid and out of routing.
        assertEquals(listOf("operator"), profiles.filter { it.hidden }.map { it.id })
        assertEquals(listOf("ui_view", "ui_act"), profiles.first { it.id == "operator" }.tools)
    }

    @Test fun shippedPromptsMatchTheTextThatWasHardcoded() {
        // The Chinese text, unchanged since it was hardcoded; English is checked in BackendI18nTest.
        Lang.code = Lang.ZH
        val registry = ProfileRegistry(listOf(shipped))
        val ideas = try { registry.get("ideas") } finally { Lang.code = Lang.EN }
        assertEquals(
            "你在帮用户记录灵感记忆。用户会告诉你想要记住的内容，把它整理成一条标题加简短描述。" +
                "先用 ideas_list 查看已有笔记：同一主题已有笔记时用 ideas_update 更新它，否则用 ideas_create 新建。" +
                "用户明确要求删除时用 ideas_delete，其余情况不要删除。" +
                "title 用 1 到 3 个小写英文单词，单词之间用 '-' 连接，例如 weekly-report-style。" +
                "description 只写用户想记住的内容。写好后用一句话向用户确认。",
            ideas.systemPrompt(),
        )
        assertEquals("ask", ideas.permissions["ideas_delete"])
        assertEquals("allow", ideas.permissions["ideas_create"])
        assertEquals(
            "你在帮用户记录日常。用户说的话就是一条事件正文，用 record_add 新增；" +
                "记录时刻由系统自动生成，不要编造或复述时间。" +
                "用户要求修改或删除某条记录时，先用 record_list 找到目标 id，再用 record_update 修改正文或 record_delete 删除；" +
                "其余情况不要删除。record_update 只改正文，记录时刻不变。写好后用一句话向用户确认。",
            try { Lang.code = Lang.ZH; registry.get("record").systemPrompt() } finally { Lang.code = Lang.EN },
        )
        // main is plain chat: no system prompt and no tools; files belong to workspace.
        val main = registry.get("chat")
        assertEquals("main", main.id)
        assertEquals("", main.systemPrompt())
        assertTrue(main.tools.isEmpty())
        assertFalse(main.usesFiles())
        assertTrue(registry.get("workspace").usesFiles())
        assertFalse(registry.get("record").usesFiles())
        // The manager reads the app guide without asking.
        assertEquals("allow", registry.get("manager").permissions["app_guide"])
        assertTrue("app_guide" in registry.get("manager").tools)
    }

    @Test fun todoAndIdeasSplitByExecutionIntent() {
        val en = ProfileRegistry(listOf(shipped))
        assertTrue("building a reading app" in en.get("todo").description)
        assertTrue("no action to take" in en.get("ideas").description)
        assertTrue("things the user wants or plans to do" in en.get("ideas").description)
        Lang.code = Lang.ZH
        try {
            val zh = ProfileRegistry(listOf(shipped))
            assertTrue("想做一个读书 App" in zh.get("todo").description)
            assertTrue("想做、打算做的事" in zh.get("ideas").description)
            assertTrue("不指向执行" in zh.get("ideas").description)
        } finally {
            Lang.code = Lang.EN
        }
    }

    @Test fun userFolderReplacesBuiltInAndAddsNewAgents() {
        val user = tmp.newFolder("user")
        profile(user, "ideas", mapOf("config.json" to """{"name":"我的笔记","identity":"你是笔记助手"}"""))
        profile(user, "writer", mapOf(
            "config.json" to """{"name":"写作","provider":"deepseek","model":"deepseek-chat","effort":"high"}""",
            "prompt" to "  写短句。\n",
            "tools.json" to """["fs_read","fs_write"]""",
        ))
        val registry = ProfileRegistry(listOf(DirProfileStore(user), shipped))

        val ideas = registry.get("ideas")
        assertEquals("我的笔记", ideas.name)
        assertEquals("你是笔记助手", ideas.systemPrompt())
        assertEquals("no tools.json in the user folder means no tools", emptyList<String>(), ideas.tools)

        val writer = registry.get("writer")
        assertEquals("写短句。", writer.instructions)
        assertEquals(ProfileModel("deepseek", "deepseek-chat", "high"), writer.model)
        assertEquals(listOf("fs_read", "fs_write"), writer.tools)
        assertEquals(listOf("main", "ideas", "manager", "operator", "record", "ssh", "todo", "translator", "workspace", "writer"), registry.list().map { it.id })
    }

    @Test fun permissionsAcceptBothShapesAndFailClosed() {
        val user = tmp.newFolder("user")
        profile(user, "a", mapOf("config.json" to """{"permissions":{"tools":{"x":"allow","y":"bogus"}}}"""))
        profile(user, "b", mapOf("config.json" to """{"permissions":{"tools":[{"name":"x","permission":"deny"},{"name":"y"}]}}"""))
        val registry = ProfileRegistry(listOf(DirProfileStore(user)))
        assertEquals(mapOf("x" to "allow", "y" to "ask"), registry.get("a").permissions)
        assertEquals(mapOf("x" to "deny", "y" to "ask"), registry.get("b").permissions)
    }

    @Test fun identityPersonaInstructionsJoinInAgentOrder() {
        val p = AgentProfile(id = "p", name = "p", identity = "I", persona = " ", instructions = "R")
        assertEquals("I\n\nR", p.systemPrompt())
    }

    @Test fun unknownOrInvalidIdsFailClosed() {
        val registry = ProfileRegistry(listOf(shipped))
        listOf("nope", "../main", "Main").forEach { id ->
            val failed = runCatching { registry.get(id) }.isFailure
            assertTrue("$id must not resolve", failed)
        }
    }

    @Test fun snapshotRoundTrips() {
        val ideas = ProfileRegistry(listOf(shipped)).get("ideas")
        assertEquals(ideas, AgentProfile.fromJson(ideas.toJson()))
    }
}
