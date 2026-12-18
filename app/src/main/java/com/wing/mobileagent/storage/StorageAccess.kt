package com.wing.mobileagent.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.wing.mobileagent.config.tr

data class StorageEntry(val name: String, val isDir: Boolean, val size: Long)

// 通过 SAF 授权目录树访问应用外（本机）存储，URI 权限持久化到 SharedPreferences。
class StorageAccess(private val context: Context) {
    private val prefs = context.getSharedPreferences("external_storage", Context.MODE_PRIVATE)
    private var rootUri: Uri? = prefs.getString("tree_uri", null)?.let { Uri.parse(it) }

    fun isAuthorized(): Boolean = rootUri != null

    fun rootName(): String = rootUri
        ?.let { DocumentFile.fromTreeUri(context, it)?.name }
        .orEmpty()

    fun authorize(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        rootUri = uri
        prefs.edit().putString("tree_uri", uri.toString()).apply()
    }

    fun revoke() {
        rootUri?.let { uri ->
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.releasePersistableUriPermission(uri, flags)
            }
        }
        rootUri = null
        prefs.edit().remove("tree_uri").apply()
    }

    val resolver = context.contentResolver

    fun docFile(relative: String): DocumentFile? = resolve(relative)

    fun createFile(relative: String, mime: String): DocumentFile? {
        val clean = relative.trim().trimStart('/').replace('\\', '/')
        val pos = clean.lastIndexOf('/')
        val parent = if (pos < 0) rootUri?.let { DocumentFile.fromTreeUri(context, it) }
        else resolve(clean.substring(0, pos))?.takeIf { it.isDirectory }
        val name = if (pos < 0) clean else clean.substring(pos + 1)
        return if (parent != null && name.isNotBlank()) parent.createFile(mime, name) else null
    }

    fun deleteFile(relative: String): Boolean = resolve(relative)?.delete() ?: false

    private fun resolve(relative: String): DocumentFile? {
        var current = rootUri?.let { DocumentFile.fromTreeUri(context, it) } ?: return null
        val clean = relative.trim().trimStart('/').replace('\\', '/')
        if (clean.isEmpty()) return current
        for (segment in clean.split("/").filter { it.isNotBlank() }) {
            if (segment == "..") return null
            current = current.findFile(segment) ?: return null
        }
        return current
    }

    fun list(relative: String): List<StorageEntry> {
        val dir = resolve(relative)?.takeIf { it.isDirectory } ?: return emptyList()
        return dir.listFiles()
            .map { StorageEntry(it.name.orEmpty(), it.isDirectory, if (it.isFile) it.length() else 0) }
            .filter { it.name.isNotBlank() }
            .sortedWith(compareBy({ !it.isDir }, { it.name }))
    }

    fun readBytes(relative: String): ByteArray {
        val file = resolve(relative)?.takeIf { it.isFile }
            ?: throw IllegalStateException(tr("文件不存在: $relative", "File not found: $relative"))
        return context.contentResolver.openInputStream(file.uri)?.use { it.readBytes() }
            ?: throw IllegalStateException(tr("无法读取文件: $relative", "Cannot read file: $relative"))
    }

    fun readText(relative: String): String {
        truncated = false
        val bytes = readBytes(relative)
        return if (bytes.size > MAX_TEXT) {
            bytes.copyOf(MAX_TEXT).toString(Charsets.UTF_8)
        } else {
            bytes.toString(Charsets.UTF_8)
        }.also {
            if (bytes.size > MAX_TEXT) truncated = true
        }
    }

    var truncated: Boolean = false
        private set

    companion object {
        const val MAX_TEXT = 200000
    }
}
