package com.wing.mobileagent.model

import com.wing.mobileagent.config.JsonCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class SearchHit(val title: String, val url: String, val snippet: String, val date: String? = null)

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

    suspend fun search(target: SearchTarget, query: String, count: Int): List<SearchHit> {
        val n = count.coerceIn(1, 10)
        val request = when (target.kind) {
            "bocha" -> post(
                "${target.baseUrl}/web-search", target.apiKey,
                buildJsonObject { put("query", query); put("count", n); put("summary", true) },
            )
            "tavily" -> post(
                "${target.baseUrl}/search", target.apiKey,
                buildJsonObject { put("query", query); put("max_results", n) },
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
            else -> throw IllegalStateException("不支持的搜索接口：${target.kind}（可选 bocha、tavily、brave、searxng）")
        }
        val body = withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                check(response.isSuccessful) { "搜索请求失败 ${response.code}: ${text.take(300)}" }
                text
            }
        }
        val root = json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        return parseHits(target.kind, root).take(n)
    }

    private fun post(url: String, key: String, body: JsonObject): Request = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $key")
        .header("Content-Type", "application/json")
        .post(body.toString().toRequestBody("application/json".toMediaType()))
        .build()

    companion object {
        private fun JsonObject.str(vararg keys: String): String? =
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
