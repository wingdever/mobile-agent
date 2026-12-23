package com.wing.mobileagent.tools

import com.wing.mobileagent.agents.AgentProfile
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.tools.ToolCatalog.Companion.toolName
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The tools declared in assets/tools, checked against themselves, the agents and the code that runs them. */
class ToolDefinitionsTest {
    private val dir = File("src/main/assets/tools")
    private val defs = ToolDefinitions.fromDir(dir)
    private val names = defs.names()

    @Test fun everyFileIsWellFormed() {
        assertTrue("found ${defs.all.size}", defs.all.size >= 38)
        dir.listFiles()!!.filter { it.isDirectory }.forEach { group ->
            group.listFiles()!!.forEach { f ->
                val d = ToolDefinition.parse(f.readText())
                assertEquals("${f.path}: file name", d.name + ".json", f.name)
                assertEquals("${f.path}: folder is the group", group.name, d.group)
                assertEquals("${f.path}: group is the name's first part", ToolNames.group(d.name), d.group)
                assertTrue("${d.name} must be [a-zA-Z0-9_-]{1,64}", ToolNames.PATTERN.matches(d.name))
                assertTrue("${d.name}: mode ${d.mode}", d.mode in setOf("read", "write", "both"))
                assertTrue("${d.name}: description", d.description.isNotBlank())
                assertEquals("${d.name}: parameters.type", "object", d.parameters["type"]?.jsonPrimitive?.content)
                val props = d.parameters["properties"]?.jsonObject?.keys.orEmpty()
                val required = d.parameters["required"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                assertTrue("${d.name}: required $required not all in properties $props", props.containsAll(required))
                d.requires.forEach { assertEquals("${d.name}: unknown grant $it", ToolCatalog.GRANT_FOLDER, it) }
            }
        }
    }

    /** Every declared tool has a handler case in the tool classes, and every case is declared. */
    @Test fun dataAndCodeAgree() {
        val handled = File("src/main/java/com/wing/mobileagent/tools").listFiles()!!
            .filter { it.name.endsWith("Tools.kt") || it.name == "ToolRegistry.kt" }
            .flatMap { f -> Regex("""^\s*"([a-z]+_[a-z_]+)" ->""", RegexOption.MULTILINE).findAll(f.readText()).map { it.groupValues[1] }.toList() }
            .toSet()
        assertEquals("declared but not handled", emptySet<String>(), names - handled)
        assertEquals("handled but not declared", emptySet<String>(), handled - names)
    }

    @Test fun builtInAgentsListDeclaredTools() {
        File("src/main/assets/agents").listFiles()!!.forEach { dir ->
            File(dir, "tools.json").takeIf { it.exists() }?.let { f ->
                (JsonCodec.json.parseToJsonElement(f.readText()) as JsonArray).forEach { name ->
                    val n = name.jsonPrimitive.content
                    assertTrue("${dir.name}/tools.json: $n is not a declared tool", n in names)
                }
            }
            val perms = (JsonCodec.json.parseToJsonElement(File(dir, "config.json").readText()) as JsonObject)["permissions"]
            perms?.jsonObject?.get("tools")?.jsonObject?.keys?.forEach { n ->
                assertTrue("${dir.name}/config.json permission: $n is not a declared tool", n in names)
            }
        }
    }

    @Test fun folderToolsNeedABoundFolder() {
        val catalog = ToolCatalog(defs, NONE(), NONE(), NONE(), NONE(), NONE(), NONE(), NONE())
        val everything = AgentProfile(id = "t", name = "t", tools = names.toList())
        fun offered(root: File?) = catalog.specs(everything, root).mapNotNull { it.toolName() }.filter { it.startsWith("fs_") }.toSet()
        assertEquals(setOf("fs_read", "fs_write", "fs_list"), offered(null))
        assertEquals(defs.inGroup("fs").map { it.name }.toSet(), offered(File("/x")))
        // memory.* comes only with memory across chats, never from a profile.
        assertTrue(catalog.specs(everything, null).none { it.toolName()!!.startsWith("memory_") })
        assertEquals(3, catalog.specs(everything, null, withMemory = true).count { it.toolName()!!.startsWith("memory_") })
    }

    @Test fun groupIsTheFirstPart() {
        assertEquals("ideas", ToolNames.group("ideas_create"))
        assertEquals("app", ToolNames.group("app_sessions_rename"))
        assertEquals("web", ToolNames.group("web_search"))
    }

    /** The handlers are never called here: allocate them without their dependencies. */
    @Suppress("FunctionName", "UNCHECKED_CAST")
    private inline fun <reified T> NONE(): T {
        val f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
        val u = f.get(null)
        return u.javaClass.getMethod("allocateInstance", Class::class.java).invoke(u, T::class.java) as T
    }
}
