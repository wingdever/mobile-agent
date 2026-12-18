package com.wing.mobileagent.devicelink

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PhoneCommandsTest {
    private class FakePhone : PhoneDevice {
        val permitted = mutableSetOf("notify", "clipboard", "location", "calendar")
        val notified = mutableListOf<Pair<String, String>>()
        var copied: String? = null
        var calendarAsked: Triple<Long, Long, Int>? = null
        override fun permitted(capability: String) = capability in permitted
        override fun notify(title: String, text: String) { notified += title to text }
        override fun setClipboard(text: String) { copied = text }
        override suspend fun location(): JsonObject? = buildJsonObject { put("lat", 1.5); put("lon", 2.5) }
        override fun calendar(from: Long, to: Long, limit: Int): JsonArray {
            calendarAsked = Triple(from, to, limit)
            return buildJsonArray { add(buildJsonObject { put("title", "standup") }) }
        }
    }

    private val phone = FakePhone()
    private val on = mutableSetOf<String>()
    private val commands = PhoneCommands(phone) { it in on }

    private fun call(fn: String, params: JsonObject = JsonObject(emptyMap())) = runBlocking { runCatching { commands.handle(fn, params) } }

    @Test fun everythingIsOffUntilTurnedOn() {
        assertEquals(emptyList<String>(), commands.enabledCommands())
        val refused = call("device.phone.notify", buildJsonObject { put("text", "hi") })
        assertTrue(refused.exceptionOrNull()!!.message!!.startsWith("phone access \"notify\" is off"))
        assertTrue(phone.notified.isEmpty())

        on += "notify"
        assertEquals(listOf("device.phone.notify"), commands.enabledCommands())
        assertTrue(call("device.phone.notify", buildJsonObject { put("text", "hi") }).isSuccess)
        assertEquals(listOf("Mobile Agent" to "hi"), phone.notified)
    }

    @Test fun aSwitchWithoutAndroidPermissionIsRefused() {
        on += "location"
        phone.permitted -= "location"
        assertTrue(call("device.phone.location").exceptionOrNull()!!.message!!.contains("Android has not granted"))
        assertEquals(false, commands.status()["location"]!!.jsonObject["permitted"]!!.jsonPrimitive.content.toBoolean())
        phone.permitted += "location"
        assertEquals("1.5", call("device.phone.location").getOrThrow()["lat"]!!.jsonPrimitive.content)
    }

    @Test fun argumentsAreChecked() {
        on += listOf("notify", "clipboard", "calendar")
        assertEquals("text required", call("device.phone.clipboard.set").exceptionOrNull()!!.message)
        assertTrue(call("device.phone.clipboard.set", buildJsonObject { put("text", "x".repeat(4001)) }).isFailure)
        assertTrue(call("device.phone.clipboard.set", buildJsonObject { put("text", " 复制我 ") }).isSuccess)
        assertEquals("复制我", phone.copied)

        val week = call("device.phone.calendar", buildJsonObject { put("from", 1000L) }).getOrThrow()
        assertEquals(1000L + 7 * PhoneCommands.DAY_MS, week["to"]!!.jsonPrimitive.long)
        assertEquals("standup", week["events"]!!.jsonArray[0].jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals(PhoneCommands.CALENDAR_LIMIT, phone.calendarAsked!!.third)
        assertEquals("to must be after from", call("device.phone.calendar", buildJsonObject { put("from", 5L); put("to", 5L) }).exceptionOrNull()!!.message)
        assertTrue(call("device.phone.calendar", buildJsonObject { put("from", 0L); put("to", 93 * PhoneCommands.DAY_MS) }).isFailure)
        call("device.phone.calendar", buildJsonObject { put("limit", 9999) })
        assertEquals(PhoneCommands.CALENDAR_LIMIT_MAX, phone.calendarAsked!!.third)
    }

    /** The spec's command table lists every phone command, and the app declares the permissions they need. */
    @Test fun specAndManifestAgree() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        listOf("ACCESS_COARSE_LOCATION", "READ_CALENDAR", "POST_NOTIFICATIONS").forEach {
            assertTrue("manifest lacks $it", manifest.contains("android.permission.$it"))
        }
        val spec = File(System.getenv("AGENT_SPECS_DIR") ?: "../../agent-specs", "docs/v2/device-link/commands.md")
        org.junit.Assume.assumeTrue("agent-specs not found", spec.exists())
        val text = spec.readText()
        PhoneCommands.COMMANDS.keys.forEach { assertTrue("spec lacks $it", text.contains("`$it`")) }
    }
}
