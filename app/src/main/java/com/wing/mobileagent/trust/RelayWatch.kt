package com.wing.mobileagent.trust

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.math.BigInteger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Real time while the app is open (ledger/plans/relay.md §5, §7): one
 * WebSocket per relay to its /v1/watch, subscribed to my private queues
 * (signed with each queue's receive key) and to the queues of my groups.
 * The relay only says "queue X has message N"; this then fetches that one
 * queue the usual way ([RelayLink.receive], [Groups.refresh]) and reports
 * the conversation that changed ("dm:<contactId>" or "group:<slotId>").
 *
 * Started when the app comes to the front, stopped when it leaves; while
 * the app is away the periodic background check takes over.
 */
class RelayWatch(
    private val link: RelayLink,
    private val groups: Groups,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build(),
) {
    /** Called after a pushed queue was fetched, with the conversation key. */
    @Volatile var onChange: (suspend (String) -> Unit)? = null

    private class Target(val key: String, val relay: String, val cursor: Long, val recvKey: String?)

    private inner class Sock(val relay: String) {
        @Volatile var ws: WebSocket? = null
        @Volatile var open = false
        val subscribed: MutableSet<String> = ConcurrentHashMap.newKeySet()
        var failures = 0
    }

    @Volatile private var running = false
    private val sockets = ConcurrentHashMap<String, Sock>()
    private val targets = ConcurrentHashMap<String, Target>()
    private val pending: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val fetching = Mutex()

    val isRunning: Boolean get() = running

    private var checker: kotlinx.coroutines.Job? = null

    /**
     * Starts watching (the app came to the front). Besides the calls to
     * [update] when something changes, it looks again every [RECHECK_MS], so
     * a queue added by any route (a contact who connected while syncing, a
     * group joined elsewhere) is watched soon anyway.
     */
    fun start() {
        running = true
        checker?.cancel()
        checker = scope.launch(Dispatchers.IO) {
            while (running) {
                runCatching { update() }
                delay(RECHECK_MS)
            }
        }
    }

    /** Stops watching and closes every connection (the app left the front). */
    fun stop() {
        running = false
        checker?.cancel()
        checker = null
        sockets.values.forEach { it.ws?.close(1000, null) }
        sockets.clear()
    }

    /** Re-reads what to watch (a contact connected, a group joined or left) and subscribes to what is new. */
    suspend fun update() {
        if (!running) return
        val want = HashMap<String, Target>()
        for (q in link.queues()) want[q.queueId] = Target("dm:" + q.contactId, q.relay, q.cursor, q.recvKey)
        for (g in groups.list()) want[g.queueId] = Target("group:" + g.slotId, g.queueRelay, g.cursor, null)
        targets.keys.retainAll(want.keys)
        targets.putAll(want)
        val relays = want.values.map { it.relay }.toSet()
        for ((relay, sock) in sockets) {
            if (relay !in relays) {
                sockets.remove(relay)
                sock.ws?.close(1000, null)
            }
        }
        for (relay in relays) {
            val sock = sockets.getOrPut(relay) { Sock(relay).also { open(it) } }
            if (sock.open) subscribeMissing(sock)
        }
    }

    private fun open(sock: Sock) {
        if (!running) return
        val url = RelayClient.base(sock.relay).replaceFirst(Regex("^http"), "ws") + "/v1/watch"
        sock.ws = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                sock.open = true
                sock.failures = 0
                sock.subscribed.clear()
                subscribeMissing(sock)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val o = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                val queueId = (o["queueId"] as? JsonPrimitive)?.content ?: return
                if (o["msgRef"] != null) schedule(queueId)
                // A refused subscription (queue gone, bad signature) is not retried on this connection.
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(sock, webSocket)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(sock, webSocket)
        })
    }

    private fun lost(sock: Sock, webSocket: WebSocket) {
        if (sock.ws !== webSocket) return
        sock.open = false
        sock.ws = null
        if (!running || sockets[sock.relay] !== sock) return
        val wait = BACKOFF[minOf(sock.failures, BACKOFF.size - 1)]
        sock.failures++
        scope.launch(Dispatchers.IO) {
            delay(wait)
            if (running && sockets[sock.relay] === sock && sock.ws == null) open(sock)
        }
    }

    private fun subscribeMissing(sock: Sock) {
        val ws = sock.ws ?: return
        for ((queueId, t) in targets) {
            if (t.relay != sock.relay || queueId in sock.subscribed) continue
            val frame = buildJsonObject {
                put("op", "sub")
                put("queueId", queueId)
                put("after", t.cursor.toString())
                if (t.recvKey != null) {
                    val time = clock().toString()
                    val key = BigInteger(1, Signed.decode(t.recvKey))
                    put("time", time)
                    put("sig", Signed.encode(IdentityKeys.sign(key, "SUB\n/v1/queues/$queueId\n$time".toByteArray())))
                }
            }
            if (ws.send(frame.toString())) sock.subscribed += queueId
        }
    }

    /** Fetches [queueId] shortly; pushes that come close together fetch once. */
    private fun schedule(queueId: String) {
        if (!pending.add(queueId)) return
        scope.launch(Dispatchers.IO) {
            delay(250)
            pending.remove(queueId)
            val t = targets[queueId] ?: return@launch
            runCatching {
                fetching.withLock {
                    if (t.key.startsWith("dm:")) link.receive(setOf(queueId)) else groups.refresh(t.key.removePrefix("group:"))
                }
                onChange?.invoke(t.key)
            }
        }
    }

    companion object {
        private val BACKOFF = longArrayOf(2_000, 5_000, 15_000, 30_000, 60_000)
        private const val RECHECK_MS = 20_000L
    }
}
