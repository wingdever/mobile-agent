package com.wing.mobileagent.tools

import com.wing.mobileagent.agents.AgentProfile
import com.wing.mobileagent.agents.DirProfileStore
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.policy.PermissionGate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ToolNamesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** What OpenAI and Anthropic accept for a tool name. */
    private val providerSafe = Regex("^[a-zA-Z0-9_-]{1,64}$")

    @Test fun everyDeclaredToolNameIsProviderSafe() {
        // Names as the tool classes declare them, and as the built-in agents list them.
        val declared = File("src/main/java/com/wing/mobileagent/tools").listFiles()!!
            .filter { it.name.endsWith("Tools.kt") || it.name == "ToolRegistry.kt" }
            .flatMap { f ->
                Regex("""(?:toolSpec|spec)\(\s*"([^"]+)"|put\("name", "([^"]+)"\)""").findAll(f.readText())
                    .map { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }.toList()
            }
        assertTrue("found ${declared.size}", declared.size >= 35)
        File("src/main/assets/agents").listFiles()!!.forEach { dir ->
            File(dir, "tools.json").takeIf { it.exists() }?.let { f ->
                (JsonCodec.json.parseToJsonElement(f.readText()) as JsonArray).forEach { name ->
                    val n = name.jsonPrimitive.content
                    assertTrue("${dir.name}/tools.json: $n is not a declared tool", n in declared)
                }
            }
            val perms = (JsonCodec.json.parseToJsonElement(File(dir, "config.json").readText()) as JsonObject)["permissions"]
            perms?.jsonObject?.get("tools")?.jsonObject?.keys?.forEach { n ->
                assertTrue("${dir.name}/config.json permission: $n is not a declared tool", n in declared)
            }
        }
        declared.forEach { assertTrue("$it must be [a-zA-Z0-9_-]{1,64}", providerSafe.matches(it)) }
        // Every old dotted name maps onto a name that exists now.
        ToolNames.LEGACY.forEach { assertTrue("$it has no successor", ToolNames.canonical(it) in declared) }
    }

    @Test fun oldNamesInTextBecomeNew() {
        assertEquals("app_sessions_rename", ToolNames.canonical("app.sessions.rename"))
        assertEquals("note", ToolNames.group("note_create"))
        assertEquals("web", ToolNames.group("web_search"))
        assertEquals(
            "先用 note_list 查看，再用 note_update；note.title 不是工具，device.fs.read 也不是",
            ToolNames.rewriteText("先用 note.list 查看，再用 note.update；note.title 不是工具，device.fs.read 也不是"),
        )
    }

    @Test fun storedProfilesAndPermissionsCarryOver() {
        // A user profile written before the rename.
        val dir = File(tmp.root, "agents/coach").apply { mkdirs() }
        File(dir, "config.json").writeText("""{"name":"教练","permissions":{"tools":{"note.delete":"ask"}}}""")
        File(dir, "tools.json").writeText("""["note.list","note.delete","note_list"]""")
        val profile = ProfileRegistry(listOf(DirProfileStore(File(tmp.root, "agents")))).get("coach")
        assertEquals(listOf("note_list", "note_delete"), profile.tools)
        assertEquals(mapOf("note_delete" to "ask"), profile.permissions)

        // A session snapshot from before the rename.
        val old = AgentProfile(id = "x", name = "x", tools = listOf("fs.read"), permissions = mapOf("fs.delete" to "allow"),
            instructions = "用 fs.read 读文件")
        val snap = AgentProfile.fromJson(old.toJson())!!
        assertEquals(listOf("fs_read"), snap.tools)
        assertEquals(mapOf("fs_delete" to "allow"), snap.permissions)
        assertEquals("用 fs_read 读文件", snap.instructions)
        assertTrue(snap.usesFiles())

        // permissions.json with a level the user chose under the old name.
        val file = File(tmp.root, "permissions.json")
        file.writeText("""{"default":"allow","tools":{"fs.delete":"allow","note.create":"deny"}}""")
        val gate = PermissionGate(file, ApprovalBus())
        assertEquals("allow", gate.levelFor("fs_delete"))
        assertEquals("deny", gate.levelFor("note_create"))
        assertEquals("ask", gate.levelFor("ui_act")) // template default under the new name
    }
}
