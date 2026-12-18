package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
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

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        val id = args.long("id")
        val display = if (call.name == "record_delete") {
            id?.let { store.get(it)?.event }?.let { tr("将永久删除日常记录：$it", "Will permanently delete the journal entry: $it") } ?: tr("将永久删除日常记录", "Will permanently delete a journal entry")
        } else null
        val warning = if (call.name == "record_delete") tr("此操作不可恢复。", "This cannot be undone.") else null
        if (!permissions.authorize(call.name, args.toString(), emit, display, warning)) return "permission denied"
        return runCatching {
            when (call.name) {
                "record_list" -> {
                    val records = store.list()
                    if (records.isEmpty()) tr("暂无日常记录", "No journal entries yet") else buildString {
                        append("id\ttime\tevent\n")
                        records.forEach { append("${it.id}\t${format(it.time)}\t${it.event}\n") }
                    }.trimEnd()
                }
                "record_read" -> {
                    val recordId = id ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
                    val record = store.get(recordId) ?: throw IllegalArgumentException(tr("记录不存在: $recordId", "No such journal entry: $recordId"))
                    buildJsonObject {
                        put("id", record.id)
                        put("time", format(record.time))
                        put("event", record.event)
                    }.toString()
                }
                "record_add" -> {
                    val event = args.string("event")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException(tr("event 不能为空", "event is required"))
                    "ok, record id=${store.add(event)}"
                }
                "record_update" -> {
                    val recordId = id ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
                    val event = args.string("event")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException(tr("event 不能为空", "event is required"))
                    if (!store.update(recordId, event)) throw IllegalArgumentException(tr("记录不存在: $recordId", "No such journal entry: $recordId"))
                    "ok"
                }
                "record_delete" -> {
                    val recordId = id ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
                    if (!store.delete(recordId)) throw IllegalArgumentException(tr("记录不存在: $recordId", "No such journal entry: $recordId"))
                    "ok"
                }
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "tool error: ${it.message}" }
    }

    private fun format(time: Long): String = timeFormat.format(Date(time))
}
