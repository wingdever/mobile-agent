package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.string
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.model.SearchClient
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * Web tools (web.*): search through the configured search provider, and read
 * one page as plain text. Offered to any agent whose turn has 智能搜索 on, and
 * to profiles that list them.
 */
class WebTools(
    private val providers: ProviderRegistry,
    private val permissions: PermissionGate,
    private val search: SearchClient = SearchClient(),
) {
    private val json = JsonCodec.json
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun specs(): List<JsonObject> = listOf(
        toolSpec("web.search", "联网搜索，返回若干条结果的标题、链接、摘要和日期。需要最新或本地没有的信息时使用",
            "query" to "搜索词，用最能命中答案的关键词"),
        toolSpec("web.fetch", "读取一个网页的正文（纯文本，过长会截断）。搜索摘要不够时用它读原文",
            "url" to "http 或 https 网址"),
    )

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments.ifBlank { "{}" }) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        if (!permissions.authorize(call.name, args.toString(), emit)) return "permission denied"
        return runCatching {
            when (call.name) {
                "web.search" -> searchText(args.string("query").orEmpty())
                "web.fetch" -> fetchText(args.string("url").orEmpty())
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "error: ${it.message ?: it::class.java.simpleName}" }
    }

    private suspend fun searchText(query: String): String {
        require(query.isNotBlank()) { "query 不能为空" }
        val target = providers.resolveSearch()
        val hits = search.search(target, query.take(200), RESULTS)
        if (hits.isEmpty()) return "没有搜到结果：$query"
        return hits.mapIndexed { i, h ->
            buildString {
                append(i + 1).append(". ").append(h.title.ifBlank { h.url }).append('\n')
                append("   ").append(h.url).append('\n')
                h.date?.let { append("   日期：").append(it).append('\n') }
                if (h.snippet.isNotBlank()) append("   ").append(h.snippet.take(SNIPPET_MAX)).append('\n')
            }
        }.joinToString("")
    }

    private suspend fun fetchText(raw: String): String {
        val url = raw.trim().toHttpUrlOrNull() ?: throw IllegalArgumentException("不是有效的 http(s) 网址：$raw")
        withContext(Dispatchers.IO) { require(isPublicHost(url.host)) { "不读取本机或局域网地址：${url.host}" } }
        val request = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android) MobileAgent")
            .header("Accept", "text/html,text/plain;q=0.9,*/*;q=0.5")
            .build()
        val (type, body) = withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "读取失败 ${response.code}" }
                val source = response.body ?: throw IllegalStateException("响应为空")
                val contentType = source.contentType()?.toString().orEmpty()
                check(contentType.isEmpty() || contentType.contains("text") || contentType.contains("json") ||
                    contentType.contains("xml")) { "不是文本网页：$contentType" }
                contentType to source.source().let { s ->
                    s.request(BYTES_MAX)
                    s.buffer.readUtf8(minOf(s.buffer.size, BYTES_MAX))
                }
            }
        }
        val text = if (type.contains("html") || body.trimStart().startsWith("<")) htmlToText(body) else body
        val clipped = text.take(TEXT_MAX)
        return "网址：$url\n\n$clipped" + if (text.length > TEXT_MAX) "\n…（正文已截断）" else ""
    }

    companion object {
        private const val RESULTS = 6
        private const val SNIPPET_MAX = 400
        private const val BYTES_MAX = 2L * 1024 * 1024
        private const val TEXT_MAX = 8000

        /** Public hosts only: a page must not reach the phone or its network. */
        fun isPublicHost(host: String): Boolean {
            if (host.equals("localhost", true) || host.endsWith(".local", true)) return false
            val addresses = runCatching { InetAddress.getAllByName(host) }.getOrElse { return false }
            return addresses.none { a ->
                a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || a.isAnyLocalAddress ||
                    // IPv6 unique-local fc00::/7
                    (a.address.size == 16 && (a.address[0].toInt() and 0xfe) == 0xfc)
            }
        }

        /** Readable text from HTML: drops scripts, styles and tags, keeps paragraph breaks. */
        fun htmlToText(html: String): String {
            var s = html
            s = s.replace(Regex("(?is)<(script|style|noscript|svg|head|nav|footer|form)\\b.*?</\\1>"), " ")
            s = s.replace(Regex("(?is)<!--.*?-->"), " ")
            s = s.replace(Regex("(?i)<(br|/p|/div|/li|/h[1-6]|/tr|/section|/article)\\b[^>]*>"), "\n")
            s = s.replace(Regex("(?s)<[^>]+>"), " ")
            s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
            s = s.replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: "" }
            return s.lines().map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
        }
    }
}
