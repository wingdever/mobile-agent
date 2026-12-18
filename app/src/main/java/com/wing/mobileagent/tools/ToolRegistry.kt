package com.wing.mobileagent.tools

import android.util.Log
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.workspace.Workspace
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

class ToolRegistry(
    private val workspace: Workspace,
    private val permissions: PermissionGate,
) {
    private val json = JsonCodec.json

    suspend fun execute(call: ToolCall, root: File?, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        val base = root ?: workspace.rootFile()
        val (display, warning) = describe(call.name, args, base)
        if (!permissions.authorize(call.name, args.toString(), emit, display, warning)) return "permission denied"
        return runCatching {
            when (call.name) {
                "fs_read" -> resolve(base, args.string("path").orEmpty()).readText()
                "fs_write" -> {
                    val target = resolve(base, args.string("path").orEmpty())
                    target.parentFile?.mkdirs()
                    target.writeText(args.string("text").orEmpty())
                    "ok"
                }
                "fs_list" -> {
                    val rel = args.string("path").orEmpty()
                    val dir = resolve(base, rel)
                    if (!dir.exists()) throw IllegalArgumentException("目录不存在: $rel（实际路径 ${dir.path}）")
                    if (!dir.isDirectory) throw IllegalArgumentException("不是目录: $rel（实际路径 ${dir.path}）")
                    val listed = dir.listFiles()
                        ?: throw IllegalStateException("无法读取目录内容（权限或 I/O 错误）: ${dir.path}")
                    Log.d("FsListDiag", "path=$rel resolved=${dir.path} count=${listed.size} " +
                        listed.joinToString { "${it.name}${if (it.isDirectory) "/DIR" else "/FILE"}" })
                    val dirs = listed.filter { it.isDirectory }.sortedBy { it.name }
                    val regular = listed.filter { !it.isDirectory }.sortedBy { it.name }
                    val body = buildString {
                        append("目录：${dir.path}\n")
                        append("共 ${listed.size} 项：${dirs.size} 个目录，${regular.size} 个文件\n")
                        append("[目录]\n")
                        if (dirs.isEmpty()) append("（无）\n")
                        else dirs.forEach { append("d ${it.name}\n") }
                        append("[文件]\n")
                        if (regular.isEmpty()) append("（无）\n")
                        else regular.forEach { append("f ${it.name} ${it.length()}\n") }
                    }
                    body.trimEnd()
                }
                "fs_mkdir" -> {
                    val target = resolve(base, args.string("path").orEmpty())
                    if (!target.mkdirs() && !target.isDirectory) throw IllegalStateException("新建目录失败")
                    "ok"
                }
                "fs_move" -> {
                    val from = resolve(base, args.string("from").orEmpty())
                    val to = resolve(base, args.string("to").orEmpty())
                    require(from.exists()) { "源不存在" }
                    require(!to.exists()) { "目标已存在，不允许覆盖" }
                    to.parentFile?.mkdirs()
                    require(from.renameTo(to)) { "移动失败" }
                    "ok"
                }
                "fs_delete" -> {
                    val target = resolve(base, args.string("path").orEmpty())
                    require(target.exists()) { "目标不存在" }
                    if (target.isDirectory && target.listFiles().orEmpty().isNotEmpty()) {
                        throw IllegalArgumentException("目录非空，请先清空后再删除")
                    }
                    require(target.delete()) { "删除失败" }
                    "ok"
                }
                "fs_search" -> search(base, args)
                "fs_stat" -> stat(base, args.string("path").orEmpty())
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "tool error: ${it.message}" }
    }

    private fun describe(name: String, args: JsonObject, base: File): Pair<String?, String?> = when (name) {
        "fs_delete" -> "将永久删除：${args.string("path").orEmpty()}" to "此操作不可恢复。"
        "fs_move" -> "将移动：${args.string("from").orEmpty()} → ${args.string("to").orEmpty()}" to null
        "fs_write" -> "将写入文件：${args.string("path").orEmpty()}" to null
        "fs_mkdir" -> "将新建目录：${args.string("path").orEmpty()}" to null
        else -> null to null
    }

    private fun resolve(base: File, relative: String): File {
        val clean = relative.trim().trimStart('/').replace('\\', '/')
        if (clean.isEmpty()) return File(base.canonicalFile.path)
        if (clean.split("/").any { it == ".." }) throw SecurityException("路径越界: $relative")
        val root = base.canonicalFile.path
        val target = File(root, clean).canonicalFile
        if (target.path != root && !target.path.startsWith(root + File.separator)) {
            throw SecurityException("路径越界: $relative")
        }
        return target
    }

    private fun search(base: File, args: JsonObject): String {
        val start = resolve(base, args.string("path").orEmpty())
        require(start.isDirectory) { "起始路径不是目录" }
        val nameFilter = args.string("name")?.takeIf { it.isNotBlank() }
        val kind = args.string("kind")?.takeIf { it.isNotBlank() }
        val minSize = args.long("minSize")
        val maxSize = args.long("maxSize")
        val after = args.long("modifiedAfter")
        val before = args.long("modifiedBefore")
        val rootPath = base.canonicalFile.path
        val matches = mutableListOf<File>()

        fun walk(dir: File) {
            if (matches.size >= MAX_RESULTS) return
            (dir.listFiles() ?: return).forEach { entry ->
                if (matches.size >= MAX_RESULTS) return@forEach
                if (entry.isDirectory) walk(entry)
                if (matchesRaw(entry, nameFilter, kind, minSize, maxSize, after, before)) matches.add(entry)
                if (matches.size >= MAX_RESULTS) return@forEach
            }
        }
        walk(start)
        val lines = matches.map { entry ->
            val rel = entry.canonicalFile.path.removePrefix(rootPath).trimStart('/')
            "${if (entry.isDirectory) "d" else "f"} $rel ${entry.length()} ${entry.lastModified()}"
        }
        val header = "isDirectory relativePath sizeBytes lastModified"
        val body = if (matches.size >= MAX_RESULTS) lines + "…（结果已截断至 $MAX_RESULTS 条）" else lines
        return (listOf(header) + body).joinToString("\n")
    }

    private fun matchesRaw(
        file: File,
        nameFilter: String?,
        kind: String?,
        minSize: Long?,
        maxSize: Long?,
        after: Long?,
        before: Long?,
    ): Boolean {
        if (nameFilter != null && !file.name.contains(nameFilter, ignoreCase = true)) return false
        if (kind == "file" && file.isDirectory) return false
        if (kind == "dir" && !file.isDirectory) return false
        val size = if (file.isFile) file.length() else 0L
        if (minSize != null && size < minSize) return false
        if (maxSize != null && size > maxSize) return false
        val modified = file.lastModified()
        if (after != null && modified < after) return false
        if (before != null && modified > before) return false
        return true
    }

    private fun stat(base: File, relative: String): String {
        val target = resolve(base, relative)
        require(target.exists()) { "目标不存在" }
        return buildJsonObject {
            put("name", target.name)
            put("isDirectory", target.isDirectory)
            put("size", if (target.isFile) target.length() else 0L)
            put("lastModified", target.lastModified())
        }.toString()
    }

    companion object {
        const val MAX_RESULTS = 500
    }
}
