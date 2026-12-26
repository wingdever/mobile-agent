package com.wing.mobileagent.memory

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
data class MemoryItem(val id: Long, val text: String, val createdAt: Long, val updatedAt: Long = createdAt)

/**
 * What the assistant remembers about the user across conversations: short
 * facts and preferences, shown to every agent at the start of each turn.
 * Kept small on purpose (a JSON file, a hard cap) because all of it is sent
 * with every request.
 */
class MemoryStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val json = JsonCodec.json
    private val serializer = ListSerializer(MemoryItem.serializer())
    private val lock = Any()

    fun list(): List<MemoryItem> = synchronized(lock) { load() }

    /** Saving the same text again returns the existing entry. */
    fun add(text: String): MemoryItem = synchronized(lock) {
        val clean = clean(text)
        val items = load()
        items.firstOrNull { it.text == clean }?.let { return it }
        check(items.size < MAX_ITEMS) { tr("记忆已满（$MAX_ITEMS 条），请先删掉过时的", "Memory is full ($MAX_ITEMS items); delete outdated ones first") }
        val now = clock()
        val item = MemoryItem((items.maxOfOrNull { it.id } ?: 0) + 1, clean, now)
        save(items + item)
        item
    }

    fun update(id: Long, text: String): MemoryItem = synchronized(lock) {
        val clean = clean(text)
        val items = load()
        val old = items.firstOrNull { it.id == id } ?: throw IllegalArgumentException(tr("没有这条记忆：$id", "No such memory: $id"))
        val item = old.copy(text = clean, updatedAt = clock())
        save(items.map { if (it.id == id) item else it })
        item
    }

    fun delete(id: Long): Boolean = synchronized(lock) {
        val items = load()
        val kept = items.filterNot { it.id == id }
        if (kept.size != items.size) save(kept)
        kept.size != items.size
    }

    fun clear() = synchronized(lock) { save(emptyList()) }

    /** The block added to a turn's system prompt. */
    fun promptText(): String {
        val items = list()
        val known = if (items.isEmpty()) tr("（暂无）", "(none yet)") else items.joinToString("\n") { "[${it.id}] ${it.text}" }
        return tr("## 关于用户的记忆（跨对话共享）\n$known\n\n", "## What you remember about the user (shared across chats)\n$known\n\n") + GUIDE
    }

    private fun clean(text: String): String {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        require(clean.isNotEmpty()) { tr("记忆内容不能为空", "A memory cannot be empty") }
        require(clean.length <= MAX_CHARS) { tr("一条记忆最多 $MAX_CHARS 字，请写得更简短", "A memory can be at most $MAX_CHARS characters; make it shorter") }
        return clean
    }

    private fun load(): List<MemoryItem> =
        if (!file.exists()) emptyList()
        else runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    private fun save(items: List<MemoryItem>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(serializer, items))
        try {
            try {
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: IOException) {
            throw IllegalStateException(tr("保存记忆失败", "Saving memory failed"), e)
        }
    }

    companion object {
        const val MAX_ITEMS = 100
        const val MAX_CHARS = 200
        val GUIDE: String get() = tr(GUIDE_ZH, GUIDE_EN)
        private val GUIDE_EN = """
            Above is what you noted about the user in earlier chats; use it naturally when answering, without reciting it.
            - When the user shares personal details or preferences worth keeping (how to address them, job, city, preferred language or answer style, long-term goals, current projects…), or says "remember…", save one short fact with memory_save, in the third person, e.g. "The user is Alex, a front-end engineer".
            - Correct an outdated or wrong memory with memory_update; when the user asks you to forget something, use memory_forget.
            - Do not save one-off task details or small talk, nor sensitive data such as passwords, ID or card numbers (unless the user explicitly asks).
            - After saving or changing a memory, tell the user briefly.
        """.trimIndent()
        private val GUIDE_ZH = """
            以上是你在之前的对话中记下的、关于用户的信息，回答时自然地用上，不必逐条复述。
            - 用户透露值得长期记住的个人信息或偏好（称呼、职业、所在城市、语言或回答风格偏好、长期目标、正在做的项目等），或明确说「记住…」时，用 memory_save 记下一条简短的事实，用第三人称陈述，如「用户叫小王，是前端工程师」。
            - 已有的记忆过时或有误，用 memory_update 改正；用户要求忘记时用 memory_forget。
            - 不记一次性的任务细节和闲聊内容，也不记密码、证件号、银行卡等敏感信息（除非用户明确要求）。
            - 记下或改动后简短告诉用户一声。
        """.trimIndent()
    }
}
