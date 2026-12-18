package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.model.SearchHit
import com.wing.mobileagent.model.SearchResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Contract vectors shared with agent (agent-specs/fixtures/README.md): the
 * expected values come from agent's own code, and mobile-agent must match.
 */
class SpecFixturesTest {
    private val specsDir = System.getenv("AGENT_SPECS_DIR")?.let(::File)
        ?: File("../../agent-specs") // the test runs in app/; agent-specs sits next to the repo

    private fun cases(path: String): JsonArray {
        val file = File(specsDir, path)
        assumeTrue("agent-specs not found at ${specsDir.absolutePath} (set AGENT_SPECS_DIR)", file.exists())
        return JsonCodec.json.parseToJsonElement(file.readText()).jsonObject["cases"]!!.jsonArray
    }

    @Test fun webToolVectors() = run("fixtures/v1/tools/web.json", ::webOp)

    @Test fun toolDefinitionVectors() = run("fixtures/v1/tools/definitions.json") { op, input ->
        check(op == "tools.definition") { "unknown op $op" }
        val d = definitions[input.jsonPrimitive.content] ?: throw IllegalStateException("not declared")
        buildJsonObject {
            put("name", d.name)
            put("mode", d.mode)
            put("group", d.group)
            put("requires", buildJsonArray { d.requires.forEach { add(JsonPrimitive(it)) } })
            put("parameters", stripDescriptions(d.parameters))
        }
    }

    private val definitions = ToolDefinitions.fromDir(File("src/main/assets/tools"))

    private fun stripDescriptions(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.filterKeys { it != "description" }.mapValues { stripDescriptions(it.value) })
        is JsonArray -> JsonArray(e.map(::stripDescriptions))
        else -> e
    }

    private fun run(path: String, op: (String, JsonElement) -> JsonElement) {
        val failures = mutableListOf<String>()
        val all = cases(path)
        all.forEach { element ->
            val c = element.jsonObject
            val name = "${c.str("op")}: ${c.str("name")}"
            val actual = runCatching { op(c.str("op"), c["input"]!!) }
            val wantError = c["error"]?.jsonPrimitive?.content
            when {
                wantError != null -> {
                    val got = actual.exceptionOrNull()?.message
                    if (got != wantError) failures += "$name\n  want error: $wantError\n  got: ${got ?: actual.getOrNull()}"
                }
                actual.isFailure -> failures += "$name\n  threw: ${actual.exceptionOrNull()}"
                actual.getOrNull() != c["output"] -> failures += "$name\n  want: ${c["output"]}\n  got:  ${actual.getOrNull()}"
            }
        }
        assertEquals("${failures.size} of ${all.size} vectors differ:\n" + failures.joinToString("\n"), 0, failures.size)
    }

    private fun webOp(op: String, input: JsonElement): JsonElement = when (op) {
        "web.formatSearch" -> JsonPrimitive(WebTools.formatSearchOutput(searchResult(input.jsonObject)))
        "web.mergeSearch" -> {
            val o = input.jsonObject
            val merged = WebTools.mergeSearchResults(
                o["queries"]!!.jsonArray.map { it.jsonPrimitive.content },
                o["results"]!!.jsonArray.map { searchResult(it.jsonObject) },
                o["maxResults"]!!.jsonPrimitive.int,
            )
            agentShape(merged)
        }
        "web.parseQueries" -> buildJsonArray { WebTools.parseQueries(input.jsonObject).forEach { add(JsonPrimitive(it)) } }
        "web.renderFetch" -> {
            val o = input.jsonObject
            val body = o["body"]!!.jsonObject
            JsonPrimitive(
                WebTools.renderFetchOutput(
                    o.str("url"), o["statusCode"]!!.jsonPrimitive.int,
                    WebTools.FetchedBody(body.str("kind"), body.str("content"), o["truncated"]!!.jsonPrimitive.boolean),
                    o["maxOutputChars"]!!.jsonPrimitive.int,
                ),
            )
        }
        "web.validateUrl" -> { WebTools.validateFetchUrl(input.jsonPrimitive.content); JsonPrimitive("ok") }
        "web.classifyContentType" -> WebTools.classifyContentType(input.jsonPrimitive.content)?.let(::JsonPrimitive) ?: JsonNull
        else -> throw IllegalStateException("unknown op $op")
    }

    /** agent's { content?, sources: [{ url, title?, snippet?, publishedAt? }], truncated } as mobile's SearchResult. */
    private fun searchResult(o: JsonObject) = SearchResult(
        answer = o["content"]?.jsonPrimitive?.content,
        hits = o["sources"]!!.jsonArray.map { s ->
            val h = s.jsonObject
            SearchHit(h.opt("title").orEmpty(), h.str("url"), h.opt("snippet").orEmpty(), h.opt("publishedAt"))
        },
        truncated = o["truncated"]!!.jsonPrimitive.boolean,
    )

    private fun agentShape(r: SearchResult): JsonObject = buildJsonObject {
        r.answer?.let { put("content", it) }
        put("sources", buildJsonArray {
            r.hits.forEach { h ->
                add(buildJsonObject {
                    put("url", h.url)
                    if (h.title.isNotEmpty()) put("title", h.title)
                    if (h.snippet.isNotEmpty()) put("snippet", h.snippet)
                    h.date?.let { put("publishedAt", it) }
                })
            }
        })
        put("truncated", r.truncated)
    }

    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content
    private fun JsonObject.opt(key: String) = (this[key] as? JsonPrimitive)?.content
}
