package com.wing.mobileagent.tools

import android.util.Log
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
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
                    if (!dir.exists()) throw IllegalArgumentException(tr("目录不存在: $rel（实际路径 ${dir.path}）", "Folder not found: $rel (actual path ${dir.path})"))
                    if (!dir.isDirectory) throw IllegalArgumentException(tr("不是目录: $rel（实际路径 ${dir.path}）", "Not a folder: $rel (actual path ${dir.path})"))
                    val listed = dir.listFiles()
                        ?: throw IllegalStateException(tr("无法读取目录内容（权限或 I/O 错误）: ${dir.path}", "Cannot read the folder (permission or I/O error): ${dir.path}"))
                    Log.d("FsListDiag", "path=$rel resolved=${dir.path} count=${listed.size} " +
                        listed.joinToString { "${it.name}${if (it.isDirectory) "/DIR" else "/FILE"}" })
                    val dirs = listed.filter { it.isDirectory }.sortedBy { it.name }
                    val regular = listed.filter { !it.isDirectory }.sortedBy { it.name }
                    val body = buildString {
                        append(tr("目录：${dir.path}\n", "Folder: ${dir.path}\n"))
                        append(tr("共 ${listed.size} 项：${dirs.size} 个目录，${regular.size} 个文件\n", "${listed.size} items: ${dirs.size} folders, ${regular.size} files\n"))
                        append(tr("[目录]\n", "[folders]\n"))
                        if (dirs.isEmpty()) append(tr("（无）\n", "(none)\n"))
                        else dirs.forEach { append("d ${it.name}\n") }
                        append(tr("[文件]\n", "[files]\n"))
                        if (regular.isEmpty()) append(tr("（无）\n", "(none)\n"))
                        else regular.forEach { append("f ${it.name} ${it.length()}\n") }
                    }
                    body.trimEnd()
                }
                "fs_mkdir" -> {
                    val target = resolve(base, args.string("path").orEmpty())
                    if (!target.mkdirs() && !target.isDirectory) throw IllegalStateException(tr("新建目录失败", "Creating the folder failed"))
                    "ok"
                }
                "fs_move" -> {
                    val from = resolve(base, args.string("from").orEmpty())
                    val to = resolve(base, args.string("to").orEmpty())
                    require(from.exists()) { tr("源不存在", "Source not found") }
                    require(!to.exists()) { tr("目标已存在，不允许覆盖", "Target already exists; overwriting is not allowed") }
                    to.parentFile?.mkdirs()
                    require(from.renameTo(to)) { tr("移动失败", "Move failed") }
                    "ok"
                }
                "fs_delete" -> {
                    val target = resolve(base, args.string("path").orEmpty())
                    require(target.exists()) { tr("目标不存在", "Target not found") }
                    if (target.isDirectory && target.listFiles().orEmpty().isNotEmpty()) {
                        throw IllegalArgumentException(tr("目录非空，请先清空后再删除", "Folder is not empty; empty it before deleting"))
                    }
                    require(target.delete()) { tr("删除失败", "Delete failed") }
                    "ok"
                }
                "fs_search" -> search(base, args)
                "fs_stat" -> stat(base, args.string("path").orEmpty())
                "forward_task" -> "forwarding is unavailable"
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "tool error: ${it.message}" }
    }

    private fun describe(name: String, args: JsonObject, base: File): Pair<String?, String?> = when (name) {
        "fs_delete" -> args.string("path").orEmpty().let { tr("将永久删除：$it", "Will permanently delete: $it") } to tr("此操作不可恢复。", "This cannot be undone.")
        "fs_move" -> "${args.string("from").orEmpty()} → ${args.string("to").orEmpty()}".let { tr("将移动：$it", "Will move: $it") } to null
        "fs_write" -> args.string("path").orEmpty().let { tr("将写入文件：$it", "Will write the file: $it") } to null
        "fs_mkdir" -> args.string("path").orEmpty().let { tr("将新建目录：$it", "Will create the folder: $it") } to null
        else -> null to null
    }

    private fun resolve(base: File, relative: String): File {
        val clean = relative.trim().trimStart('/').replace('\\', '/')
        if (clean.isEmpty()) return File(base.canonicalFile.path)
        if (clean.split("/").any { it == ".." }) throw SecurityException(tr("路径越界: $relative", "Path outside the allowed folder: $relative"))
        val root = base.canonicalFile.path
        val target = File(root, clean).canonicalFile
        if (target.path != root && !target.path.startsWith(root + File.separator)) {
            throw SecurityException(tr("路径越界: $relative", "Path outside the allowed folder: $relative"))
        }
        return target
    }

    private fun search(base: File, args: JsonObject): String {
        val start = resolve(base, args.string("path").orEmpty())
        require(start.isDirectory) { tr("起始路径不是目录", "Start path is not a folder") }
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
        val body = if (matches.size >= MAX_RESULTS) lines + tr("…（结果已截断至 $MAX_RESULTS 条）", "… (results cut to $MAX_RESULTS)") else lines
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
        require(target.exists()) { tr("目标不存在", "Target not found") }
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
