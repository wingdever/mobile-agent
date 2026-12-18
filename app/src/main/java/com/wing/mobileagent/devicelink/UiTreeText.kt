package com.wing.mobileagent.devicelink

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The UI tree (agent-specs docs/v2/device-link/ui-tree.md) as compact text for
 * a model. Same format as agent's tools/device/lib/render.js: structure by
 * indentation with each node's own name; only nodes that accept actions carry
 * their full id in [brackets], since that id is what ui_act takes.
 */
object UiTreeText {
    private const val TEXT_MAX = 300
    private const val DEFAULT_MAX_CHARS = 16000

    fun render(treeJson: String, head: List<String> = emptyList(), maxChars: Int = DEFAULT_MAX_CHARS): String {
        val result = runCatching { JsonCodec.json.parseToJsonElement(treeJson) as? JsonObject }.getOrNull()
            ?: return (head + "UI tree unavailable").joinToString("\n")
        if (result.flag("enabled") == false) return (head + "UI tree unavailable (page not ready)").joinToString("\n")
        val screen = result["screen"] as? JsonObject ?: JsonObject(emptyMap())
        val lines = head.toMutableList()
        lines += screenLine(screen)
        val global = (screen["actions"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        if (global.isNotEmpty()) lines += "GLOBAL (node_id \"screen\"): ${global.joinToString(" | ")}"
        if (screen.flag("truncated") == true) lines += "NOTE: offscreen text was shortened to fit."
        lines += ""
        ((result["ui"] as? JsonObject)?.get("children") as? JsonArray)?.forEach { layer ->
            (layer as? JsonObject)?.let { renderNode(it, 0, lines) }
        }
        val text = lines.joinToString("\n")
        return if (text.length > maxChars) text.take(maxChars) + "\n… [truncated at $maxChars chars]" else text
    }

    private fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun quote(text: String, max: Int = TEXT_MAX): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        return JsonPrimitive(if (flat.length > max) flat.take(max) + "…" else flat).toString()
    }

    private fun lastSegment(id: String): String = id.substringAfterLast('/').ifEmpty { "?" }

    private fun screenLine(screen: JsonObject): String {
        var first = "SCREEN ${screen.string("page") ?: "?"}"
        screen.string("title")?.takeIf { it.isNotBlank() }?.let { first += " ${quote(it, 80)}" }
        val bits = mutableListOf(first)
        screen.string("agent")?.let { bits += "agent=$it" }
        screen.string("sessionId")?.takeIf { it != "null" }?.let { bits += "session=$it" }
        bits += "busy=${if (screen.flag("busy") == true) "yes" else "no"}"
        val layers = (screen["layers"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        bits += "layers: ${layers.joinToString(" › ").ifEmpty { "?" }}"
        return bits.joinToString(" · ")
    }

    private fun flags(node: JsonObject): List<String> {
        val out = mutableListOf<String>()
        val state = node["state"] as? JsonObject
        if (state?.flag("checked") == true) out += "checked"
        if (state?.flag("selected") == true) out += "selected"
        if (state?.flag("pressed") == true) out += "pressed"
        if (state?.flag("enabled") == false) out += "disabled"
        if (node.flag("offscreen") == true) out += "offscreen"
        if (node.flag("covered") == true) out += "covered: no actions"
        if (node.flag("protected") == true) out += "protected: user only"
        if (node.flag("secret") == true) out += "secret: value hidden"
        if (node.flag("cut") == true || node.string("text").orEmpty().flatLength() > TEXT_MAX) out += CUT
        return out
    }

    private fun String.flatLength() = replace(Regex("\\s+"), " ").trim().length

    /** Shown on nodes whose text was shortened; such nodes print their full id. */
    const val CUT = "cut: read all with node_id"

    /**
     * One node's whole text (device.ui.text result) for a model: a header line,
     * then the text verbatim, line breaks kept.
     */
    fun renderText(resultJson: String): String {
        val result = runCatching { JsonCodec.json.parseToJsonElement(resultJson) as? JsonObject }.getOrNull()
            ?: return "error: bad text reply"
        result.string("error")?.let { return "error: $it" }
        val text = result.string("text").orEmpty()
        val length = (result["length"] as? JsonPrimitive)?.content ?: text.length.toString()
        var head = "TEXT of ${result.string("nodeId") ?: "?"} (${result.string("type") ?: "container"}, $length chars"
        if (result.flag("truncated") == true) head += ", first ${text.length} shown"
        head += ")"
        return if (text.isEmpty()) "$head\n(empty)" else "$head\n$text"
    }

    private fun renderNode(node: JsonObject, depth: Int, lines: MutableList<String>) {
        val id = node.string("id").orEmpty()
        val actions = (node["actions"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        val readable = node.flag("cut") == true || node.string("text").orEmpty().flatLength() > TEXT_MAX
        val parts = mutableListOf(if (actions.isNotEmpty() || readable) "[$id]" else lastSegment(id))
        node.string("type")?.takeIf { it != "container" }?.let { parts += it }
        val text = node.string("text").orEmpty()
        if (text.isNotEmpty()) parts += quote(text)
        node.string("desc")?.takeIf { it.isNotEmpty() && it != text }?.let { parts += "($it)" }
        val f = flags(node)
        if (f.isNotEmpty()) parts += "{${f.joinToString(", ")}}"
        if (actions.isNotEmpty()) parts += "→ " + actions.joinToString(" | ")
        lines += "  ".repeat(depth) + parts.joinToString(" ")
        (node["children"] as? JsonArray)?.forEach { child ->
            (child as? JsonObject)?.let { renderNode(it, depth + 1, lines) }
        }
    }
}
