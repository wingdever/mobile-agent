package com.wing.mobileagent.storage

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID

@Serializable
data class ManagedEntry(val id: String, val path: String, val name: String)

data class DeviceBrowseEntry(val name: String, val path: String, val isDirectory: Boolean)
data class BrowseResult(val root: String, val entries: List<DeviceBrowseEntry>)

// 设备目录：通过「所有文件访问权限」用 File API 直接访问绝对路径，不依赖 SAF。
// 条目只存路径，权限由系统单独授予；首次初始化预置 Download 本身。
class DeviceStorage(private val context: Context) {
    private val prefs = context.getSharedPreferences("external_storage", Context.MODE_PRIVATE)

    var truncated: Boolean = false
        private set

    fun isAuthorized(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    fun entries(): List<ManagedEntry> {
        ensureInitialized()
        val raw = prefs.getString(KEY_ENTRIES, null) ?: return emptyList()
        return runCatching { JsonCodec.json.decodeFromString<List<ManagedEntry>>(raw) }
            .getOrDefault(emptyList())
    }

    fun activeId(): String? = prefs.getString(KEY_ACTIVE_ID, null)

    fun active(): ManagedEntry? {
        val id = activeId() ?: return null
        return entries().firstOrNull { it.id == id }
    }

    fun add(path: String): ManagedEntry {
        val dir = File(path).canonicalFile
        require(dir.exists() && dir.isDirectory) { tr("目录不存在: $path", "Folder not found: $path") }
        val current = entries().toMutableList()
        current.firstOrNull { it.path == dir.path }?.let { return it }
        val entry = ManagedEntry(UUID.randomUUID().toString(), dir.path, dir.name)
        val next = current + entry
        save(next, activeId() ?: entry.id)
        return entry
    }

    fun activate(id: String) {
        require(entries().any { it.id == id }) { tr("目录不存在: $id", "Folder not found: $id") }
        prefs.edit().putString(KEY_ACTIVE_ID, id).apply()
    }

    fun remove(id: String) {
        val next = entries().filterNot { it.id == id }
        val nextActive = if (activeId() == id) next.firstOrNull()?.id else activeId()
        save(next, nextActive)
    }

    private fun save(entries: List<ManagedEntry>, activeId: String?) {
        prefs.edit()
            .putString(KEY_ENTRIES, JsonCodec.json.encodeToString(entries))
            .putString(KEY_ACTIVE_ID, activeId)
            .putBoolean(KEY_INITIALIZED, true)
            .apply()
    }

    private fun ensureInitialized() {
        if (prefs.getBoolean(KEY_INITIALIZED, false)) return
        val download = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val entry = ManagedEntry(ID_DOWNLOAD, download.absolutePath, download.name)
        save(listOf(entry), entry.id)
    }

    private fun resolve(relative: String): File? {
        val root = active()?.path?.let { File(it).canonicalFile } ?: return null
        val clean = relative.trim().trimStart('/').replace('\\', '/')
        if (clean.isEmpty()) return root
        if (clean.split("/").any { it == ".." }) return null
        val target = File(root, clean).canonicalFile
        if (target.path != root.path && !target.path.startsWith(root.path + File.separator)) return null
        return target
    }

    fun list(relative: String): List<StorageEntry> {
        val dir = resolve(relative)?.takeIf { it.isDirectory } ?: return emptyList()
        return (dir.listFiles() ?: emptyArray())
            .map { StorageEntry(it.name, it.isDirectory, if (it.isFile) it.length() else 0L) }
            .filter { it.name.isNotBlank() }
            .sortedWith(compareBy({ !it.isDir }, { it.name }))
    }

    fun readBytes(relative: String): ByteArray {
        val file = resolve(relative)?.takeIf { it.isFile }
            ?: throw IllegalStateException(tr("文件不存在: $relative", "File not found: $relative"))
        return file.inputStream().use { it.readBytes() }
    }

    fun readText(relative: String): String {
        truncated = false
        val bytes = readBytes(relative)
        return if (bytes.size > MAX_TEXT) {
            truncated = true
            bytes.copyOf(MAX_TEXT).toString(Charsets.UTF_8)
        } else {
            bytes.toString(Charsets.UTF_8)
        }
    }

    // 内置目录浏览器：从外部存储根起列出子目录，返回绝对路径供 managed.add 使用。
    fun browse(path: String): BrowseResult {
        val start = path.ifBlank { Environment.getExternalStorageDirectory().absolutePath }
        val dir = File(start).canonicalFile
        val children = if (dir.isDirectory) {
            (dir.listFiles() ?: emptyArray())
                .filter { it.isDirectory && !it.name.startsWith(".") }
                .map { DeviceBrowseEntry(it.name, it.canonicalPath, true) }
                .sortedBy { it.name }
        } else emptyList()
        return BrowseResult(dir.path, children)
    }

    companion object {
        private const val KEY_INITIALIZED = "managed_initialized"
        private const val KEY_ENTRIES = "managed_entries"
        private const val KEY_ACTIVE_ID = "managed_active_id"
        private const val ID_DOWNLOAD = "download"
        const val MAX_TEXT = 200000
    }
}
