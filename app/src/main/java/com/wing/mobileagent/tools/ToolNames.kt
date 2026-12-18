package com.wing.mobileagent.tools

/**
 * Tool names are snake_case, `group_verb` (agent-specs v1 tools/README.md):
 * providers accept only [a-zA-Z0-9_-]{1,64} (OpenAI and Anthropic reject a dot).
 */
object ToolNames {
    val PATTERN = Regex("^[a-zA-Z0-9_-]{1,64}$")

    /** The group a tool belongs to: the part before the first underscore. */
    fun group(name: String): String = name.substringBefore('_')
}
