package com.wing.mobileagent.data

import com.wing.mobileagent.config.JsonCodec
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class VoiceExporter(private val store: VoiceStore, private val cacheDir: File) {
    data class ExportResult(val file: File, val name: String)

    suspend fun export(ids: List<Long>): ExportResult {
        val records = if (ids.isEmpty()) store.list() else ids.mapNotNull { store.get(it) }
        val stamp = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(Date())
        val name = if (ids.isEmpty()) "voice-all-$stamp.zip" else "voice-${ids.first()}-$stamp.zip"
        val out = File(cacheDir, name)

        ZipOutputStream(FileOutputStream(out)).use { zip ->
            for (record in records) {
                val dir = record.id.toString()
                zip.putNextEntry(ZipEntry("$dir/"))
                zip.closeEntry()

                var audioMissing = false
                val audio = runCatching { store.resolveAudio(record.audioPath) }.getOrNull()
                if (audio != null && audio.exists()) {
                    zip.putNextEntry(ZipEntry("$dir/${audio.name}"))
                    audio.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                } else {
                    audioMissing = true
                }

                zip.putNextEntry(ZipEntry("$dir/raw.txt"))
                zip.write(record.rawText.toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                zip.putNextEntry(ZipEntry("$dir/corrected.txt"))
                zip.write(record.correctedText.toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                val audioFile = audio?.name ?: record.audioPath.substringAfterLast('/')
                val meta = buildJsonObject {
                    put("id", record.id)
                    put("audioFile", audioFile)
                    put("audioMime", record.audioMime)
                    put("durationMs", record.durationMs)
                    put("createdAt", record.createdAt)
                    put("updatedAt", record.updatedAt)
                    put("status", record.status)
                    put("audioMissing", audioMissing)
                }
                zip.putNextEntry(ZipEntry("$dir/meta.json"))
                zip.write(JsonCodec.json.encodeToString(meta).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return ExportResult(out, name)
    }
}
