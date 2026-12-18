package com.wing.mobileagent.tools

/**
 * Tool names are snake_case, `group_verb` (agent-specs v1 tools/README.md):
 * providers accept only [a-zA-Z0-9_-]{1,64} (OpenAI and Anthropic reject a
 * dot). Until 2026-12 mobile-agent used dotted names (`fs.read`); anything
 * stored with them (user profiles, session snapshots, permissions.json,
 * history) is read through [canonical].
 */
object ToolNames {
    fun canonical(name: String): String = name.trim().replace('.', '_')

    /** The group a tool belongs to: the part before the first underscore. */
    fun group(name: String): String = canonical(name).substringBefore('_')

    val LEGACY: Set<String> = setOf(
        "fs.read", "fs.write", "fs.list", "fs.mkdir", "fs.move", "fs.delete", "fs.search", "fs.stat",
        "note.list", "note.read", "note.create", "note.update", "note.delete",
        "record.list", "record.read", "record.add", "record.update", "record.delete",
        "ui.view", "ui.act",
        "app.guide", "app.settings.get", "app.settings.set", "app.agents.list", "app.agents.get",
        "app.agents.save", "app.agents.delete", "app.sessions.list", "app.sessions.rename",
        "app.sessions.trash", "app.sessions.restore", "app.trash.list", "app.storage",
        "memory.save", "memory.update", "memory.forget",
        "web.search", "web.fetch",
    )

    private val LEGACY_IN_TEXT = Regex(
        "(?<![\\w.])(" + LEGACY.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) } + ")(?![\\w.])",
    )

    /** Old tool names mentioned in prompt text (a stored system prompt) become the new ones. */
    fun rewriteText(text: String): String = LEGACY_IN_TEXT.replace(text) { canonical(it.value) }
}
