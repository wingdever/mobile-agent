package com.wing.mobileagent.workspace

import android.content.Context
import android.net.Uri
import com.wing.mobileagent.config.tr
import java.io.File

data class WorkspaceEntry(val name: String, val isDir: Boolean, val size: Long)

class Workspace(private val context: Context, private val root: File) {
    private val canonicalRoot: String

    init {
        root.mkdirs()
        canonicalRoot = root.canonicalFile.path
    }

    fun rootFile(): File = canonicalRoot.let { File(it) }

    fun resolve(relative: String): File {
        val clean = relative.trim().trimStart('/').replace('\\', '/')
        if (clean.isEmpty()) return File(canonicalRoot)
        val target = File(canonicalRoot, clean).canonicalFile
        if (target.path != canonicalRoot && !target.path.startsWith(canonicalRoot + File.separator)) {
            throw SecurityException(tr("路径越界: $relative", "Path outside the allowed folder: $relative"))
        }
        return target
    }

    fun read(relative: String): String = resolve(relative).readText()

    fun write(relative: String, text: String) {
        val target = resolve(relative)
        target.parentFile?.mkdirs()
        target.writeText(text)
    }

    fun list(relative: String = ""): List<WorkspaceEntry> =
        (resolve(relative).listFiles() ?: emptyArray())
            .sortedWith(compareBy({ !it.isDirectory }, { it.name }))
            .map { WorkspaceEntry(it.name, it.isDirectory, if (it.isFile) it.length() else 0) }

    fun delete(relative: String) {
        val target = resolve(relative)
        if (target.path == canonicalRoot) throw SecurityException(tr("不能删除 workspace 根目录", "Cannot delete the workspace root"))
        target.deleteRecursively()
    }

    fun import(name: String, bytes: ByteArray) {
        val safeName = name.substringAfterLast('/').substringAfterLast('\\')
        if (safeName.isBlank()) throw IllegalArgumentException(tr("文件名不能为空", "File name cannot be empty"))
        val target = resolve(safeName)
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)
    }

    fun export(relative: String): ByteArray = resolve(relative).readBytes()

    fun importFromUri(uri: Uri, name: String) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException(tr("无法读取所选文件", "Cannot read the chosen file"))
        import(name, bytes)
    }

    fun exportToUri(uri: Uri, relative: String) {
        val bytes = export(relative)
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            ?: throw IllegalStateException(tr("无法写入目标位置", "Cannot write to the target"))
    }
}
