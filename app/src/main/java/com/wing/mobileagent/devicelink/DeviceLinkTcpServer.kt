package com.wing.mobileagent.devicelink

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.stringOrNull
import com.wing.mobileagent.runtime.RuntimeHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * device-link over a loopback TCP server. The desktop agent establishes
 * `adb forward tcp:<local> tcp:<phonePort>` and connects here. Frames and
 * commands are identical to the USB variant; only the byte transport differs.
 * The phone is the responder (answers hello).
 */
class DeviceLinkTcpServer(
    private val runtime: RuntimeHost,
    private val scope: CoroutineScope,
    private val port: Int = 18766,
    private val protocolVersion: String = "1",
) {
    private val router = DeviceCommandRouter(
        runtime.providers, runtime.workspace, runtime.paths.files,
        runtime.externalStorage, runtime.deviceStorage, protocolVersion, runtime.phone,
        pressProtected = { runtime.deviceLinkSettings.pressProtected },
    )
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var client: Socket? = null
    private var peerCapabilities: List<String> = emptyList()

    companion object {
        private val INSTANCE = java.util.concurrent.atomic.AtomicReference<DeviceLinkTcpServer?>(null)

        fun current(): DeviceLinkTcpServer? = INSTANCE.get()

        /** Idempotent start: returns the running server, creating one if needed. */
        fun ensureStarted(host: RuntimeHost, scope: CoroutineScope): DeviceLinkTcpServer {
            INSTANCE.get()?.let { return it }
            val server = DeviceLinkTcpServer(host, scope)
            server.start()
            return server
        }

        /** Full service status for the H5 ADB panel. */
        fun status(): JsonObject {
            val s = INSTANCE.get()
            val running = s?.running?.get() == true
            val connected = s?.client?.let { !it.isClosed } == true
            return buildJsonObject {
                put("running", running)
                put("connected", connected)
                put("port", s?.port ?: 18766)
                put("protocolVersion", s?.protocolVersion ?: "1")
                put("peerCapabilities", JsonCodec.json.encodeToJsonElement(s?.peerCapabilities ?: emptyList()))
            }
        }
    }

    private fun pushStatus() {
        H5UiBridge.emit("__deviceLinkStatusChanged", status().toString())
    }

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return false
        INSTANCE.set(this)
        pushStatus()
        scope.launch(Dispatchers.IO) {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress("127.0.0.1", port))
                serverSocket = ss
                while (running.get()) {
                    val socket = try { ss.accept() } catch (_: Exception) { break }
                    if (!running.get()) { try { socket.close() } catch (_: Exception) {}; break }
                    client = socket
                    serve(socket)
                }
            } catch (_: Exception) {
                // bind/accept failed
            } finally {
                stop()
            }
        }
        return true
    }

    private suspend fun serve(socket: Socket) {
        val decoder = DeviceProtocol.Decoder()
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val writeLock = Any()
        val buffer = ByteArray(16 * 1024)
        try {
            while (running.get() && !socket.isClosed) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                for (message in decoder.feed(buffer.copyOfRange(0, read))) {
                    val response = dispatch(message)
                    val bytes = try {
                        DeviceProtocol.encode(response)
                    } catch (e: DeviceProtocol.FrameTooLarge) {
                        // An oversized reply fails that call, not the connection.
                        DeviceProtocol.encode(buildJsonObject {
                            response["callId"]?.let { put("callId", it) }
                            put("error", "response too large: ${e.size} bytes")
                        })
                    }
                    synchronized(writeLock) {
                        output.write(bytes)
                        output.flush()
                    }
                }
            }
        } catch (_: Exception) {
            // connection closed
        } finally {
            try { socket.close() } catch (_: Exception) {}
            if (client === socket) { client = null; peerCapabilities = emptyList(); pushStatus() }
        }
    }

    private suspend fun dispatch(message: JsonObject): JsonObject {
        val fn = message["fn"]?.stringOrNull()
        if (fn == "hello") return helloAck(message)
        if (fn == "hello-ack") return buildJsonObject {} // responder never receives an ack
        return router.handle(message)
    }

    private fun helloAck(message: JsonObject): JsonObject {
        val callId = message["callId"]?.stringOrNull()
        val params = message["params"] as? JsonObject
        params?.get("capabilities")?.let { caps ->
            peerCapabilities = (caps as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { it.stringOrNull() } ?: emptyList()
        }
        pushStatus()
        return buildJsonObject {
            put("fn", "hello-ack")
            put("params", buildJsonObject {
                put("protocolVersion", protocolVersion)
                put("capabilities", JsonCodec.json.encodeToJsonElement(router.capabilities()))
            })
            if (callId != null) put("callId", callId)
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        try { client?.close() } catch (_: Exception) {}
        try { serverSocket?.close() } catch (_: Exception) {}
        client = null
        serverSocket = null
        peerCapabilities = emptyList()
        pushStatus()
        INSTANCE.compareAndSet(this, null)
    }
}
