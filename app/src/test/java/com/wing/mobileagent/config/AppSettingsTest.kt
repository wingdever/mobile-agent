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
    private fun AppSettings.ui() = get()["uiAssistant"]!!.jsonObject

    @Test fun memoryIsOnUntilTurnedOff() {
        val settings = AppSettings(MemoryStore())
        assertTrue(settings.flag("memory", "enabled"))
        settings.set(payload("""{"memory":{"enabled":false}}"""))
        assertEquals(false, settings.flag("memory", "enabled"))
    }

    @Test fun defaultsBeforeAnythingIsStored() {
        val ui = AppSettings(MemoryStore()).ui()
        assertEquals("false", ui["fab"].toString())
        assertEquals("\"sheet\"", ui["tap"].toString())
        assertEquals("\"right\"", ui["side"].toString())
        assertEquals("null", ui["y"].toString())
    }

    @Test fun storesValidValuesAndNullRestoresTheDefault() {
        val settings = AppSettings(MemoryStore())
        settings.set(payload("""{"uiAssistant":{"fab":true,"tap":"listen","side":"left","y":0.25}}"""))
        val ui = settings.ui()
        assertEquals("true", ui["fab"].toString())
        assertEquals("listen", ui["tap"]!!.jsonPrimitive.content)
        assertEquals("0.25", ui["y"].toString())
        settings.set(payload("""{"uiAssistant":{"side":null,"y":null}}"""))
        assertEquals("\"right\"", settings.ui()["side"].toString())
        assertEquals("null", settings.ui()["y"].toString())
    }

    @Test fun refusesUnknownKeysAndBadValuesWithoutPartialWrites() {
        val store = MemoryStore()
        val settings = AppSettings(store)
        listOf(
            """{"other":{"x":1}}""",
            """{"uiAssistant":{"color":"red"}}""",
            """{"uiAssistant":{"fab":"yes"}}""",
            """{"uiAssistant":{"tap":"shout"}}""",
            """{"uiAssistant":{"y":1.5}}""",
            """{"uiAssistant":{"fab":false,"y":-1}}""",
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
        val store = MemoryStore().apply { values["uiAssistant.tap"] = "\"shout\""; values["uiAssistant.y"] = "oops" }
        val ui = AppSettings(store).ui()
        assertEquals("\"sheet\"", ui["tap"].toString())
        assertEquals("null", ui["y"].toString())
    }
}
