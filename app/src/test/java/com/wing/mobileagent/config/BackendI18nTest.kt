package com.wing.mobileagent.config

import com.wing.mobileagent.agents.AssetProfileStore
import com.wing.mobileagent.agents.DirProfileStore
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.tools.ToolDefinitions
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The backend speaks the UI language: Kotlin text goes through tr(zh, en),
 * and the model-facing assets (tools, built-in agents, app guide) are English
 * with a Chinese copy beside each text.
 */
class BackendI18nTest {
    private val main = File("src/main")
    private val cjk = Regex("[\\u4e00-\\u9fff]")

    @After fun reset() { Lang.code = Lang.EN }

    @Test fun trFollowsTheLanguage() {
        assertEquals("en", tr("中", "en"))
        Lang.code = Lang.ZH
        assertEquals("中", tr("中", "en"))
    }

    /** Every Chinese literal in main code is the first argument of tr(); the second has none. */
    @Test fun kotlinChineseGoesThroughTr() {
        val problems = mutableListOf<String>()
        main.resolve("java").walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            Scanner(file.readText()).literals().filter { cjk.containsMatchIn(it.text) }.forEach { lit ->
                when {
                    lit.trArg == 1 -> problems += "${file.name}:${lit.line}: Chinese in the English argument: ${lit.text.take(60)}"
                    lit.trArg != 0 && !lit.zhConstant -> problems += "${file.name}:${lit.line}: ${lit.text.take(60)}"
                }
            }
        }
        assertTrue("Chinese outside tr(zh, en):\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun toolDescriptionsComeInBothLanguages() {
        val problems = mutableListOf<String>()
        main.resolve("assets/tools").walkTopDown().filter { it.extension == "json" }.forEach { file ->
            fun check(e: JsonElement, path: String) {
                when (e) {
                    is JsonObject -> {
                        (e["description"] as? JsonPrimitive)?.content?.let { en ->
                            if (cjk.containsMatchIn(en)) problems += "${file.name}$path: description is not English"
                            val zh = e["description_zh"]?.jsonPrimitive?.content
                            if (zh == null || !cjk.containsMatchIn(zh)) problems += "${file.name}$path: no description_zh"
                        }
                        e.forEach { (k, v) -> if (v !is JsonPrimitive) check(v, "$path/$k") }
                    }
                    is JsonArray -> e.forEach { check(it, path) }
                    else -> {}
                }
            }
            check(JsonCodec.json.parseToJsonElement(file.readText()), "")
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun toolSpecsFollowTheLanguage() {
        val search = ToolDefinitions.fromDir(main.resolve("assets/tools"))["web_search"]!!
        fun queries() = search.spec()["function"]!!.jsonObject["parameters"]!!.jsonObject["properties"]!!
            .jsonObject["queries"]!!.jsonObject
        assertFalse(cjk.containsMatchIn(search.spec().toString()))
        assertFalse(search.spec().toString().contains("description_zh"))
        Lang.code = Lang.ZH
        assertTrue(cjk.containsMatchIn(search.description))
        assertTrue(cjk.containsMatchIn(queries()["description"]!!.jsonPrimitive.content))
        assertFalse(search.spec().toString().contains("description_zh"))
    }

    @Test fun builtInAgentsComeInBothLanguages() {
        val root = main.resolve("assets/agents")
        root.listFiles()!!.filter { it.isDirectory }.forEach { dir ->
            val config = JsonCodec.json.parseToJsonElement(dir.resolve("config.json").readText()).jsonObject
            for (key in listOf("name", "description")) {
                val en = (config[key] as JsonPrimitive).content
                assertFalse("${dir.name}.$key is not English", cjk.containsMatchIn(en))
                assertTrue("${dir.name}.${key}_zh", cjk.containsMatchIn(config["${key}_zh"]!!.jsonPrimitive.content))
            }
            val en = dir.resolve("instructions.md")
            if (en.exists()) {
                assertFalse("${dir.name}/instructions.md is not English", cjk.containsMatchIn(en.readText()))
                assertTrue("${dir.name}/instructions.zh.md", cjk.containsMatchIn(dir.resolve("instructions.zh.md").readText()))
            }
        }
        val registry = ProfileRegistry(listOf(DirProfileStore(root)))
        assertEquals("App Manager", registry.get("manager").name)
        assertFalse(cjk.containsMatchIn(registry.get("manager").instructions))
        Lang.code = Lang.ZH
        assertEquals("应用管家", registry.get("manager").name)
        assertTrue(cjk.containsMatchIn(registry.get("manager").instructions))
    }

    @Test fun appGuideComesInBothLanguages() {
        assertFalse(cjk.containsMatchIn(main.resolve("assets/docs/app-guide.md").readText()))
        assertTrue(cjk.containsMatchIn(main.resolve("assets/docs/app-guide.zh.md").readText()))
    }

    @Test fun languageSettingDrivesLang() {
        val stored = mutableMapOf<String, String?>()
        val settings = AppSettings(object : AppSettings.Store {
            override fun get(key: String): String? = stored[key]
            override fun put(values: Map<String, String?>) { stored.putAll(values) }
        })
        assertTrue(Lang.english)
        settings.set(JsonCodec.json.parseToJsonElement("""{"ui":{"language":"zh"}}""").jsonObject)
        assertEquals(Lang.ZH, Lang.code)
        settings.set(JsonCodec.json.parseToJsonElement("""{"ui":{"language":null}}""").jsonObject)
        assertEquals(Lang.EN, Lang.code)
    }

    /** A string literal: its text, its line, and which tr() argument it is in (-1: none). */
    private class Literal(val text: String, val line: Int, val trArg: Int, val zhConstant: Boolean)

    /** Just enough of Kotlin's lexer: comments, "…" and """…""" strings with ${…} templates. */
    private class Scanner(private val src: String) {
        private var i = 0
        private val out = mutableListOf<Literal>()

        // Open parens: whether each is a tr( call, and the argument index inside it.
        private val parens = ArrayDeque<IntArray>() // [isTr, arg]

        // Inside a ${…} template: the tr() argument of the string holding it.
        private var inherited = -1

        fun literals(): List<Literal> { code(null); return out }

        private fun line(at: Int) = src.substring(0, at).count { it == '\n' } + 1

        private fun trArg(): Int {
            val top = parens.lastOrNull() ?: return inherited
            return if (top[0] == 1) top[1] else inherited
        }

        /** Code until [end] (a '}' closing a template) or the end of the source. */
        private fun code(end: Char?) {
            var depth = 0
            while (i < src.length) {
                val c = src[i]
                when {
                    src.startsWith("//", i) -> i = src.indexOf('\n', i).let { if (it < 0) src.length else it }
                    src.startsWith("/*", i) -> i = src.indexOf("*/", i).let { if (it < 0) src.length else it + 2 }
                    src.startsWith("\"\"\"", i) -> string(raw = true)
                    c == '"' -> string(raw = false)
                    c == '\'' -> { i++; if (src[i] == '\\') i++; i++; if (src[i] == '\'') i++ }
                    c == '(' -> {
                        val before = src.substring(0, i)
                        val isTr = Regex("(?<![\\w.])tr\\s*$").containsMatchIn(before)
                        parens.addLast(intArrayOf(if (isTr) 1 else 0, 0)); i++
                    }
                    c == ')' -> { parens.removeLastOrNull(); i++ }
                    c == ',' -> { parens.lastOrNull()?.let { it[1]++ }; i++ }
                    c == '{' -> { depth++; i++ }
                    c == '}' -> { if (depth == 0 && end == '}') { i++; return }; depth--; i++ }
                    else -> i++
                }
            }
        }

        private fun string(raw: Boolean) {
            val start = i
            val arg = trArg()
            val zhConstant = raw && Regex("val\\s+\\w+_ZH\\s*=\\s*$").containsMatchIn(src.substring(0, start))
            i += if (raw) 3 else 1
            val text = StringBuilder()
            while (i < src.length) {
                if (raw && src.startsWith("\"\"\"", i)) { i += 3; break }
                val c = src[i]
                if (!raw && c == '"') { i++; break }
                if (!raw && c == '\\') { text.append(src, i, i + 2); i += 2; continue }
                if (src.startsWith("\${", i)) {
                    i += 2
                    val saved = ArrayDeque(parens.map { it.copyOf() })
                    val savedInherited = inherited
                    parens.clear()
                    inherited = arg
                    code('}')
                    parens.clear(); parens.addAll(saved)
                    inherited = savedInherited
                    text.append("\${…}")
                    continue
                }
                text.append(c); i++
            }
            out += Literal(text.toString(), line(start), arg, zhConstant)
        }
    }
}
