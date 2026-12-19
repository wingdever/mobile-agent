package com.wing.mobileagent.rpc.commands

import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.string
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.rpc.RpcRegistry
import com.wing.mobileagent.storage.DeviceStorage
import com.wing.mobileagent.storage.StorageAccess
import com.wing.mobileagent.workspace.Workspace
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/**
 * File access, in three widening levels: fs.read (workspace), app.storage
 * (filesDir) and storage.access (folders the user granted).
 */
fun RpcRegistry.defineStorageCommands(
    workspace: Workspace,
    permissions: PermissionGate,
    externalStorage: StorageAccess,
    deviceStorage: DeviceStorage,
    filesDir: File,
) {
    define("fs.read", setOf("path"), check = { requireParam(it, "path") }) { params, emit ->
        fsRead(workspace, permissions, params, emit)
    }
    define("storage.access", setOf("op", "path", "scope", "id"), check = {
        requireParam(it, "op")
        when (it.string("op").orEmpty()) {
            "managed.activate", "managed.remove" -> requireParam(it, "id")
            "managed.add" -> requireParam(it, "path")
        }
    }) { params, _ -> storageAccess(workspace, externalStorage, deviceStorage, params) }
    define("app.storage", setOf("op", "path"), check = { requireParam(it, "op") }) { params, _ ->
        appStorage(filesDir, params)
    }
}

private suspend fun fsRead(workspace: Workspace, permissions: PermissionGate, params: JsonObject, emit: (RpcEvent) -> Unit): JsonObject {
    val path = params.string("path").orEmpty()
    val arguments = buildJsonObject { put("path", path) }.toString()
    if (!permissions.authorize("fs.read", arguments, emit)) throw SecurityException("permission denied: fs.read")
    val target = workspace.resolve(path)
    return buildJsonObject {
        put("path", path)
        put("isDirectory", target.isDirectory)
        if (target.isDirectory) {
            put("truncated", false)
            put("content", "")
            val entries = workspace.list(path).map { entry ->
                buildJsonObject {
                    put("name", entry.name)
                    put("isDirectory", entry.isDir)
                    put("size", entry.size)
                }
            }
            put("entries", json.encodeToJsonElement(entries))
        } else {
            val size = target.length()
            val text = target.readText()
            put("truncated", size > MAX_READ)
            put("content", if (text.length > MAX_READ) text.substring(0, MAX_READ) else text)
        }
    }
}

private fun storageAccess(workspace: Workspace, externalStorage: StorageAccess, deviceStorage: DeviceStorage, params: JsonObject): JsonObject {
    val op = params.string("op").orEmpty()
    val scope = params.string("scope").orEmpty().ifEmpty { "dedicated" }
    val path = params.string("path").orEmpty()
    val id = params.string("id").orEmpty()
    require(scope == "dedicated" || scope == "managed") { tr("未知 scope: $scope", "Unknown scope: $scope") }
    return when (op) {
        "status" -> when (scope) {
            "managed" -> buildJsonObject {
                put("authorized", deviceStorage.isAuthorized())
                put("entries", json.encodeToJsonElement(deviceStorage.entries().map { entry ->
                    buildJsonObject {
                        put("id", entry.id)
                        put("path", entry.path)
                        put("name", entry.name)
                    }
                }))
                put("activeId", deviceStorage.activeId())
            }
            else -> buildJsonObject {
                put("authorized", externalStorage.isAuthorized())
                put("rootName", externalStorage.rootName())
            }
        }
        "list" -> buildJsonObject {
            val items = when (scope) {
                "managed" -> deviceStorage.list(path)
                else -> externalStorage.list(path)
            }
            val entries = items.map { entry ->
                buildJsonObject {
                    put("name", entry.name)
                    put("isDirectory", entry.isDir)
                    put("size", entry.size)
                }
            }
            put("entries", json.encodeToJsonElement(entries))
        }
        "read" -> buildJsonObject {
            val (content, truncated) = when (scope) {
                "managed" -> deviceStorage.readText(path) to deviceStorage.truncated
                else -> externalStorage.readText(path) to externalStorage.truncated
            }
            put("content", content)
            put("truncated", truncated)
        }
        "import" -> {
            val name = path.substringAfterLast('/').substringAfterLast('\\')
            require(name.isNotBlank()) { tr("文件名不能为空", "File name cannot be empty") }
            val bytes = when (scope) {
                "managed" -> deviceStorage.readBytes(path)
                else -> externalStorage.readBytes(path)
            }
            workspace.import(name, bytes)
            ok()
        }
        "managed.browse" -> {
            val result = deviceStorage.browse(path)
            buildJsonObject {
                put("root", result.root)
                put("entries", json.encodeToJsonElement(result.entries.map { entry ->
                    buildJsonObject {
                        put("name", entry.name)
                        put("path", entry.path)
                        put("isDirectory", entry.isDirectory)
                    }
                }))
            }
        }
        "managed.add" -> buildJsonObject {
            val entry = deviceStorage.add(path)
            put("id", entry.id)
            put("path", entry.path)
            put("name", entry.name)
        }
        "managed.activate" -> { deviceStorage.activate(id); ok() }
        "managed.remove" -> { deviceStorage.remove(id); ok() }
        "dedicated.reset" -> { externalStorage.revoke(); ok() }
        else -> throw IllegalArgumentException(tr("未知 op: $op", "Unknown op: $op"))
    }
}

private fun appStorage(filesDir: File, params: JsonObject): JsonObject {
    val op = params.string("op").orEmpty()
    val relative = params.string("path").orEmpty()
    val root = filesDir.canonicalFile
    fun resolve(): File {
        val clean = relative.trim().trimStart('/').replace('\\', '/')
        val target = if (clean.isEmpty()) root else File(root, clean).canonicalFile
        if (target.path != root.path && !target.path.startsWith(root.path + File.separator)) {
            throw SecurityException(tr("路径越界: $relative", "Path outside the allowed folder: $relative"))
        }
        return target
    }
    return when (op) {
        "list" -> buildJsonObject {
            val target = resolve()
            val entries = (target.listFiles() ?: emptyArray())
                .sortedWith(compareBy({ !it.isDirectory }, { it.name }))
                .map { entry ->
                    buildJsonObject {
                        put("name", entry.name)
                        put("isDirectory", entry.isDirectory)
                        put("size", if (entry.isFile) entry.length() else 0L)
                    }
                }
            put("entries", json.encodeToJsonElement(entries))
        }
        "read" -> buildJsonObject {
            val target = resolve()
            if (!target.isFile) throw IllegalArgumentException(tr("不是文件: $relative", "Not a file: $relative"))
            val size = target.length()
            val text = target.readText()
            put("content", if (text.length > MAX_READ) text.substring(0, MAX_READ) else text)
            put("truncated", size > MAX_READ)
        }
        else -> throw IllegalArgumentException(tr("未知 op: $op", "Unknown op: $op"))
    }
}
