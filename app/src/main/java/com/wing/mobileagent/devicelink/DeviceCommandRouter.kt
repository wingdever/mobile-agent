package com.wing.mobileagent.devicelink

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.stringOrNull
import com.wing.mobileagent.model.AsrProviderConfig
import com.wing.mobileagent.model.ProviderConfig
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.model.T9nProviderConfig
import com.wing.mobileagent.storage.DeviceStorage
import com.wing.mobileagent.storage.StorageAccess
import com.wing.mobileagent.workspace.Workspace
import androidx.documentfile.provider.DocumentFile
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.delay
import kotlinx.serialization.json.put

/**
 * device-link independent command surface. Does NOT go through RpcRouter's
 * RpcRegistry (ui-core RPC); it reuses domain objects from RuntimeHost.
 * Envelope follows agent-specs docs/v1/device-link.
 */
class DeviceCommandRouter(
    private val providers: ProviderRegistry,
    private val workspace: Workspace,
    private val filesDir: java.io.File,
    private val dedicated: StorageAccess,
    private val managed: DeviceStorage,
    private val protocolVersion: String = "1",
    /** The phone's own capabilities (notify, clipboard, location, calendar), each behind a switch. */
    private val phone: PhoneCommands? = null,
    /** Whether device.ui.act may press protected controls (Settings › ADB; off by default). */
    private val pressProtected: () -> Boolean = { false },
) {
    companion object {
        private const val PLATFORM = "mobile"
        private val TYPES = setOf("llm", "asr", "t9n")
        private val COMMANDS = setOf(
            "device.info",
            "device.config.providers.get",
            "device.config.providers.upsert",
            "device.config.providers.sync",
            "device.fs.list",
            "device.fs.read",
            "device.fs.write",
            "device.fs.remove",
            "device.fs.readChunk",
            "device.fs.writeChunk",
            "device.storage.status",
            "device.storage.activate",
            "device.ui.tree",
            "device.ui.act",
            "device.ui.text",
        )
        private const val MAX_READ = 200000
    }

    fun capabilities(): List<String> = (COMMANDS + phone?.enabledCommands().orEmpty()).toList().sorted()

    /** Returns a response envelope; never throws to the caller. */
    suspend fun handle(request: JsonObject): JsonObject {
        val callId = request["callId"]?.stringOrNull()
        val fn = request["fn"]?.stringOrNull()
        if (fn == null) return errorEnvelope(callId, "invalid request: fn must be a string")
        val params = request["params"] as? JsonObject ?: JsonObject(emptyMap())

        return try {
            val result = when (fn) {
                "device.info" -> deviceInfo()
                "device.config.providers.get" -> providersGet(params)
                "device.config.providers.upsert" -> providersUpsert(params)
                "device.config.providers.sync" -> providersSync(params)
                "device.fs.list" -> fsList(params)
                "device.fs.read" -> fsRead(params)
                "device.fs.write" -> fsWrite(params)
                "device.fs.remove" -> fsRemove(params)
                "device.fs.readChunk" -> fsReadChunk(params)
                "device.fs.writeChunk" -> fsWriteChunk(params)
                "device.storage.status" -> storageStatus()
                "device.storage.activate" -> storageActivate(params)
                "device.ui.tree" -> uiTree(params)
                "device.ui.act" -> uiAct(params)
                "device.ui.text" -> uiText(params)
                in PhoneCommands.COMMANDS.keys -> phone?.handle(fn, params) ?: throw IllegalArgumentException("unknown command: $fn")
                else -> return errorEnvelope(callId, "unknown command: $fn")
            }
            buildJsonObject {
                callId?.let { put("callId", it) }
                put("result", result)
            }
        } catch (e: Exception) {
            errorEnvelope(callId, e.message ?: e.toString())
        }
    }

    private fun deviceInfo(): JsonObject = buildJsonObject {
        put("platform", PLATFORM)
        put("protocolVersion", protocolVersion)
        put("capabilities", JsonCodec.json.encodeToJsonElement(capabilities()))
    }

    private fun normalizeType(params: JsonObject): String {
        val type = params["type"]?.stringOrNull() ?: return "llm"
        require(type in TYPES) { "invalid provider type: $type" }
        return type
    }

    private fun providersGet(params: JsonObject): JsonObject {
        val type = normalizeType(params)
        val list: JsonElement = when (type) {
            "llm" -> JsonCodec.json.encodeToJsonElement(providers.listLlm())
            "asr" -> JsonCodec.json.encodeToJsonElement(providers.listAsr())
            else -> JsonCodec.json.encodeToJsonElement(providers.listT9n())
        }
        return buildJsonObject { put("providers", list) }
    }

    // Upsert keeps entries not mentioned, merges by name. api_key from incoming
    // overwrites (per spec, only sync preserves a peer api_key when empty).
    private fun providersUpsert(params: JsonObject): JsonObject {
        val type = normalizeType(params)
        val payload = params["payload"] as? JsonArray ?: throw IllegalArgumentException("payload must be an array")
        val applied = mutableListOf<String>()
        when (type) {
            "llm" -> {
                val incoming = payload.map { JsonCodec.json.decodeFromJsonElement<ProviderConfig>(it) }
                val current = providers.listLlm().associateBy { it.name }.toMutableMap()
                incoming.forEach { applied.add(it.name); current[it.name] = it }
                providers.saveLlm(current.values.toList())
            }
            "asr" -> {
                val incoming = payload.map { JsonCodec.json.decodeFromJsonElement<AsrProviderConfig>(it) }
                val current = providers.listAsr().associateBy { it.name }.toMutableMap()
                incoming.forEach { applied.add(it.name); current[it.name] = it }
                providers.saveAsr(current.values.toList())
            }
            else -> {
                val incoming = payload.map { JsonCodec.json.decodeFromJsonElement<T9nProviderConfig>(it) }
                val current = providers.listT9n().associateBy { it.name }.toMutableMap()
                incoming.forEach { applied.add(it.name); current[it.name] = it }
                providers.saveT9n(current.values.toList())
            }
        }
        return buildJsonObject {
            put("ok", true)
            put("applied", JsonCodec.json.encodeToJsonElement(applied))
        }
    }

    private fun providersSync(params: JsonObject): JsonObject {
        val type = normalizeType(params)
        val incoming = params["providers"] as? JsonArray ?: throw IllegalArgumentException("providers must be an array")
        val mode = params["mode"]?.stringOrNull() ?: "merge"
        require(mode == "merge" || mode == "replace") { "invalid sync mode: $mode" }
        val applied = mutableListOf<String>()
        when (type) {
            "llm" -> {
                val list = incoming.map { JsonCodec.json.decodeFromJsonElement<ProviderConfig>(it) }
                list.forEach { applied.add(it.name) }
                if (mode == "replace") providers.saveLlm(list)
                else {
                    val cur = providers.listLlm().associateBy { it.name }.toMutableMap()
                    list.forEach { p ->
                        val peer = cur[p.name]
                        val merged = if (peer != null && p.api_key.isNullOrEmpty() && !peer.api_key.isNullOrEmpty())
                            p.copy(api_key = peer.api_key) else p
                        cur[p.name] = merged
                    }
                    providers.saveLlm(cur.values.toList())
                }
            }
            "asr" -> {
                val list = incoming.map { JsonCodec.json.decodeFromJsonElement<AsrProviderConfig>(it) }
                list.forEach { applied.add(it.name) }
                if (mode == "replace") providers.saveAsr(list)
                else {
                    val cur = providers.listAsr().associateBy { it.name }.toMutableMap()
                    list.forEach { p ->
                        val peer = cur[p.name]
                        val merged = if (peer != null && p.api_key.isNullOrEmpty() && !peer.api_key.isNullOrEmpty())
                            p.copy(api_key = peer.api_key) else p
                        cur[p.name] = merged
                    }
                    providers.saveAsr(cur.values.toList())
                }
            }
            else -> {
                val list = incoming.map { JsonCodec.json.decodeFromJsonElement<T9nProviderConfig>(it) }
                list.forEach { applied.add(it.name) }
                if (mode == "replace") providers.saveT9n(list)
                else {
                    val cur = providers.listT9n().associateBy { it.name }.toMutableMap()
                    list.forEach { p ->
                        val peer = cur[p.name]
                        val merged = if (peer != null && p.api_key.isNullOrEmpty() && !peer.api_key.isNullOrEmpty())
                            p.copy(api_key = peer.api_key) else p
                        cur[p.name] = merged
                    }
                    providers.saveT9n(cur.values.toList())
                }
            }
        }
        return buildJsonObject {
            put("ok", true)
            put("applied", JsonCodec.json.encodeToJsonElement(applied))
        }
    }

    // ---- device.fs.* : three roots (public/app/db), binary via base64 chunks ----
    private val appRoot: java.io.File = filesDir.canonicalFile
    private val dbRoot: java.io.File = java.io.File(filesDir.parentFile, "databases").canonicalFile

    // File-backed roots. dedicated has no File path (SAF tree URI) and is null here.
    private fun fileRoot(root: String?): java.io.File? = when (root ?: "app") {
        "app" -> appRoot
        "db" -> dbRoot
        "managed" -> managed.active()?.path?.let { java.io.File(it).canonicalFile }
            ?: throw IllegalStateException("no active managed directory")
        "dedicated" -> null
        else -> throw IllegalArgumentException("invalid root: $root")
    }

    private fun isReadOnly(root: String?): Boolean = root == "db"

    private fun resolvePath(raw: String?, root: String?): java.io.File {
        val rootDir = fileRoot(root) ?: throw IllegalStateException("root is not file-backed: $root")
        val path = raw ?: ""
        val target = if (path.isEmpty() || path == "/") rootDir else java.io.File(rootDir, path.trimStart('/')).canonicalFile
        require(target.path == rootDir.path || target.path.startsWith(rootDir.path + java.io.File.separator)) {
            "path outside root: $path"
        }
        return target
    }

    private fun requireWritable(root: String?) {
        require(!isReadOnly(root)) { "root is read-only: ${root ?: "app"}" }
    }

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.').lowercase()) {
        "txt", "md", "json", "log", "xml", "csv" -> "text"
        "png", "jpg", "jpeg", "gif", "webp", "bmp" -> "image"
        "mp3", "wav", "ogg", "m4a", "aac", "flac" -> "audio"
        "mp4", "mkv", "avi", "mov", "webm" -> "video"
        "pdf" -> "pdf"
        else -> "binary"
    }

    // ---- storage status / activation ----
    private fun storageStatus(): JsonObject = buildJsonObject {
        put("app", appRoot.path)
        put("dedicated", buildJsonObject {
            put("authorized", dedicated.isAuthorized())
            put("name", dedicated.rootName())
        })
        put("managed", buildJsonObject {
            put("authorized", managed.isAuthorized())
            put("entries", JsonCodec.json.encodeToJsonElement(managed.entries().map {
                buildJsonObject { put("id", it.id); put("path", it.path); put("name", it.name) }
            }))
            put("activeId", managed.activeId())
        })
    }

    private fun storageActivate(params: JsonObject): JsonObject {
        val id = params["id"]?.stringOrNull() ?: throw IllegalArgumentException("id required")
        managed.activate(id)
        return buildJsonObject { put("ok", true) }
    }

    // ---- device.fs.* ----
    private fun fsList(params: JsonObject): JsonObject {
        val root = params["root"]?.stringOrNull()
        val path = params["path"]?.stringOrNull() ?: ""
        val entries = if (root == "dedicated") {
            if (!dedicated.isAuthorized()) throw IllegalStateException("dedicated directory not bound")
            dedicated.list(path).map {
                buildJsonObject {
                    put("name", it.name); put("isDirectory", it.isDir); put("size", it.size)
                    put("mime", if (it.isDir) "dir" else mimeOf(it.name))
                }
            }
        } else {
            val dir = resolvePath(path, root)
            require(dir.isDirectory) { "not a directory: $path" }
            (dir.listFiles() ?: emptyArray()).sortedWith(compareBy({ !it.isDirectory }, { it.name })).map { f ->
                buildJsonObject {
                    put("name", f.name); put("isDirectory", f.isDirectory)
                    put("size", if (f.isFile) f.length() else 0L)
                    put("mime", if (f.isDirectory) "dir" else mimeOf(f.name))
                }
            }
        }
        return buildJsonObject { put("entries", JsonCodec.json.encodeToJsonElement(entries)) }
    }

    private fun fsRead(params: JsonObject): JsonObject {
        val root = params["root"]?.stringOrNull()
        val path = params["path"]?.stringOrNull() ?: ""
        if (root == "dedicated") {
            val doc = dedicated.docFile(path) ?: throw IllegalArgumentException("path not found: $path")
            if (doc.isDirectory) return buildJsonObject {
                put("path", path); put("isDirectory", true); put("content", ""); put("truncated", false)
            }
            val bytes = dedicated.readBytes(path)
            val truncated = bytes.size > MAX_READ
            val content = String(bytes.copyOfRange(0, minOf(bytes.size, MAX_READ)), Charsets.UTF_8)
            return buildJsonObject {
                put("path", path); put("isDirectory", false); put("content", content); put("truncated", truncated)
            }
        }
        val target = resolvePath(path, root)
        require(target.exists()) { "path not found: $path" }
        return if (target.isDirectory) {
            buildJsonObject { put("path", path); put("isDirectory", true); put("content", ""); put("truncated", false) }
        } else {
            val bytes = target.readBytes()
            val truncated = bytes.size > MAX_READ
            val content = String(bytes.copyOfRange(0, minOf(bytes.size, MAX_READ)), Charsets.UTF_8)
            buildJsonObject { put("path", path); put("isDirectory", false); put("content", content); put("truncated", truncated) }
        }
    }

    private fun fsWrite(params: JsonObject): JsonObject {
        val root = params["root"]?.stringOrNull()
        requireWritable(root)
        val path = params["path"]?.stringOrNull() ?: throw IllegalArgumentException("path required")
        val text = params["content"]?.stringOrNull() ?: ""
        if (root == "dedicated") {
            val doc = dedicated.createFile(path, "text/plain") ?: throw IllegalStateException("cannot create file: $path")
            dedicated.resolver.openOutputStream(doc.uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                ?: throw IllegalStateException("cannot write file: $path")
            return buildJsonObject { put("ok", true) }
        }
        val target = resolvePath(path, root)
        target.parentFile?.mkdirs()
        target.writeText(text)
        return buildJsonObject { put("ok", true) }
    }

    private fun fsReadChunk(params: JsonObject): JsonObject {
        val root = params["root"]?.stringOrNull()
        val path = params["path"]?.stringOrNull() ?: throw IllegalArgumentException("path required")
        val offset = (params["offset"]?.stringOrNull() ?: "0").toLongOrNull() ?: 0L
        val length = (params["length"]?.stringOrNull() ?: "32768").toIntOrNull() ?: 32768
        require(offset >= 0 && length in 1..(48 * 1024)) { "invalid offset/length" }
        val bytes: ByteArray
        val size: Long
        if (root == "dedicated") {
            val doc = dedicated.docFile(path) ?: throw IllegalArgumentException("path not found: $path")
            require(doc.isFile) { "not a file: $path" }
            size = doc.length()
            bytes = dedicated.resolver.openInputStream(doc.uri)?.use { input ->
                var skipped = 0L
                while (skipped < offset) { val s = input.skip(offset - skipped); if (s <= 0L) break; skipped += s }
                val buf = ByteArray(minOf(length.toLong(), size - offset).toInt().coerceAtLeast(0))
                var filled = 0
                while (filled < buf.size) { val r = input.read(buf, filled, buf.size - filled); if (r < 0) break; filled += r }
                if (filled == buf.size) buf else buf.copyOf(filled)
            } ?: throw IllegalStateException("cannot read file: $path")
        } else {
            val target = resolvePath(path, root)
            require(target.isFile) { "not a file: $path" }
            size = target.length()
            val actual = minOf(length.toLong(), size - offset).toInt().coerceAtLeast(0)
            bytes = if (actual == 0) ByteArray(0) else java.io.RandomAccessFile(target, "r").use { raf ->
                raf.seek(offset); val buf = ByteArray(actual); val r = raf.read(buf)
                if (r <= 0) ByteArray(0) else buf.copyOf(r)
            }
        }
        return buildJsonObject {
            put("chunk", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
            put("size", bytes.size)
            put("eof", offset + bytes.size >= size)
        }
    }

    private fun fsWriteChunk(params: JsonObject): JsonObject {
        val root = params["root"]?.stringOrNull()
        requireWritable(root)
        val path = params["path"]?.stringOrNull() ?: throw IllegalArgumentException("path required")
        val offset = (params["offset"]?.stringOrNull() ?: "0").toLongOrNull() ?: 0L
        require(offset >= 0) { "invalid offset" }
        val bytes = android.util.Base64.decode(
            params["chunk"]?.stringOrNull() ?: throw IllegalArgumentException("chunk required"),
            android.util.Base64.DEFAULT)
        if (root == "dedicated") {
            // SAF has no random-access write: on first chunk delete old file, then append.
            if (offset == 0L) dedicated.deleteFile(path)
            val doc = dedicated.docFile(path) ?: dedicated.createFile(path, "application/octet-stream")
                ?: throw IllegalStateException("cannot create file: $path")
            dedicated.resolver.openOutputStream(doc.uri, "wa")?.use { it.write(bytes) }
                ?: throw IllegalStateException("cannot write file: $path")
            return buildJsonObject { put("received", bytes.size) }
        }
        val target = resolvePath(path, root)
        target.parentFile?.mkdirs()
        java.io.RandomAccessFile(target, "rw").use { raf -> raf.seek(offset); raf.write(bytes) }
        return buildJsonObject { put("received", bytes.size) }
    }

    private fun fsRemove(params: JsonObject): JsonObject {
        val root = params["root"]?.stringOrNull()
        requireWritable(root)
        val path = params["path"]?.stringOrNull() ?: throw IllegalArgumentException("path required")
        if (root == "dedicated") {
            require(dedicated.deleteFile(path)) { "cannot delete: $path" }
            return buildJsonObject { put("ok", true) }
        }
        val target = resolvePath(path, root)
        require(target.exists()) { "path not found: $path" }
        require(target.path != fileRoot(root)?.path) { "cannot remove root" }
        if (target.isDirectory) {
            require((target.listFiles() ?: emptyArray()).isEmpty()) { "directory not empty" }
            target.delete()
        } else {
            target.delete()
        }
        return buildJsonObject { put("ok", true) }
    }

    // ---- device.ui.* : this app's own H5 as a named text tree (ui-tree.md) ----
    private suspend fun uiTree(params: JsonObject): JsonObject {
        require(H5UiBridge.isReady()) { "H5 webview not ready" }
        val bounds = params["bounds"]?.jsonPrimitive?.booleanOrNull == true
        val audit = params["audit"]?.jsonPrimitive?.booleanOrNull == true
        return treeResult(H5UiBridge.tree(bounds, audit, allowProtected = pressProtected()))
    }

    private fun treeResult(raw: String): JsonObject {
        val parsed = JsonCodec.json.parseToJsonElement(raw) as JsonObject
        return buildJsonObject {
            put("screen", parsed["screen"] ?: JsonObject(emptyMap()))
            put("ui", parsed["ui"] ?: JsonObject(emptyMap()))
            put("enabled", parsed["enabled"]?.jsonPrimitive?.booleanOrNull ?: true)
        }
    }

    /**
     * Run one semantic action, then wait for the UI to settle: not busy and two
     * consecutive samples identical, up to waitMs. The reply carries the new tree.
     */
    private suspend fun uiAct(params: JsonObject): JsonObject {
        require(H5UiBridge.isReady()) { "H5 webview not ready" }
        val nodeId = params["nodeId"]?.stringOrNull() ?: throw IllegalArgumentException("nodeId required")
        val action = params["action"]?.stringOrNull() ?: throw IllegalArgumentException("action required")
        val value = params["value"]?.stringOrNull()
        val waitMs = params["waitMs"]?.jsonPrimitive?.longOrNull ?: H5UiBridge.WAIT_DEFAULT_MS
        val result = H5UiBridge.actAndSettle(nodeId, action, value, waitMs, allowProtected = pressProtected())
        val settled = result.settled
        val latest = result.tree
        val tree = treeResult(latest)
        return buildJsonObject {
            put("ok", true)
            put("settled", settled)
            put("screen", tree["screen"]!!)
            put("ui", tree["ui"]!!)
        }
    }

    /** Read-only: one node's whole text, which the tree shortens (`cut`). */
    private suspend fun uiText(params: JsonObject): JsonObject {
        require(H5UiBridge.isReady()) { "H5 webview not ready" }
        val nodeId = params["nodeId"]?.stringOrNull() ?: throw IllegalArgumentException("nodeId required")
        val maxChars = params["maxChars"]?.jsonPrimitive?.intOrNull
        val parsed = JsonCodec.json.parseToJsonElement(H5UiBridge.text(nodeId, maxChars)) as JsonObject
        parsed["error"]?.let { throw IllegalStateException(it.jsonPrimitive.content) }
        return parsed
    }

    private fun errorEnvelope(callId: String?, error: String): JsonObject = buildJsonObject {
        callId?.let { put("callId", it) }
        put("error", error)
    }
}
