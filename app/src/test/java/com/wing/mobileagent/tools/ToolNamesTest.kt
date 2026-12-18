package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ToolNamesTest {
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
        declared.forEach { assertTrue("$it must be [a-zA-Z0-9_-]{1,64}", ToolNames.PATTERN.matches(it)) }
    }

    @Test fun groupIsTheFirstPart() {
        assertEquals("note", ToolNames.group("note_create"))
        assertEquals("app", ToolNames.group("app_sessions_rename"))
        assertEquals("web", ToolNames.group("web_search"))
    }
}
