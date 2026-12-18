package com.wing.mobileagent.model

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

class AsrClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()
    private val json = JsonCodec.json

    suspend fun transcribe(target: AsrTarget, audio: File): String = withContext(Dispatchers.IO) {
        val mediaType = "audio/mp4".toMediaType()
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", target.model)
        if (!target.language.isNullOrBlank()) {
            body.addFormDataPart("language", target.language)
        }
        body.addFormDataPart("file", audio.name, audio.asRequestBody(mediaType))
        val requestBody = body.build()

        val request = Request.Builder()
            .url("${target.baseUrl}/audio/transcriptions")
            .header("Authorization", "Bearer ${target.apiKey}")
            .post(requestBody)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val detail = response.body?.string().orEmpty().take(500)
                throw IllegalStateException(tr("语音转写失败 ${response.code}: $detail", "Transcription failed ${response.code}: $detail"))
            }
            val text = response.body?.string().orEmpty()
            val element = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject
            val transcript = (element?.get("text") as? JsonPrimitive)?.content?.trim()
            if (transcript.isNullOrEmpty()) {
                throw IllegalStateException(tr("语音转写响应为空或缺少 text: ${text.take(200)}", "Transcription response is empty or has no text: ${text.take(200)}"))
            }
            transcript
        }
    }
}
