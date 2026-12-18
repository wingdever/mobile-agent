package com.wing.mobileagent.model

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class SearchHit(val title: String, val url: String, val snippet: String, val date: String? = null)

/** One search: the service's own short answer (Tavily only), the sources, and whether more were cut. */
data class SearchResult(val answer: String? = null, val hits: List<SearchHit>, val truncated: Boolean = false)

/**
 * Web search through the configured search provider. [SearchTarget.kind]
 * picks the API: bocha (博查), tavily, brave or searxng (self-hosted, no key).
 */
class SearchClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val json = JsonCodec.json

    suspend fun search(target: SearchTarget, query: String, count: Int): SearchResult {
        val n = count.coerceIn(1, 10)
        val request = when (target.kind) {
            "bocha" -> post(
                "${target.baseUrl}/web-search", target.apiKey,
                buildJsonObject { put("query", query); put("count", n); put("summary", true) },
            )
            "tavily" -> post(
                "${target.baseUrl}/search", target.apiKey,
                // As agent's web_search: basic depth, with Tavily's short answer.
                buildJsonObject {
                    put("query", query); put("max_results", n); put("search_depth", "basic")
                    put("include_answer", true); put("include_raw_content", false)
                    put("include_images", false); put("topic", "general")
                },
            )
            "brave" -> Request.Builder()
                .url("${target.baseUrl}/web/search".toHttpUrl().newBuilder()
                    .addQueryParameter("q", query).addQueryParameter("count", n.toString()).build())
                .header("Accept", "application/json")
                .header("X-Subscription-Token", target.apiKey)
                .build()
            "searxng" -> Request.Builder()
                .url("${target.baseUrl}/search".toHttpUrl().newBuilder()
                    .addQueryParameter("q", query).addQueryParameter("format", "json").build())
                .apply { if (target.apiKey.isNotEmpty()) header("Authorization", "Bearer ${target.apiKey}") }
                .build()
            else -> throw IllegalStateException(tr("不支持的搜索接口：${target.kind}（可选 bocha、tavily、brave、searxng）", "Unsupported search API: ${target.kind} (choose bocha, tavily, brave or searxng)"))
        }
        val body = client.newCall(request).await().use { response ->
            val text = withContext(Dispatchers.IO) { response.body?.string().orEmpty() }
            check(response.isSuccessful) { tr("搜索请求失败 ${response.code}: ${text.take(300)}", "Search request failed ${response.code}: ${text.take(300)}") }
            text
        }
        val root = json.parseToJsonElement(body) as? JsonObject ?: return SearchResult(hits = emptyList())
        val hits = parseHits(target.kind, root).distinctBy { it.url }
        val answer = if (target.kind == "tavily") root.str("answer") else null
        return SearchResult(answer, hits.take(n), hits.size > n)
    }

    private fun post(url: String, key: String, body: JsonObject): Request = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $key")
        .header("Content-Type", "application/json")
        .post(body.toString().toRequestBody("application/json".toMediaType()))
        .build()

    companion object {
        internal fun JsonObject.str(vararg keys: String): String? =
            keys.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }

        private fun JsonObject.path(vararg keys: String): Any? =
            keys.fold(this as Any?) { node, key -> (node as? JsonObject)?.get(key) }

        /** Each API's result list, read tolerantly: missing fields become empty. */
        fun parseHits(kind: String, root: JsonObject): List<SearchHit> {
            val items = when (kind) {
                "bocha" -> root.path("data", "webPages", "value")
                "brave" -> root.path("web", "results")
                else -> root["results"] // tavily, searxng
            } as? JsonArray ?: return emptyList()
            return items.mapNotNull { element ->
                val o = element as? JsonObject ?: return@mapNotNull null
                val url = o.str("url", "link") ?: return@mapNotNull null
                SearchHit(
                    title = o.str("name", "title").orEmpty(),
                    url = url,
                    snippet = o.str("summary", "snippet", "content", "description").orEmpty(),
                    date = o.str("datePublished", "published_date", "publishedDate", "age", "page_age"),
                )
            }
        }
    }
}

/** Runs the call off-thread; cancelling the coroutine cancels the request, so a stop is immediate. */
suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }
    })
}
