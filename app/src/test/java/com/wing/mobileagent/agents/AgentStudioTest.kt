package com.wing.mobileagent.agents

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.tools.ToolCatalog.ToolInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AgentStudioTest {
    @get:Rule val tmp = TemporaryFolder()

    private val tools = listOf(
        ToolInfo("note_list", "列出", "灵感记忆"),
        ToolInfo("note_delete", "删除", "灵感记忆"),
        ToolInfo("ui_view", "看界面", "界面操作"),
        ToolInfo("ui_act", "操作界面", "界面操作"),
        ToolInfo("app_sessions_trash", "移到回收站", "应用管理"),
        ToolInfo("app_sessions_list", "列出对话", "应用管理"),
    )

    private fun studio(user: File, builtin: File): Pair<AgentStudio, ProfileRegistry> {
        val registry = ProfileRegistry(listOf(DirProfileStore(user), DirProfileStore(builtin)))
        val providers = ProviderRegistry(File(tmp.root, "llm.json"), File(tmp.root, "asr.json"), File(tmp.root, "t9n.json"), File(tmp.root, "web.json"))
        return AgentStudio(user, DirProfileStore(builtin), registry, { tools }, providers, LlmClient()) to registry
    }

    private fun save(studio: AgentStudio, vararg fields: Pair<String, Any>): String {
        val params = buildJsonObject {
            fields.forEach { (k, v) ->
                when (v) {
                    is List<*> -> put(k, buildJsonArray { v.forEach { add(it as String) } })
                    else -> put(k, v as String)
                }
            }
        }
        return studio.save(params)["id"]!!.jsonPrimitive.content
    }

    @Test fun createWritesAProfileTheRegistryReads() {
        val user = tmp.newFolder("user"); val builtin = tmp.newFolder("builtin")
        val (studio, registry) = studio(user, builtin)
        val id = save(studio, "name" to "单词教练", "description" to "背单词", "instructions" to "每次出 5 个词", "tools" to listOf("note_list", "note_delete"))
        assertTrue(id, id.startsWith("agent-"))
        val profile = registry.get(id)
        assertEquals("单词教练", profile.name)
        assertEquals("每次出 5 个词", profile.instructions)
        assertEquals(listOf("note_list", "note_delete"), profile.tools)
        // Destructive tools default to ask; others carry no explicit level.
        assertEquals(mapOf("note_delete" to "ask"), profile.permissions)
        assertFalse(File(user, ".$id.tmp").exists())
    }

    @Test fun asciiNamesGiveReadableIdsWithoutCollisions() {
        val user = tmp.newFolder("user"); val builtin = tmp.newFolder("builtin")
        val (studio, _) = studio(user, builtin)
        assertEquals("word-coach", save(studio, "name" to "Word Coach"))
        assertEquals("word-coach-2", save(studio, "name" to "Word Coach"))
    }

    @Test fun editKeepsFieldsTheFormDoesNotShow() {
        val user = tmp.newFolder("user"); val builtin = tmp.newFolder("builtin")
        File(builtin, "note").mkdirs()
        File(builtin, "note/config.json").writeText("""{"name":"灵感记忆","model":"m1","provider":"p1","persona":"温和","permissions":{"tools":{"note_list":"allow"}}}""")
        File(builtin, "note/tools.json").writeText("""["note_list"]""")
        val (studio, registry) = studio(user, builtin)
        save(studio, "id" to "note", "name" to "我的记忆", "instructions" to "新指令", "tools" to listOf("note_list"))
        val profile = registry.get("note")
        assertEquals("我的记忆", profile.name)
        assertEquals("m1", profile.model.name)
        assertEquals("p1", profile.model.provider)
        assertEquals("温和", profile.persona)
        assertEquals("allow", profile.permissions["note_list"])
        val got = studio.get("note")
        assertTrue(got["builtin"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(got["custom"]!!.jsonPrimitive.content.toBoolean())
        // Deleting the user copy restores the built-in.
        assertEquals("true", studio.delete("note")["restoredBuiltin"]!!.jsonPrimitive.content)
        assertEquals("灵感记忆", registry.get("note").name)
        assertThrows(IllegalArgumentException::class.java) { studio.delete("note") }
    }

    @Test fun rejectsUnknownToolsReservedIdsAndBlankNames() {
        val user = tmp.newFolder("user"); val builtin = tmp.newFolder("builtin")
        val (studio, _) = studio(user, builtin)
        assertThrows(IllegalArgumentException::class.java) { save(studio, "name" to "x", "tools" to listOf("bash")) }
        assertThrows(IllegalArgumentException::class.java) { save(studio, "id" to "auto", "name" to "x") }
        assertThrows(IllegalArgumentException::class.java) { save(studio, "id" to "../x", "name" to "x") }
        assertThrows(IllegalArgumentException::class.java) { save(studio, "name" to "  ") }
    }

    @Test fun toolsThatChangeTheAppAskByDefault() {
        val user = tmp.newFolder("user"); val builtin = tmp.newFolder("builtin")
        val (studio, registry) = studio(user, builtin)
        val id = save(studio, "name" to "Cleaner", "tools" to listOf("app_sessions_trash", "app_sessions_list", "ui_act", "note_list"))
        val levels = registry.get(id).permissions
        assertEquals("ask", levels["app_sessions_trash"])
        assertEquals("ask", levels["ui_act"])
        assertEquals(null, levels["app_sessions_list"])
        assertEquals(null, levels["note_list"])
    }

    @Test fun aliasIdsAreReserved() {
        val user = tmp.newFolder("user"); val builtin = tmp.newFolder("builtin")
        val (studio, _) = studio(user, builtin)
        assertThrows(IllegalArgumentException::class.java) { save(studio, "id" to "chat", "name" to "x") }
        // A name that slugs to "chat" gets another id instead of shadowing main.
        assertEquals("chat-2", save(studio, "name" to "Chat"))
    }

    @Test fun toolListCarriesGroups() {
        val (studio, _) = studio(tmp.newFolder("user"), tmp.newFolder("builtin"))
        val list = studio.toolList()["tools"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("note_list", "note_delete", "ui_view", "ui_act", "app_sessions_trash", "app_sessions_list"), list.map { it["name"]!!.jsonPrimitive.content })
        assertEquals("应用管理", (list.last()["group"] as JsonPrimitive).content)
    }
}
