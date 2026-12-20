package com.wing.mobileagent.trust

import com.wing.mobileagent.config.tr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * GitHub account proofs (ledger/plans/user-identity-trust.md §5): a public
 * gist with the file `mobile-agent-proof.json` holding {proof, card}. Anyone
 * can check it without logging in: the gist's owner must be the proof's
 * numeric account id, and the proof must be signed by the card's key.
 *
 * Talks to GitHub only when the user asks; GitHub sees this phone's IP.
 */
class GithubProof(private val http: Http = OkHttpGet()) {
    /** GET [url]: the status and body. Throws IOException when there is no answer. */
    fun interface Http {
        fun get(url: String): Pair<Int, String>
    }

    /** A checked proof: [account] is the owner's current login, [url] the gist's page. */
    data class Found(
        val proof: JsonObject,
        val card: JsonObject,
        val account: String,
        val accountId: Long,
        val url: String,
    ) {
        val id: String get() = (proof["id"] as JsonPrimitive).content
    }

    /** Thrown when GitHub answered and there is no valid proof, as opposed to no answer at all. */
    class NoProof(message: String) : Exception(message)

    /** The account's current login and numeric id. */
    fun user(account: String): Pair<String, Long> {
        val name = account.trim().removePrefix("@")
        if (!USER.matches(name)) throw NoProof(tr("不是有效的 GitHub 用户名", "Not a valid GitHub username"))
        val user = getJson("$API/users/$name", tr("没有这个 GitHub 用户", "No such GitHub user"))
        return login(user) to accountId(user)
    }

    /** The proof in the gist at [urlOrId] (its page URL or id), checked. */
    fun gist(urlOrId: String): Found {
        val gistId = gistId(urlOrId) ?: throw NoProof(tr("不是 gist 链接", "Not a gist link"))
        val gist = getJson("$API/gists/$gistId", tr("没有这个 gist", "No such gist"))
        if ((gist["public"] as? JsonPrimitive)?.content != "true") throw NoProof(tr("gist 须为公开", "The gist must be public"))
        val owner = gist["owner"] as? JsonObject ?: throw NoProof(tr("gist 没有主人", "The gist has no owner"))
        val file = (gist["files"] as? JsonObject)?.get(FILE) as? JsonObject
            ?: throw NoProof(tr("gist 里没有 $FILE", "The gist has no $FILE"))
        if ((file["truncated"] as? JsonPrimitive)?.content == "true") throw NoProof(tr("证明文件太大", "The proof file is too large"))
        val content = (file["content"] as? JsonPrimitive)?.content ?: throw NoProof(tr("证明文件是空的", "The proof file is empty"))
        val (proof, card) = parse(content)
        if ((proof["service"] as? JsonPrimitive)?.content != SERVICE) throw NoProof(tr("这不是 GitHub 证明", "This is not a GitHub proof"))
        val ownerId = accountId(owner)
        if ((proof["accountId"] as? JsonPrimitive)?.longOrNull != ownerId) {
            throw NoProof(tr("证明写的账户不是这个 gist 的主人", "The proof names an account that does not own this gist"))
        }
        val url = (gist["html_url"] as? JsonPrimitive)?.content ?: "https://gist.github.com/$gistId"
        return Found(proof, card, login(owner), ownerId, url)
    }

    /** The newest proof among [account]'s public gists. */
    fun find(account: String): Found {
        val (login, _) = user(account)
        return findByLogin(login)
    }

    /** The newest proof of the account with numeric id [accountId], whatever it is called now. */
    fun findById(accountId: Long): Found {
        val user = getJson("$API/user/$accountId", tr("这个 GitHub 账户已不存在", "This GitHub account no longer exists"))
        return findByLogin(login(user))
    }

    private fun findByLogin(login: String): Found {
        for (page in 1..MAX_PAGES) {
            val (status, body) = http.get("$API/users/$login/gists?per_page=100&page=$page")
            failOn(status, tr("没有这个 GitHub 用户", "No such GitHub user"))
            val gists = runCatching { Json.parseToJsonElement(body) as JsonArray }.getOrNull() ?: throw IOException("GitHub: unexpected answer")
            // Newest first, as GitHub lists them.
            val hit = gists.firstOrNull { ((it as? JsonObject)?.get("files") as? JsonObject)?.containsKey(FILE) == true }
            if (hit != null) return gist(((hit as JsonObject)["id"] as JsonPrimitive).content)
            if (gists.size < 100) break
        }
        throw NoProof(tr("$login 没有发布 mobile-agent 证明", "$login has not published a mobile-agent proof"))
    }

    private fun getJson(url: String, notFound: String): JsonObject {
        val (status, body) = http.get(url)
        failOn(status, notFound)
        return runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: throw IOException("GitHub: unexpected answer")
    }

    private fun failOn(status: Int, notFound: String) {
        when {
            status == 404 -> throw NoProof(notFound)
            status == 403 || status == 429 -> throw IOException(tr("GitHub 限制了查询次数，请过一会再试", "GitHub is limiting lookups; try again later"))
            status !in 200..299 -> throw IOException("GitHub: HTTP $status")
        }
    }

    companion object {
        const val SERVICE = "github"
        const val FILE = "mobile-agent-proof.json"
        private const val API = "https://api.github.com"
        private const val MAX_PAGES = 3
        private val USER = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})")
        private val GIST_ID = Regex("[0-9a-f]{20,40}")
        private val pretty = Json { prettyPrint = true }

        /** The text to put in the gist. */
        fun content(proof: JsonObject, card: JsonObject): String =
            pretty.encodeToString(JsonElement.serializer(), buildJsonObject { put("proof", proof); put("card", card) })

        /** The gist id in a gist page URL (gist.github.com/<user>/<id>) or a bare id. */
        fun gistId(text: String): String? {
            val t = text.trim().substringBefore('#').substringBefore('?').trimEnd('/')
            val last = t.substringAfterLast('/')
            val hostOk = !t.contains('/') || Regex("""(https?://)?gist\.github\.com/.+""").matches(t)
            return last.takeIf { hostOk && GIST_ID.matches(it) }
        }

        /** {proof, card} from the gist's text, both checked. */
        fun parse(content: String): Pair<JsonObject, JsonObject> {
            val obj = runCatching { Json.parseToJsonElement(content).jsonObject }.getOrNull()
                ?: throw NoProof(tr("证明文件不是 JSON", "The proof file is not JSON"))
            val proof = obj["proof"] as? JsonObject ?: throw NoProof(tr("证明文件里没有 proof", "The proof file has no proof"))
            val cardJson = obj["card"] as? JsonObject ?: throw NoProof(tr("证明文件里没有名片", "The proof file has no card"))
            val card = try {
                ContactStore.parseCard(cardJson.toString())
            } catch (e: IllegalArgumentException) {
                throw NoProof(e.message ?: "bad card")
            }
            Signed.checkProof(proof, card)?.let {
                throw NoProof(tr("证明的签名不对", "The proof's signature is wrong") + " ($it)")
            }
            return proof to card
        }

        private fun login(user: JsonObject) =
            (user["login"] as? JsonPrimitive)?.content ?: throw IOException("GitHub: no login")

        private fun accountId(user: JsonObject) =
            (user["id"] as? JsonPrimitive)?.longOrNull ?: throw IOException("GitHub: no account id")
    }
}

/** The real thing: anonymous GETs to the GitHub API. */
class OkHttpGet : GithubProof.Http {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    override fun get(url: String): Pair<Int, String> {
        val request = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "mobile-agent")
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (body.length > 2 * 1024 * 1024) throw IOException("GitHub: answer too large")
            return response.code to body
        }
    }
}
