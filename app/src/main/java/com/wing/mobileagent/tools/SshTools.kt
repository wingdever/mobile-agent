package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.ssh.SshClient
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/**
 * ssh_* tools: run commands and work with files on the one host set up under
 * Settings › SSH. ssh_exec and ssh_write ask first (PermissionGate template),
 * showing the exact command or file.
 */
class SshTools(private val client: SshClient, private val permissions: PermissionGate) {
    private val json = JsonCodec.json

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments.ifBlank { "{}" }) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        val (display, warning) = describe(call.name, args)
        if (!permissions.authorize(call.name, args.toString(), emit, display, warning)) return "permission denied"
        return try {
            when (call.name) {
                "ssh_exec" -> exec(args)
                "ssh_list" -> list(args.string("path").orEmpty())
                "ssh_read" -> read(args.string("path").orEmpty())
                "ssh_write" -> {
                    val path = args.string("path").orEmpty()
                    require(path.isNotBlank()) { tr("path 不能为空", "path is required") }
                    client.write(path, args.string("text").orEmpty())
                    "ok"
                }
                else -> "unknown tool: ${call.name}"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "error: ${e.message ?: e::class.java.simpleName}"
        }
    }

    private fun describe(name: String, args: JsonObject): Pair<String?, String?> = when (name) {
        "ssh_exec" -> tr("将在 ${client.target()} 上运行：\n", "Will run on ${client.target()}:\n") + args.string("command").orEmpty() to
            tr("命令会直接在服务器上执行。", "The command runs on the server as is.")
        "ssh_write" -> tr("将在 ${client.target()} 上写入：", "Will write on ${client.target()}: ") + args.string("path").orEmpty() to
            tr("已存在的文件会被覆盖。", "An existing file is overwritten.")
        else -> null to null
    }

    private suspend fun exec(args: JsonObject): String {
        val command = args.string("command").orEmpty()
        require(command.isNotBlank()) { tr("command 不能为空", "command is required") }
        val timeout = (args.long("timeoutSeconds") ?: DEFAULT_TIMEOUT_S).coerceIn(1, MAX_TIMEOUT_S) * 1000
        val r = client.exec(command, timeout)
        return buildString {
            append(if (r.timedOut) "timed out after ${timeout / 1000}s (command stopped)" else "exit code: ${r.exitCode}")
            append("\n[stdout]\n").append(r.stdout.ifEmpty { "(empty)" }.trimEnd())
            if (r.stderr.isNotEmpty()) append("\n[stderr]\n").append(r.stderr.trimEnd())
        }
    }

    private suspend fun list(path: String): String {
        val entries = client.list(path)
        val dirs = entries.filter { it.isDirectory }
        val files = entries.filter { !it.isDirectory }
        return buildString {
            append(tr("目录：", "Folder: ")).append(path.ifBlank { "~" }).append('\n')
            append(tr("[目录]\n", "[folders]\n"))
            if (dirs.isEmpty()) append(tr("（无）\n", "(none)\n")) else dirs.forEach { append("d ${it.name}\n") }
            append(tr("[文件]\n", "[files]\n"))
            if (files.isEmpty()) append(tr("（无）\n", "(none)\n")) else files.forEach { append("f ${it.name} ${it.size}\n") }
        }.trimEnd()
    }

    private suspend fun read(path: String): String {
        require(path.isNotBlank()) { tr("path 不能为空", "path is required") }
        val (text, cut) = client.read(path, MAX_READ)
        return if (cut) text + tr("\n…（只读取了前 $MAX_READ 字节）", "\n… (only the first $MAX_READ bytes were read)") else text
    }

    companion object {
        const val DEFAULT_TIMEOUT_S = 60L
        const val MAX_TIMEOUT_S = 600L
        const val MAX_READ = 100_000
    }
}
