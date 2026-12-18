package com.wing.mobileagent.memory

import com.wing.mobileagent.config.JsonCodec
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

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
        check(items.size < MAX_ITEMS) { "记忆已满（$MAX_ITEMS 条），请先删掉过时的" }
        val now = clock()
        val item = MemoryItem((items.maxOfOrNull { it.id } ?: 0) + 1, clean, now)
        save(items + item)
        item
    }

    fun update(id: Long, text: String): MemoryItem = synchronized(lock) {
        val clean = clean(text)
        val items = load()
        val old = items.firstOrNull { it.id == id } ?: throw IllegalArgumentException("没有这条记忆：$id")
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
        val known = if (items.isEmpty()) "（暂无）" else items.joinToString("\n") { "[${it.id}] ${it.text}" }
        return "## 关于用户的记忆（跨对话共享）\n$known\n\n" + GUIDE
    }

    private fun clean(text: String): String {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        require(clean.isNotEmpty()) { "记忆内容不能为空" }
        require(clean.length <= MAX_CHARS) { "一条记忆最多 $MAX_CHARS 字，请写得更简短" }
        return clean
    }

    private fun load(): List<MemoryItem> =
        if (!file.exists()) emptyList()
        else runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    private fun save(items: List<MemoryItem>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(serializer, items))
        check(tmp.renameTo(file)) { "保存记忆失败" }
    }

    companion object {
        const val MAX_ITEMS = 100
        const val MAX_CHARS = 200
        val GUIDE = """
            以上是你在之前的对话中记下的、关于用户的信息，回答时自然地用上，不必逐条复述。
            - 用户透露值得长期记住的个人信息或偏好（称呼、职业、所在城市、语言或回答风格偏好、长期目标、正在做的项目等），或明确说「记住…」时，用 memory_save 记下一条简短的事实，用第三人称陈述，如「用户叫小王，是前端工程师」。
            - 已有的记忆过时或有误，用 memory_update 改正；用户要求忘记时用 memory_forget。
            - 不记一次性的任务细节和闲聊内容，也不记密码、证件号、银行卡等敏感信息（除非用户明确要求）。
            - 记下或改动后简短告诉用户一声。
        """.trimIndent()
    }
}
