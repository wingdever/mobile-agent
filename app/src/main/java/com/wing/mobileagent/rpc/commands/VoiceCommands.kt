package com.wing.mobileagent.rpc.commands

import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.data.VoiceRecordEntity
import com.wing.mobileagent.data.VoiceStore
import com.wing.mobileagent.model.AsrClient
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.rpc.RpcRegistry
import com.wing.mobileagent.rpc.notFound
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** Voice notes and one-off transcription: voice.*, asr.once (mobile-agent only). */
fun RpcRegistry.defineVoiceCommands(voiceStore: VoiceStore, asrClient: AsrClient, providers: ProviderRegistry) {
    val v = VoiceHandlers(voiceStore, asrClient, providers)
    define("voice.create", setOf("audioPath", "audioMime", "durationMs"), check = {
        require(it.string("audioPath") != null) { tr("audioPath 不能为空", "audioPath is required") }
        require(it.string("audioMime") != null) { tr("audioMime 不能为空", "audioMime is required") }
        requireParam(it, "durationMs")
    }) { params, _ -> v.voiceCreate(params) }
    define("voice.list") { _, _ -> v.voiceList() }
    define("voice.get", setOf("id"), check = { requireParam(it, "id") }) { params, _ -> v.voiceGet(params) }
    define("voice.transcribe", setOf("id"), check = { requireParam(it, "id") }) { params, _ -> v.voiceTranscribe(params) }
    define("voice.update", setOf("id", "correctedText"), check = { requireParam(it, "id"); requireParam(it, "correctedText") }) { params, _ ->
        v.voiceUpdate(params)
    }
    define("voice.delete", setOf("id"), check = { requireParam(it, "id") }) { params, _ -> v.voiceDelete(params) }
    define("asr.once", setOf("audioPath")) { params, _ -> v.asrOnce(params) }
}

private class VoiceHandlers(
    private val voiceStore: VoiceStore,
    private val asrClient: AsrClient,
    private val providers: ProviderRegistry,
) {
    private fun voiceRecordJson(record: VoiceRecordEntity): JsonObject =
        buildJsonObject {
            put("id", record.id)
            put("audioPath", record.audioPath)
            put("audioMime", record.audioMime)
            put("durationMs", record.durationMs)
            put("rawText", record.rawText)
            put("correctedText", record.correctedText)
            put("status", record.status)
            put("createdAt", record.createdAt)
            put("updatedAt", record.updatedAt)
            record.error?.let { put("error", it) }
        }

    suspend fun voiceCreate(params: JsonObject): JsonObject {
        val audioPath = params.string("audioPath")!!
        val audioMime = params.string("audioMime")!!
        val durationMs = params.long("durationMs") ?: throw IllegalArgumentException(tr("durationMs 非法", "invalid durationMs"))
        val id = voiceStore.create(audioPath, audioMime, durationMs)
        return voiceRecordJson(voiceStore.get(id)!!)
    }

    suspend fun voiceList(): JsonObject {
        val records = voiceStore.list().map { voiceRecordJson(it) }
        return buildJsonObject { put("records", json.encodeToJsonElement(records)) }
    }

    suspend fun voiceGet(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 非法", "invalid id"))
        val record = voiceStore.get(id) ?: throw notFound(tr("录音不存在: $id", "No such recording: $id"))
        return buildJsonObject { put("record", voiceRecordJson(record)) }
    }

    /**
     * Transcribe a fresh recording without keeping it (voice commands). The
     * audio is deleted afterwards; a file a voice record refers to is refused,
     * so this can never remove a saved recording.
     */
    suspend fun asrOnce(params: JsonObject): JsonObject {
        val path = params.string("audioPath")?.trim().orEmpty()
        require(path.isNotEmpty()) { tr("audioPath 不能为空", "audioPath is required") }
        val audio = voiceStore.resolveAudio(path)
        // Compare resolved files: "/x.m4a" or "a/../x.m4a" must not reach a saved recording.
        require(voiceStore.list().none { runCatching { voiceStore.resolveAudio(it.audioPath) }.getOrNull() == audio }) {
            tr("该录音已保存，不能用于一次性转写", "This recording is saved; it cannot be used for a one-off transcription")
        }
        require(audio.isFile) { tr("音频文件不存在: $path", "Audio file not found: $path") }
        try {
            return buildJsonObject { put("text", asrClient.transcribe(providers.resolveAsr(null), audio).trim()) }
        } finally {
            audio.delete()
        }
    }

    suspend fun voiceTranscribe(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 非法", "invalid id"))
        val record = voiceStore.get(id) ?: throw notFound(tr("录音不存在: $id", "No such recording: $id"))
        val text = runCatching {
            val target = providers.resolveAsr(null)
            val audio = voiceStore.resolveAudio(record.audioPath)
            require(audio.exists()) { tr("音频文件不存在: ${record.audioPath}", "Audio file not found: ${record.audioPath}") }
            asrClient.transcribe(target, audio)
        }.getOrElse { e ->
            voiceStore.markError(id, e.message ?: e::class.java.simpleName)
            return voiceRecordJson(voiceStore.get(id)!!)
        }
        voiceStore.markTranscribed(id, text)
        return voiceRecordJson(voiceStore.get(id)!!)
    }

    suspend fun voiceUpdate(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 非法", "invalid id"))
        val correctedText = params.string("correctedText")!!
        if (!voiceStore.updateCorrected(id, correctedText)) throw notFound(tr("录音不存在: $id", "No such recording: $id"))
        return voiceRecordJson(voiceStore.get(id)!!)
    }

    suspend fun voiceDelete(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 非法", "invalid id"))
        if (!voiceStore.delete(id)) throw notFound(tr("录音不存在: $id", "No such recording: $id"))
        return ok()
    }
}
