package com.wing.mobileagent.trust

import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.AttestationDao
import com.wing.mobileagent.data.AttestationEntity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Statements and the trust they add up to (ledger/plans/user-identity-trust.md
 * §6–7). Mine are signed here; others' (U3) are checked against their
 * signer's key before they are kept. Only the newest per type, from → to and
 * scope counts, so only that one is stored.
 */
class TrustStore(
    private val dao: AttestationDao,
    private val selfId: () -> String?,
    /** Signs a statement with my private key (may ask for the screen lock). */
    private val signer: (JsonObject) -> JsonObject,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Signs and keeps my statement about [to]; [note] stays on this phone. */
    suspend fun sign(type: String, to: String, level: Int, note: String? = null, scope: String = "*"): AttestationEntity {
        val me = selfId() ?: throw IllegalStateException(tr("先创建身份，才能签发声明", "Create your identity first to sign statements"))
        if (to == me) throw IllegalArgumentException(tr("不能对自己签声明", "You cannot sign a statement about yourself"))
        // A statement in the same second as the last must still be newer.
        val old = dao.getAttestation(type, me, to, scope)
        var at = Signed.now(clock())
        if (old != null && at <= old.at) at = Signed.now(java.time.Instant.parse(old.at).toEpochMilli() + 1)
        val signed = signer(Signed.attestation(type, me, to, level, scope, at))
        val entity = entity(signed, note?.trim()?.takeIf { it.isNotEmpty() }?.take(200) ?: old?.note, null)
            .copy(share = old?.share ?: shareFor(to))
        dao.putAttestation(entity)
        return entity
    }

    /**
     * Keeps someone's statement if it is signed by [signerKey] (their card's
     * key) and newer than what is here. True when it was kept.
     */
    suspend fun accept(statement: JsonObject, signerKey: ByteArray, via: String?): Boolean {
        Signed.checkAttestation(statement, signerKey)?.let { throw IllegalArgumentException("statement: $it") }
        val e = entity(statement, null, via)
        val old = dao.getAttestation(e.type, e.fromId, e.toId, e.scope)
        if (old != null && old.at >= e.at) return false
        dao.putAttestation(e.copy(note = old?.note))
        return true
    }

    /** Changes the note on my statement; local only, so nothing is signed. */
    suspend fun setNote(type: String, to: String, note: String, scope: String = "*"): AttestationEntity? {
        val old = mine(type, to, scope) ?: return null
        return old.copy(note = note.trim().takeIf { it.isNotEmpty() }?.take(200)).also { dao.putAttestation(it) }
    }

    /**
     * Whether my statements about [to] (rely and verify) go in my statement
     * bundle: self or contacts. Returns how many statements it applies to.
     */
    suspend fun setShare(to: String, share: String): Int {
        require(share in SHARES) { "share: $share" }
        val mine = TYPES.mapNotNull { mine(it, to) }
        mine.forEach { dao.putAttestation(it.copy(share = share)) }
        return mine.size
    }

    /** How my statements about [to] are shared (self when there are none). */
    suspend fun shareFor(to: String): String =
        TYPES.mapNotNull { mine(it, to) }.firstOrNull()?.share ?: "self"

    /** My statements that go in my bundle. */
    suspend fun shared(): List<JsonObject> {
        val me = selfId() ?: return emptyList()
        return dao.listAttestations()
            .filter { it.fromId == me && it.share != "self" }
            .map { kotlinx.serialization.json.Json.parseToJsonElement(it.json) as JsonObject }
    }

    /** Forgets my own statements (when the identity is removed from this phone). */
    suspend fun forgetMine() {
        selfId()?.let { dao.deleteFrom(it) }
    }

    /** How many statements of [fromId]'s are here. */
    suspend fun countFrom(fromId: String): Int = dao.listAttestations().count { it.fromId == fromId }

    /** Forgets every statement [fromId] made (when they stop being a contact). */
    suspend fun forgetFrom(fromId: String) {
        if (fromId != selfId()) dao.deleteFrom(fromId)
    }

    /** My statement of [type] about [to], if any. */
    suspend fun mine(type: String, to: String, scope: String = "*"): AttestationEntity? =
        selfId()?.let { dao.getAttestation(type, it, to, scope) }

    /** How much I trust [target], and why; null without an identity. */
    suspend fun explain(target: String): TrustGraph.Result? {
        val me = selfId() ?: return null
        val all = dao.listAttestations().filter { it.scope == "*" }
        fun edges(type: String) = all.filter { it.type == type }.map { TrustGraph.Edge(it.fromId, it.toId, it.level) }
        return TrustGraph.explain(me, edges("rely"), edges("verify"), target)
    }

    companion object {
        val TYPES = listOf("rely", "verify")
        val SHARES = listOf("self", "contacts")
    }

    private fun entity(a: JsonObject, note: String?, via: String?) = AttestationEntity(
        type = str(a, "type"),
        fromId = str(a, "from"),
        toId = str(a, "to"),
        scope = str(a, "scope"),
        level = (a["level"] as JsonPrimitive).intOrNull!!,
        at = str(a, "at"),
        json = CanonicalJson.encode(a),
        note = note,
        via = via,
        receivedAt = clock(),
    )

    private fun str(a: JsonObject, key: String) = (a[key] as JsonPrimitive).content
}
