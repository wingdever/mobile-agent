package com.wing.mobileagent.core

import com.wing.mobileagent.agents.DirProfileStore
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.data.FakeChatDao
import com.wing.mobileagent.memory.MemoryStore
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ModelConfig
import com.wing.mobileagent.model.ProviderConfig
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.storage.DeviceStorage
import com.wing.mobileagent.tools.AppTools
import com.wing.mobileagent.tools.MemoryTools
import com.wing.mobileagent.tools.IdeasTools
import com.wing.mobileagent.tools.RecordTools
import com.wing.mobileagent.tools.ToolCatalog
import com.wing.mobileagent.tools.ToolDefinitions
import com.wing.mobileagent.tools.ToolRegistry
import com.wing.mobileagent.tools.UiTools
import com.wing.mobileagent.tools.WebTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * What a turn does, end to end: a real LlmClient against a scripted model
 * server, the real tool catalog and memory tools, the built-in agent
 * profiles, and an in-memory database. Pins the events, what is stored, and
 * what the model is sent, so the turn code can be reorganized safely.
 */
class AgentCoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val model = FakeModel()
    private val dao = FakeChatDao()
    private var memoryOn = false

    @After fun close() = model.close()

    private fun core(): AgentCore {
        val dir = tmp.newFolder()
        val providers = ProviderRegistry(File(dir, "llm.json"), File(dir, "asr.json"), File(dir, "t9n.json"), File(dir, "web.json"))
        providers.saveLlm(listOf(ProviderConfig(name = "fake", base_url = model.url, api_key = "k", models = listOf(ModelConfig("m1", enabled = true)))))
        val permissions = PermissionGate(File(dir, "permissions.json"), ApprovalBus())
        val profiles = ProfileRegistry(listOf(DirProfileStore(File("src/main/assets/agents"))))
        val catalog = ToolCatalog(
            ToolDefinitions.fromDir(File("src/main/assets/tools")),
            unused<ToolRegistry>(), unused<IdeasTools>(), unused<RecordTools>(), unused<UiTools>(), unused<AppTools>(), unused<WebTools>(),
            MemoryTools(memory, permissions),
        )
        val llm = LlmClient()
        return AgentCore(dao, providers, llm, catalog, profiles, unused<DeviceStorage>(), AgentRouter(providers, llm, profiles), memory) { memoryOn }
    }

    private val memory by lazy { MemoryStore(File(tmp.root, "memory.json")) }

    private fun send(
        core: AgentCore, text: String, sessionId: Long? = null, events: MutableList<RpcEvent>,
        extra: Map<String, String> = emptyMap(), agent: String = "main",
    ) =
        runBlocking {
            core.chat(buildJsonObject {
                put("agentId", agent)
                sessionId?.let { put("sessionId", it) }
                extra.forEach { (k, v) -> put(k, v) }
                put("messages", buildJsonArray { add(buildJsonObject { put("role", "user"); put("content", text) }) })
            }) { events.add(it) }
        }

    @Test fun aPlainTurn() {
        model.reply(text("Hel", "lo"), usage = true)
        val events = mutableListOf<RpcEvent>()
        val result = send(core(), "hi", events = events)

        assertEquals("Hello", result.str("content"))
        assertEquals(
            listOf("step-start", "token", "token", "stats", "step-done", "turn-end"),
            events.map { it.type },
        )
        assertEquals("succeeded", events.last().payload.str("status"))
        assertEquals("no-tool-calls", events.last().payload.str("reason"))
        // main has no instructions: no system prompt, just the user's text, and no tools.
        val request = model.requests.single()
        assertEquals(listOf("user"), request.roles())
        assertEquals("hi", request.messages().last().str("content"))
        assertTrue(request["tools"] == null || request["tools"]!!.jsonArray.isEmpty())
        // Stored: one turn of one step holding system, user and assistant.
        val session = dao.sessions.single()
        assertEquals("hi", session.title)
        assertEquals("main", session.agentKind)
        assertEquals(listOf("user", "assistant"), dao.messages.map { it.role })
        assertEquals(12, dao.messages.last().inputTokens)
        assertEquals(session.tailMessageId, dao.messages.last().id)
        assertEquals(1, dao.messages[0].turnSeq)
        assertEquals(dao.messages[0].id, dao.messages[0].turnId)
    }

    @Test fun aToolTurnThenAFollowUpReplaysEverything() {
        memoryOn = true
        model.reply(toolCall("c1", "memory_save", """{"text":"用户叫小王"}"""))
        model.reply(text("记住了"))
        val events = mutableListOf<RpcEvent>()
        val core = core()
        val first = send(core, "我叫小王", events = events, agent = "ideas")

        assertEquals("记住了", first.str("content"))
        assertEquals(
            listOf("system-prompt", "step-start", "tool_calls", "tool_call", "tool_result", "step-done", "step-start", "token", "step-done", "turn-end"),
            events.map { it.type },
        )
        assertTrue(memory.list().any { it.text == "用户叫小王" })
        // Memory on: the memory tools are offered and the system prompt carries the memory block.
        val r1 = model.requests[0]
        assertTrue(r1.toolNames().containsAll(listOf("ideas_create", "memory_save", "memory_update", "memory_forget")))
        // The second call carries the tool call and its result.
        val r2 = model.requests[1]
        assertEquals(listOf("system", "user", "assistant", "tool"), r2.roles())
        assertEquals("memory_save", r2.messages()[2]["tool_calls"]!!.jsonArray[0].jsonObject["function"]!!.jsonObject.str("name"))
        assertEquals("c1", r2.messages()[3].str("tool_call_id"))
        // Stored: two steps, marked on the messages; the call rides on its assistant message.
        assertEquals(2, dao.messages.map { it.stepId }.distinct().size)
        assertEquals(listOf("memory_save"), dao.calls.map { it.name })
        assertEquals(dao.messages.first { it.role == "assistant" }.id, dao.calls.single().replyId)

        // A follow-up replays the whole conversation from the database.
        model.reply(text("你好，小王"))
        val sessionId = dao.sessions.single().id
        send(core, "我是谁", sessionId, mutableListOf(), agent = "ideas")
        val r3 = model.requests[2]
        assertEquals(listOf("system", "user", "assistant", "tool", "assistant", "user"), r3.roles())
        assertTrue("memory block in the system prompt", r3.messages()[0].str("content").contains("用户叫小王"))
        // The stored system prompt itself stays as it was first written (no memory in it).
        assertTrue(!dao.messages.first { it.role == "system" }.content.contains("用户叫小王"))
        assertEquals(1, dao.messages.count { it.role == "system" })
    }

    @Test fun regenerateReusesTheLastUserAndLeavesOnlyTheNewTailListed() = runBlocking {
        model.reply(text("old"))
        model.reply(text("new"))
        val core = core()
        val first = send(core, "hi", events = mutableListOf())
        val oldSession = dao.sessions.single().id
        val lastUser = dao.messages.last { it.role == "user" }.id
        assertEquals("old", first.str("content"))

        core.discardSession(oldSession)
        val child = core.branchSession(oldSession, lastUser).long("id")!!
        val regenerated = core.chat(buildJsonObject { put("sessionId", child) }) { }
        assertEquals("new", regenerated.str("content"))
        assertEquals(lastUser, regenerated.long("last_user_message_id"))
        assertEquals(dao.messages.last().id, regenerated.long("tail_message_id"))

        // The model sees one user message, not the old reply or a duplicated user.
        assertEquals(listOf("user"), model.requests[1].roles())
        assertEquals("hi", model.requests[1].messages().last().str("content"))
        assertEquals(listOf(child), core.listSessions().map { it.jsonObject.long("id") })
        assertEquals(listOf("hi", "new"), core.trajectory(child).jsonArray
            .flatMap { it.jsonObject["steps"]!!.jsonArray }
            .flatMap { it.jsonObject["messages"]!!.jsonArray }
            .map { it.jsonObject.str("content") })
    }

    @Test fun searchOnAddsTheWebToolsAndHint() {
        model.reply(text("ok"))
        send(core(), "今天新闻", events = mutableListOf(), extra = mapOf("search" to "true"))
        val request = model.requests.single()
        assertEquals(setOf("web_search", "web_fetch"), request.toolNames().toSet())
        assertTrue(request.messages()[0].str("content").contains(PromptBuilder.SEARCH_HINT))
    }

    @Test fun aStopKeepsWhatWasSaid() = runBlocking {
        model.hang("半句")
        val events = CopyOnWriteArrayList<RpcEvent>()
        val core = core()
        val turn = async(Dispatchers.IO) {
            core.chat(buildJsonObject {
                put("agentId", "main")
                put("messages", buildJsonArray { add(buildJsonObject { put("role", "user"); put("content", "讲个故事") }) })
            }) { events.add(it) }
        }
        withTimeout(10_000) { while (events.none { it.type == "token" }) kotlinx.coroutines.delay(20) }
        turn.cancel()
        // chat() turns the cancellation into a stopped result instead of throwing.
        val result = runCatching { turn.await() }
        assertTrue("stop completes the turn: $result", events.any { it.type == "turn-end" && it.payload.str("reason") == "interrupted" })
        assertEquals(listOf("user", "assistant"), dao.messages.map { it.role })
        assertEquals("半句", dao.messages.last().content)
        assertEquals("assistant", dao.messages.last().role)
        assertEquals(dao.sessions.single().tailMessageId, dao.messages.last().id)
    }

    // ---- helpers ----

    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content
    private fun JsonObject.messages() = this["messages"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.roles() = messages().map { it.str("role") }
    private fun JsonObject.toolNames() = (this["tools"] as? JsonArray).orEmpty().map { it.jsonObject["function"]!!.jsonObject.str("name") }

    private fun text(vararg parts: String) = parts.map { """{"choices":[{"delta":{"content":${kotlinx.serialization.json.JsonPrimitive(it).toString()}}}]}""" }
    private fun toolCall(id: String, name: String, args: String) = listOf(
        """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","type":"function","function":{"name":"$name","arguments":${kotlinx.serialization.json.JsonPrimitive(args).toString()}}}]}}]}""",
    )

    /** Handlers the scenarios never reach: allocated without their dependencies. */
    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> unused(): T {
        val f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
        val u = f.get(null)
        return u.javaClass.getMethod("allocateInstance", Class::class.java).invoke(u, T::class.java) as T
    }

    /** An OpenAI-style streaming endpoint that plays scripted replies in order and records each request. */
    private class FakeModel {
        private val server = ServerSocket(0)
        private val script = LinkedBlockingQueue<Pair<List<String>, Boolean>>()
        private var hangOn: String? = null
        val requests = CopyOnWriteArrayList<JsonObject>()
        val url = "http://127.0.0.1:${server.localPort}"

        fun reply(events: List<String>, usage: Boolean = false) = script.add(events to usage)
        fun hang(first: String) { hangOn = first }

        init {
            thread(isDaemon = true) {
                while (true) {
                    val socket = try { server.accept() } catch (e: SocketException) { return@thread }
                    thread(isDaemon = true) {
                        socket.use { s ->
                            val input = s.getInputStream()
                            val head = StringBuilder()
                            while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
                            val length = Regex("(?i)content-length: (\\d+)").find(head)!!.groupValues[1].toInt()
                            val body = ByteArray(length).also { var n = 0; while (n < length) n += input.read(it, n, length - n) }
                            requests.add(JsonCodec.json.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject)
                            val out = s.getOutputStream()
                            out.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".toByteArray())
                            hangOn?.let { first ->
                                out.write("data: {\"choices\":[{\"delta\":{\"content\":\"$first\"}}]}\n\n".toByteArray(Charsets.UTF_8)); out.flush()
                                try { Thread.sleep(60_000) } catch (_: InterruptedException) {}
                                return@use
                            }
                            val (events, usage) = script.poll(5, TimeUnit.SECONDS) ?: (emptyList<String>() to false)
                            events.forEach { out.write("data: $it\n\n".toByteArray(Charsets.UTF_8)) }
                            if (usage) out.write("data: {\"choices\":[],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":3}}\n\n".toByteArray())
                            out.write("data: [DONE]\n\n".toByteArray()); out.flush()
                        }
                    }
                }
            }
        }

        fun close() = server.close()
    }
}
