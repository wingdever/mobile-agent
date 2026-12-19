package com.wing.mobileagent.data

import com.wing.mobileagent.config.tr
import java.io.File

class VoiceStore(private val dao: VoiceDao, private val voicesDir: File) {

    private fun resolve(relative: String): File {
        val clean = relative.trim().trimStart('/').replace('\\', '/')
        require(clean.isNotBlank()) { tr("音频路径不能为空", "Audio path cannot be empty") }
        val root = voicesDir.canonicalFile
        val target = File(root, clean).canonicalFile
        if (target.path != root.path && !target.path.startsWith(root.path + File.separator)) {
            throw SecurityException(tr("路径越界: $relative", "Path outside the allowed folder: $relative"))
        }
        return target
    }

    fun newAudioFile(): File {
        voicesDir.mkdirs()
        return File(voicesDir, "${System.currentTimeMillis()}.m4a")
    }

    fun resolveAudio(relative: String): File = resolve(relative)

    suspend fun list(): List<VoiceRecordEntity> = dao.listVoiceRecords()

    suspend fun get(id: Long): VoiceRecordEntity? = dao.getVoiceRecord(id)

    suspend fun create(audioPath: String, audioMime: String, durationMs: Long): Long {
        val now = System.currentTimeMillis()
        return dao.insertVoiceRecord(
            VoiceRecordEntity(
                audioPath = audioPath,
                audioMime = audioMime,
                durationMs = durationMs,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    suspend fun updateCorrected(id: Long, correctedText: String): Boolean {
        if (dao.getVoiceRecord(id) == null) return false
        dao.updateVoiceCorrected(id, correctedText, System.currentTimeMillis())
        return true
    }

    suspend fun markTranscribed(id: Long, rawText: String): Boolean {
        if (dao.getVoiceRecord(id) == null) return false
        dao.markVoiceTranscribed(id, rawText, System.currentTimeMillis())
        return true
    }

    suspend fun markError(id: Long, error: String): Boolean {
        if (dao.getVoiceRecord(id) == null) return false
        dao.markVoiceError(id, error, System.currentTimeMillis())
        return true
    }

    suspend fun delete(id: Long): Boolean {
        val record = dao.getVoiceRecord(id) ?: return false
        runCatching { resolve(record.audioPath).takeIf { it.exists() }?.delete() }
        dao.deleteVoiceRecord(id)
        return true
    }
}
