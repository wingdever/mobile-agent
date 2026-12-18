package com.wing.mobileagent.server

import android.content.res.AssetManager
import com.wing.mobileagent.config.AppConfig
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.rpc.RpcRequest
import com.wing.mobileagent.runtime.RuntimeHost
import com.wing.mobileagent.workspace.Workspace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder

class HttpAdapter(
    private val assets: AssetManager,
    private val host: RuntimeHost,
    private val workspace: Workspace,
    private val permissions: PermissionGate,
    private val token: String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null

    suspend fun start() = withContext(Dispatchers.IO) {
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(InetAddress.getByName(AppConfig.HOST), AppConfig.PORT), 32)
        serverSocket = socket
        scope.launch {
            while (true) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    break
                }
                launch { handle(client) }
            }
        }
    }

    fun stop() {
        try {
            serverSocket?.close()
        } catch (_: IOException) {
        }
        scope.cancel()
    }

    private suspend fun handle(socket: Socket) {
        socket.soTimeout = 60_000
        try {
            val input = socket.getInputStream()
            val requestLine = readLine(input)
            if (requestLine.isBlank()) return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val target = parts.getOrNull(1).orEmpty()
            val path = target.substringBefore("?")
            val query = target.substringAfter("?", "")

            var contentLength = 0
            var fileName = ""
            var authorization = ""
            var hostHeader = ""
            while (true) {
                val line = readLine(input)
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                }
                if (line.startsWith("X-File-Name:", ignoreCase = true)) {
                    fileName = line.substringAfter(":").trim()
                }
                if (line.startsWith("Authorization:", ignoreCase = true)) {
                    authorization = line.substringAfter(":").trim()
                }
                if (line.startsWith("Host:", ignoreCase = true)) {
                    hostHeader = line.substringAfter(":").trim()
                }
            }
            val body = readFully(input, contentLength)
            val output = socket.getOutputStream()

            if (method == "OPTIONS") {
                writeResponse(output, "200 OK", "text/plain; charset=utf-8", ByteArray(0))
                return
            }

            val authorized = authorization == "Bearer $token" || query.contains("token=$token")
            when {
                method == "GET" && (path == "/" || path == "/index.html") -> {
                    if (!authorized) {
                        writeResponse(output, "401 Unauthorized", "text/plain; charset=utf-8", "unauthorized".toByteArray())
                    } else {
                        serveIndex(output, hostHeader)
                    }
                }
                method == "GET" && path.startsWith("/js/") -> {
                    val name = path.removePrefix("/js/")
                    if (name.endsWith(".js") && !name.contains('/') && !name.contains("..")) {
                        serveAsset(output, "web/js/$name", "application/javascript; charset=utf-8")
                    } else {
                        writeResponse(
                            output, "404 Not Found", "text/plain; charset=utf-8",
                            "not found".toByteArray(),
                        )
                    }
                }
                method == "GET" && path == "/styles.css" ->
                    serveAsset(output, "web/styles.css", "text/css; charset=utf-8")
                method == "GET" && path.startsWith("/vendor/") -> {
                    val name = path.removePrefix("/vendor/")
                    if (name.isNotBlank() && !name.contains('/') && !name.contains("..")) {
                        serveAsset(output, "web/vendor/$name", "application/javascript; charset=utf-8")
                    } else {
                        writeResponse(
                            output, "404 Not Found", "text/plain; charset=utf-8",
                            "not found".toByteArray(),
                        )
                    }
                }
                method == "POST" && path == "/api/call" -> {
                    if (!authorized) {
                        writeResponse(output, "401 Unauthorized", "text/plain; charset=utf-8", "unauthorized".toByteArray())
                    } else {
                        handleCall(output, String(body, Charsets.UTF_8))
                    }
                }
                method == "POST" && path == "/api/import" -> {
                    if (!authorized) {
                        writeResponse(output, "401 Unauthorized", "text/plain; charset=utf-8", "unauthorized".toByteArray())
                    } else {
                        val decodedName = runCatching { URLDecoder.decode(fileName, "UTF-8") }
                            .getOrDefault(fileName)
                        workspace.import(decodedName.ifEmpty { "imported.txt" }, body)
                        writeJson(output, buildJsonObject { put("ok", true) }.toString())
                    }
                }
                else -> writeResponse(output, "404 Not Found", "text/plain; charset=utf-8", "not found".toByteArray())
            }
        } catch (e: SocketTimeoutException) {
            // 客户端超时，直接关闭连接。
        } catch (e: Exception) {
            try {
                writeResponse(
                    socket.getOutputStream(),
                    "500 Internal Server Error",
                    "text/plain; charset=utf-8",
                    (e.message ?: "internal error").toByteArray(),
                )
            } catch (_: Exception) {
            }
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun handleCall(output: OutputStream, body: String) {
        val request: RpcRequest = JsonCodec.json.decodeFromString(body)
        if (!isStreaming(request.fn)) {
            try {
                val result = host.handle(request) { _ -> }
                writeJson(output, result.toString())
                return
            } catch (e: Exception) {
                val payload = buildJsonObject { put("error", e.message ?: "internal error") }.toString()
                writeResponse(output, "400 Bad Request", "application/json; charset=utf-8", payload.toByteArray(Charsets.UTF_8))
                return
            }
        }

        writeHead(output, "200 OK", "text/event-stream; charset=utf-8")
        fun emit(event: RpcEvent) {
            val frame = buildJsonObject {
                event.toJsonObject().forEach { (key, value) -> put(key, value) }
                request.callId?.let { put("callId", it) }
            }
            output.write("data: $frame\n\n".toByteArray(Charsets.UTF_8))
            output.flush()
        }
        try {
            val result = host.handle(request, ::emit)
            emit(RpcEvent("result", buildJsonObject { put("result", result) }))
        } catch (e: Exception) {
            emit(RpcEvent("error", buildJsonObject { put("error", e.message ?: "internal error") }))
        }
        output.write("data: [DONE]\n\n".toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun isStreaming(fn: String): Boolean = when (fn) {
        "chat.send" -> true
        "fs.read" -> permissions.levelFor("fs.read") == "ask"
        else -> false
    }

    private fun serveIndex(output: OutputStream, hostHeader: String) {
        val html = assets.open("web/index.html").use { it.readBytes().toString(Charsets.UTF_8) }
        val baseUrl = if (hostHeader.isEmpty()) AppConfig.BASE_URL else "http://$hostHeader"
        val config = buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
        }
        val injected = html.replace(
            "</head>",
            "<script>window.__AGENT_CONFIG__=$config;</script></head>",
        )
        writeResponse(output, "200 OK", "text/html; charset=utf-8", injected.toByteArray(Charsets.UTF_8))
    }

    private fun serveAsset(output: OutputStream, name: String, contentType: String) {
        val bytes = assets.open(name).use { it.readBytes() }
        writeResponse(output, "200 OK", contentType, bytes)
    }

    private fun writeJson(output: OutputStream, json: String) =
        writeResponse(output, "200 OK", "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))

    private fun writeResponse(output: OutputStream, status: String, contentType: String, body: ByteArray) {
        writeHead(output, status, contentType, body.size)
        output.write(body)
        output.flush()
    }

    private fun writeHead(output: OutputStream, status: String, contentType: String, length: Int? = null) {
        val header = StringBuilder()
            .append("HTTP/1.1 ").append(status).append("\r\n")
            .append("Content-Type: ").append(contentType).append("\r\n")
            .append("Cache-Control: no-store\r\n")
            .append("Connection: close\r\n")
            .append("Access-Control-Allow-Origin: *\r\n")
            .append("Access-Control-Allow-Headers: Authorization, Content-Type, X-File-Name\r\n")
            .append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
        if (length != null) header.append("Content-Length: ").append(length).append("\r\n")
        header.append("\r\n")
        output.write(header.toString().toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun readLine(input: InputStream): String {
        val builder = StringBuilder()
        while (true) {
            val byte = input.read()
            if (byte == -1 || byte == '\n'.code) break
            if (byte != '\r'.code) builder.append(byte.toChar())
        }
        return builder.toString()
    }

    private fun readFully(input: InputStream, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buffer, offset, length - offset)
            if (read < 0) break
            offset += read
        }
        return if (offset == length) buffer else buffer.copyOf(offset)
    }
}
