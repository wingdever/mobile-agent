package com.wing.mobileagent.config

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {
    private class MemoryStore : AppSettings.Store {
        val values = mutableMapOf<String, String>()
        override fun get(key: String) = values[key]
        override fun put(values: Map<String, String?>) {
            values.forEach { (k, v) -> if (v == null) this.values.remove(k) else this.values[k] = v }
        }
    }

    private fun payload(json: String) = JsonCodec.json.parseToJsonElement(json) as JsonObject
    private fun AppSettings.chat() = get()["chat"]!!.jsonObject

    @Test fun memoryIsOnUntilTurnedOff() {
        val settings = AppSettings(MemoryStore())
        assertTrue(settings.flag("memory", "enabled"))
        settings.set(payload("""{"memory":{"enabled":false}}"""))
        assertEquals(false, settings.flag("memory", "enabled"))
    }

    @Test fun defaultsBeforeAnythingIsStored() {
        val settings = AppSettings(MemoryStore())
        assertEquals("\"auto\"", settings.chat()["newAgent"].toString())
        assertEquals("\"en\"", settings.get()["ui"]!!.jsonObject["language"].toString())
        assertEquals("true", settings.get()["memory"]!!.jsonObject["enabled"].toString())
    }

    @Test fun storesValidValuesAndNullRestoresTheDefault() {
        val settings = AppSettings(MemoryStore())
        settings.set(payload("""{"chat":{"newAgent":"main"},"ui":{"language":"zh"}}"""))
        assertEquals("main", settings.chat()["newAgent"]!!.jsonPrimitive.content)
        assertEquals("zh", settings.get()["ui"]!!.jsonObject["language"]!!.jsonPrimitive.content)
        settings.set(payload("""{"chat":{"newAgent":null}}"""))
        assertEquals("\"auto\"", settings.chat()["newAgent"].toString())
    }

    @Test fun refusesUnknownKeysAndBadValuesWithoutPartialWrites() {
        val store = MemoryStore()
        val settings = AppSettings(store)
        listOf(
            """{"other":{"x":1}}""",
            """{"chat":{"color":"red"}}""",
            """{"memory":{"enabled":"yes"}}""",
            """{"ui":{"language":"fr"}}""",
            """{"chat":{"newAgent":"main"},"memory":{"enabled":1}}""",
        ).forEach { bad ->
            assertThrows(bad, IllegalArgumentException::class.java) { settings.set(payload(bad)) }
        }
        assertTrue(store.values.isEmpty())
    }

    @Test fun newChatsRouteByDefaultAndCanBeSetToMain() {
        val settings = AppSettings(MemoryStore())
        assertEquals("\"auto\"", settings.get()["chat"]!!.jsonObject["newAgent"].toString())
        settings.set(payload("""{"chat":{"newAgent":"main"}}"""))
        assertEquals("main", settings.get()["chat"]!!.jsonObject["newAgent"]!!.jsonPrimitive.content)
        assertThrows(IllegalArgumentException::class.java) { settings.set(payload("""{"chat":{"newAgent":"translator"}}""")) }
    }

    @Test fun ignoresCorruptStoredValues() {
        val store = MemoryStore().apply { values["chat.newAgent"] = "\"shout\""; values["memory.enabled"] = "oops" }
        val settings = AppSettings(store)
        assertEquals("\"auto\"", settings.chat()["newAgent"].toString())
        assertEquals("true", settings.get()["memory"]!!.jsonObject["enabled"].toString())
    }
}
