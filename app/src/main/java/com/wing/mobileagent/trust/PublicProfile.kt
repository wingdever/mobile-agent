package com.wing.mobileagent.trust

import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.PublicDao
import com.wing.mobileagent.data.PublicFollowEntity
import com.wing.mobileagent.data.PublicSlotEntity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * My public profile and the ones I read (ledger/plans/relay.md §6.1).
 *
 * Mine: when turned on, my card and the statements I share sit in a public
 * slot on my relay, rewritten when they change. Theirs: an address someone
 * shared; reading it takes their card and statements like a bundle, and
 * the highest seq seen guards against a relay serving an older version.
 */
class PublicProfile(
    private val dao: PublicDao,
    private val exchange: Exchange,
    private val client: RelayClient,
    private val myCard: () -> JsonObject?,
    private val signer: (JsonObject) -> JsonObject,
    private val relayUrl: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** My profile's slot, if I published one. */
    suspend fun mine(): PublicSlotEntity? = dao.slotsOf(PROFILE).firstOrNull()

    suspend fun address(): PublicDoc.Address? = mine()?.let { PublicDoc.Address(PublicDoc.PROFILE_ADDRESS, it.relay, it.slotId) }

    /**
     * Writes my profile when it changed ([force]: always); makes the slot on
     * my relay the first time. True when something was written.
     */
    suspend fun publish(force: Boolean = false): Boolean {
        val card = myCard() ?: throw IllegalStateException(tr("这台手机还没有身份", "This phone has no identity yet"))
        val (bundle, _) = exchange.bundle(card)
        val statements = Bundle.parse(bundle).second
        val payload = buildJsonObject { put("statements", JsonArray(statements)) }
        val hash = sha256(CanonicalJson.encode(JsonObject(payload + ("card" to card))))
        var slot = mine() ?: newSlot()
        if (!force && slot.sentHash == hash) return false
        slot = write(slot, card, payload)
        dao.putSlot(slot.copy(sentHash = hash))
        return true
    }

    /** Takes my profile off the relay (and forgets the slot even when the relay does not answer). */
    suspend fun unpublish() {
        val slot = mine() ?: return
        runCatching { client.deleteSlot(slot.relay, slot.slotId, key(slot)) }
        dao.deleteSlot(slot.slotId)
    }

    /** Reads the profile at [address]: its owner as a contact (not verified) and their statements. */
    suspend fun follow(address: PublicDoc.Address): Exchange.Imported {
        val slot = client.getSlot(address.relay, address.slotId)
            ?: throw IllegalArgumentException(tr("中继上没有这份公开资料", "The relay has no such public profile"))
        val checked = PublicDoc.check(slot.body, TYPE)
        val old = dao.getFollow(checked.from)
        if (old != null && old.slotId == address.slotId && checked.seq < old.seq) {
            throw IllegalStateException(tr("中继给出的是旧版本", "The relay served an older version"))
        }
        val imported = take(checked)
        dao.putFollow(PublicFollowEntity(checked.from, address.relay, address.slotId, checked.seq, clock()))
        return imported
    }

    /** Re-reads every profile I follow; returns how many changed. */
    suspend fun refresh(errors: MutableList<String>): Int {
        var changed = 0
        for (f in dao.listFollows()) {
            try {
                val slot = client.getSlot(f.relay, f.slotId) ?: continue
                val checked = PublicDoc.check(slot.body, TYPE)
                if (checked.from != f.contactId) throw IllegalArgumentException("the slot now holds someone else")
                if (checked.seq <= f.seq) continue
                take(checked)
                dao.putFollow(f.copy(seq = checked.seq, checkedAt = clock()))
                changed++
            } catch (e: Exception) {
                errors += "${f.contactId.take(16)}: ${e.message}"
            }
        }
        return changed
    }

    suspend fun unfollow(contactId: String) = dao.deleteFollow(contactId)

    /** Forgets everything here (the identity is being removed). */
    suspend fun forgetAll() {
        unpublish()
        dao.clearFollows()
    }

    private suspend fun take(checked: PublicDoc.Checked): Exchange.Imported {
        val statements = (checked.payload["statements"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        return exchange.import(Bundle.build(checked.card, statements))
    }

    private suspend fun newSlot(): PublicSlotEntity {
        val relay = relayUrl() ?: throw IllegalStateException(tr("先在设置 › 中继填写你的中继地址", "Set your relay first in Settings › Relay"))
        val slot = PublicSlotEntity(newId(), RelayClient.base(relay), PROFILE, Signed.encode(IdentityKeys.bytes(IdentityKeys.newScalar(random))), 0, null, clock())
        dao.putSlot(slot)
        return slot
    }

    /** Signs and writes [payload] to [slot] with the next seq; catches up once if another device wrote a later one. */
    private suspend fun write(slot: PublicSlotEntity, card: JsonObject, payload: JsonObject): PublicSlotEntity =
        writeSlot(client, slot, card, TYPE, payload, signer, clock).first.also { dao.putSlot(it) }

    private fun sha256(text: String) = Signed.encode(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    companion object {
        const val TYPE = "public"
        const val PROFILE = "profile"
        private val random = SecureRandom()

        fun newId(): String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16).also { random.nextBytes(it) })

        fun key(slot: PublicSlotEntity) = BigInteger(1, Signed.decode(slot.writeKey))

        /** Writes a signed document of [type] to [slot] with seq + 1 (or past the relay's, on a conflict); the slot with its new seq, and the document. */
        fun writeSlot(
            client: RelayClient,
            slot: PublicSlotEntity,
            card: JsonObject,
            type: String,
            payload: JsonObject,
            signer: (JsonObject) -> JsonObject,
            clock: () -> Long,
        ): Pair<PublicSlotEntity, JsonObject> {
            fun put(seq: Long): Pair<PublicSlotEntity, JsonObject> {
                val doc = signer(PublicDoc.unsigned(card, type, seq, Signed.now(clock()), payload))
                client.putSlot(slot.relay, slot.slotId, key(slot), seq, CanonicalJson.encode(doc).toByteArray())
                return slot.copy(seq = seq, updatedAt = clock()) to doc
            }
            return try {
                put(slot.seq + 1)
            } catch (e: RelayClient.RelayError) {
                if (e.status != 409) throw e
                val current = client.getSlot(slot.relay, slot.slotId)?.seq ?: throw e
                put(maxOf(slot.seq, current) + 1)
            }
        }
    }
}
