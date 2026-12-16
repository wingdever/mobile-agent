package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.data.RecordStore
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class RecordTools(
    private val store: RecordStore,
    private val permissions: PermissionGate,
) {
    private val json = JsonCodec.json
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).apply {
        timeZone = TimeZone.getDefault()
    }

    fun specs(): List<JsonObject> = listOf(
        toolSpec("record.list", "列出全部日常记录（id、记录时刻、事件正文），按记录时刻倒序"),
        toolSpec("record.read", "按 id 读取一条日常记录的完整内容", "id" to "记录 id"),
        toolSpec("record.add", "新增一条日常记录，记录时刻由系统自动生成", "event" to "要记下的事件正文"),
        toolSpec("record.update", "按 id 修改一条日常记录的事件正文，记录时刻不变", "id" to "记录 id", "event" to "修改后的事件正文"),
        toolSpec("record.delete", "按 id 永久删除一条日常记录，不可恢复", "id" to "记录 id"),
    )

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        val id = args.long("id")
        val display = if (call.name == "record.delete") {
            id?.let { store.get(it)?.event }?.let { "将永久删除日常记录：$it" } ?: "将永久删除日常记录"
        } else null
        val warning = if (call.name == "record.delete") "此操作不可恢复。" else null
        if (!permissions.authorize(call.name, args.toString(), emit, display, warning)) return "permission denied"
        return runCatching {
            when (call.name) {
                "record.list" -> {
                    val records = store.list()
                    if (records.isEmpty()) "暂无日常记录" else buildString {
                        append("id\ttime\tevent\n")
                        records.forEach { append("${it.id}\t${format(it.time)}\t${it.event}\n") }
                    }.trimEnd()
                }
                "record.read" -> {
                    val recordId = id ?: throw IllegalArgumentException("id 不能为空")
                    val record = store.get(recordId) ?: throw IllegalArgumentException("记录不存在: $recordId")
                    buildJsonObject {
                        put("id", record.id)
                        put("time", format(record.time))
                        put("event", record.event)
                    }.toString()
                }
                "record.add" -> {
                    val event = args.string("event")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("event 不能为空")
                    "ok, record id=${store.add(event)}"
                }
                "record.update" -> {
                    val recordId = id ?: throw IllegalArgumentException("id 不能为空")
                    val event = args.string("event")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("event 不能为空")
                    if (!store.update(recordId, event)) throw IllegalArgumentException("记录不存在: $recordId")
                    "ok"
                }
                "record.delete" -> {
                    val recordId = id ?: throw IllegalArgumentException("id 不能为空")
                    if (!store.delete(recordId)) throw IllegalArgumentException("记录不存在: $recordId")
                    "ok"
                }
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "tool error: ${it.message}" }
    }

    private fun format(time: Long): String = timeFormat.format(Date(time))
}
