package com.wing.mobileagent.rpc

import com.wing.mobileagent.config.JsonCodec
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The H5 UI is English by default (js/i18n.js). Every string it shows is
 * written in Chinese and looked up there, so each must have an English entry.
 */
class I18nTest {
    private val web = File("src/main/assets/web")
    private val dictionary = File(web, "js/i18n.js").readText()

    /** The dictionary's keys, unescaped. */
    private val keys: Set<String> = Regex("""(?m)^\s*("(?:[^"\\]|\\.)*"):""").findAll(dictionary)
        .map { JsonCodec.json.parseToJsonElement(it.groupValues[1]).jsonPrimitive.content }
        .toSet()

    private val cjk = Regex("[\\u4e00-\\u9fa5]")

    @Test fun everyTranslatedStringInTheScriptsHasEnglish() {
        val missing = scripts().flatMap { f ->
            Regex("""App\.t\(("(?:[^"\\]|\\.)*")\)""").findAll(f.readText())
                .map { JsonCodec.json.parseToJsonElement(it.groupValues[1]).jsonPrimitive.content }
                .filter { it !in keys }
                .map { "${f.name}: $it" }
                .toList()
        }
        assertTrue("no English for:\n" + missing.joinToString("\n"), missing.isEmpty())
    }

    @Test fun everyStaticPageStringHasEnglish() {
        val html = File(web, "index.html").readText()
        val found = Regex(""">([^<>]*[\u4e00-\u9fa5][^<>]*)<|\s(?:placeholder|aria-label|title|alt)="([^"]*[\u4e00-\u9fa5][^"]*)"""")
            .findAll(html)
            .map { (it.groupValues[1].ifEmpty { it.groupValues[2] }).trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() }
            .toSet()
        val missing = found - keys
        assertTrue("no English for:\n" + missing.joinToString("\n"), missing.isEmpty())
    }

    /** Chinese text in the scripts goes through App.t, apart from these keys. */
    @Test fun noChineseShownWithoutTranslation() {
        val allowed = setOf(
            "chat.js" to "绑定的设备目录已移除", // matched against a backend message
            "settings.js" to "背景", // an HTML data-item key
            "settings.js" to "语言", // an HTML data-item key
            "settings.js" to "字号", // an HTML data-item key
            "settings.js" to "中文", // the language's own name
        )
        val bare = scripts().filter { it.name != "i18n.js" }.flatMap { f ->
            f.readLines().flatMap { line ->
                val code = line.trimStart().let { if (it.startsWith("//") || it.startsWith("*") || it.startsWith("/*")) "" else line }
                    .substringBefore(" // ")
                Regex(""""(?:[^"\\]|\\.)*"""").findAll(code)
                    .filter { cjk.containsMatchIn(it.value) }
                    .filter { m -> !code.substring(0, m.range.first).endsWith("App.t(") }
                    .map { f.name to it.value.trim('"') }
                    .filter { it !in allowed }
                    .toList()
            }
        }
        assertTrue("not translated:\n" + bare.joinToString("\n"), bare.isEmpty())
    }

    private fun scripts() = File(web, "js").listFiles()!!.filter { it.name.endsWith(".js") }
}
