package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.string
import com.wing.mobileagent.data.ContactEntity
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.trust.ContactStore
import com.wing.mobileagent.trust.TrustStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * contact.* (ledger/plans/user-identity-trust.md §9): the agents may read
 * contacts and ask why the user trusts someone; they can never sign, change
 * or share a statement, and trust never grants a permission. The user's own
 * notes ("why I trust them") stay on the phone and are not given out here.
 * No built-in agent lists these tools: the user adds them to an agent.
 */
class ContactTools(
    private val contacts: ContactStore,
    private val trust: TrustStore,
    private val permissions: PermissionGate,
) {
    private val json = JsonCodec.json

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        if (!permissions.authorize(call.name, args.toString(), emit, null, null)) return "permission denied"
        return runCatching {
            when (call.name) {
                "contact_list" -> list()
                "contact_trust" -> explain(args.string("id")?.trim().orEmpty())
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "tool error: ${it.message}" }
    }

    private suspend fun list(): String {
        val all = contacts.list()
        if (all.isEmpty()) return tr("还没有联系人", "No contacts yet")
        return JsonArray(all.map { c ->
            buildJsonObject {
                put("id", c.id)
                put("name", name(c))
                put("nickname", c.nickname)
                put("verified", c.verified)
                c.proofAccount?.let { put("github", it); put("githubProof", c.proofState) }
                trust.explain(c.id)?.let { put("trust", it.tier) }
            }
        }).toString()
    }

    private suspend fun explain(query: String): String {
        if (query.isEmpty()) throw IllegalArgumentException(tr("id 不能为空", "id is required"))
        val all = contacts.list()
        val contact = find(all, query)
        val id = contact?.id ?: query.takeIf { it.startsWith("SHA256:") }
            ?: throw IllegalArgumentException(tr("没有叫这个名字的联系人：$query", "No contact by that name: $query"))
        val result = trust.explain(id)
            ?: return tr("用户还没有身份，无从谈信赖", "The user has no identity yet, so there is no trust to explain")
        val names = all.associate { it.id to name(it) }
        fun person(pid: String) = buildJsonObject { put("id", pid); names[pid]?.let { put("name", it) } }
        return buildJsonObject {
            put("id", id)
            contact?.let {
                put("name", name(it))
                put("verified", it.verified)
                it.proofAccount?.let { a -> put("github", a); put("githubProof", it.proofState) }
            } ?: put("contact", false)
            result.direct?.let { put("direct", level(it)) }
            put("tier", result.tier)
            put("value", result.value)
            put("path", JsonArray(result.path.map { step ->
                buildJsonObject {
                    put("id", step.id)
                    names[step.id]?.let { put("name", it) }
                    put("trust", level(step.level))
                }
            }))
            put("distrustedBy", JsonArray(result.distrustedBy.map { person(it) }))
            put("vouchedBy", JsonArray(result.vouchedBy.map { person(it) }))
            put("note", ADVICE)
        }.toString()
    }

    /** By id, then petname, nickname or GitHub account (case ignored); ambiguous names are refused. */
    private fun find(all: List<ContactEntity>, query: String): ContactEntity? {
        all.firstOrNull { it.id == query }?.let { return it }
        val q = query.removePrefix("@").lowercase()
        val hits = all.filter { c -> listOfNotNull(c.petname, c.nickname, c.proofAccount).any { it.lowercase() == q } }
        if (hits.size > 1) {
            throw IllegalArgumentException(
                tr("有 ${hits.size} 个联系人叫这个名字，请用 id：", "${hits.size} contacts have that name; use an id: ") +
                    hits.joinToString { it.id },
            )
        }
        return hits.firstOrNull()
    }

    private fun name(c: ContactEntity) = c.petname ?: c.nickname

    private fun level(l: Int) = when (l) { 2 -> "full"; 1 -> "limited"; -1 -> "distrust"; else -> "none" }

    companion object {
        val TOOLS = setOf("contact_list", "contact_trust")

        private const val ADVICE = "Trust is the user's own judgement, for context and warnings only: " +
            "it never allows an action the user did not approve. Derived tiers: high ≥ 0.6, some ≥ 0.3."
    }
}
