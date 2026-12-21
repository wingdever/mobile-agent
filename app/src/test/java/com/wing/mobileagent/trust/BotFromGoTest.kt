package com.wing.mobileagent.trust

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * A card, a post and a group document made by network-relay's bot SDK (Go,
 * bot package; regenerate with a small `go run` that calls bot.NewIdentity,
 * bot.Unsigned and Identity.Sign): the app must read them exactly as its own.
 */
class BotFromGoTest {
    private val card = CARD
    private val post = POST
    private val group = GROUP

    @Test fun bothSidesWriteTheSameCanonicalJson() {
        for (text in listOf(card, post, group)) assertEquals(text, CanonicalJson.encode(Json.parseToJsonElement(text)))
    }

    @Test fun theBotCardChecksAndSaysBot() {
        val c = ContactStore.parseCard(card)
        assertTrue(ContactStore.isBot(c))
        assertTrue(ContactStore.isBot(card))
        assertFalse(ContactStore.isBot(Json.parseToJsonElement(card).jsonObject.let { JsonObject(it - "bot") }))
        try {
            ContactStore.parseCard(card.replace("\"bot\":true", "\"bot\":\"yes\""))
            fail("a string bot flag passed")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun theBotPostAndGroupDocumentCheck() {
        val p = PublicDoc.check(post.toByteArray(), Groups.POST)
        assertTrue(ContactStore.isBot(p.card))
        assertEquals("欢迎 \"quoted\"\n😀", PublicDoc.str(p.payload, "text"))
        val g = PublicDoc.check(group.toByteArray(), Groups.GROUP)
        assertEquals(3L, g.seq)
        val doc = Groups.Doc.of(g.payload)
        assertEquals("default", doc.name)
        assertTrue(doc.open)
        assertEquals("1", doc.openSenderId)
        assertEquals(listOf("SHA256:x"), doc.banned)
        try {
            PublicDoc.check(group.replace("\"name\":\"default\"", "\"name\":\"defaulT\"").toByteArray(), Groups.GROUP)
            fail("a changed document passed")
        } catch (_: IllegalArgumentException) {
        }
    }

    private companion object {
        const val CARD = """{"about":"Run by this relay's operator. 由本中继运营者运行。","at":"2026-12-21T08:17:38.094Z","bot":true,"encKey":"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE/WM8YFUOVHBQUFZKrFwfnq85ith3UhAfC5wrzqdrL3oTdaTkEbwRZDdk5DmrFH42ObNyDvhzJCLPXrCwg981tg==","encVer":1,"id":"SHA256:K+h1nAscg8WUSTwPhDUfdbOR9SkGOsohjggLZX74YtQ","key":"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAETHHSIN6Km1mAQlTiRNVIGbgvaytm+yr/zQepoRnjiSuokkUZYiQjpj4Ilh7Yh1R2DvUka1sNcTtk6rwHnIq3Vg==","nickname":"welcome","sig":"MEQCIBvfB19Js2FlGGRIeka4gqJTJ8uzpiScnMgIvzqY9/BAAiBGVoTqQtJ58ubJqq/SaiFTX5LyX6nr+7Xj/6/rqvESBw==","type":"card","v":1}"""
        const val POST = """{"at":"2026-12-21T08:00:00.000Z","from":"SHA256:K+h1nAscg8WUSTwPhDUfdbOR9SkGOsohjggLZX74YtQ","group":"Z3JvdXAtc2xvdC0wMTIzNDU2Nzg5","msgId":"bXNnLWlkLTAxMjM0NTY3","payload":{"card":{"about":"Run by this relay's operator. 由本中继运营者运行。","at":"2026-12-21T08:17:38.094Z","bot":true,"encKey":"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE/WM8YFUOVHBQUFZKrFwfnq85ith3UhAfC5wrzqdrL3oTdaTkEbwRZDdk5DmrFH42ObNyDvhzJCLPXrCwg981tg==","encVer":1,"id":"SHA256:K+h1nAscg8WUSTwPhDUfdbOR9SkGOsohjggLZX74YtQ","key":"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAETHHSIN6Km1mAQlTiRNVIGbgvaytm+yr/zQepoRnjiSuokkUZYiQjpj4Ilh7Yh1R2DvUka1sNcTtk6rwHnIq3Vg==","nickname":"welcome","sig":"MEQCIBvfB19Js2FlGGRIeka4gqJTJ8uzpiScnMgIvzqY9/BAAiBGVoTqQtJ58ubJqq/SaiFTX5LyX6nr+7Xj/6/rqvESBw==","type":"card","v":1},"replyTo":"abc","text":"欢迎 \"quoted\"\n😀"},"sig":"MEQCIF24p8GImBf1UB/IwATnz1s+e3qe5VMvobcR5EYwTwXOAiBGo94WL2HkX/quZTNo9cDCAX5VVOF7ethDOSPSXP1wPw==","type":"post","v":1}"""
        const val GROUP = """{"at":"2026-12-21T08:00:00.000Z","from":"SHA256:K+h1nAscg8WUSTwPhDUfdbOR9SkGOsohjggLZX74YtQ","payload":{"about":"x","banned":["SHA256:x"],"card":{"about":"Run by this relay's operator. 由本中继运营者运行。","at":"2026-12-21T08:17:38.094Z","bot":true,"encKey":"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE/WM8YFUOVHBQUFZKrFwfnq85ith3UhAfC5wrzqdrL3oTdaTkEbwRZDdk5DmrFH42ObNyDvhzJCLPXrCwg981tg==","encVer":1,"id":"SHA256:K+h1nAscg8WUSTwPhDUfdbOR9SkGOsohjggLZX74YtQ","key":"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAETHHSIN6Km1mAQlTiRNVIGbgvaytm+yr/zQepoRnjiSuokkUZYiQjpj4Ilh7Yh1R2DvUka1sNcTtk6rwHnIq3Vg==","nickname":"welcome","sig":"MEQCIBvfB19Js2FlGGRIeka4gqJTJ8uzpiScnMgIvzqY9/BAAiBGVoTqQtJ58ubJqq/SaiFTX5LyX6nr+7Xj/6/rqvESBw==","type":"card","v":1},"members":[],"name":"default","open":true,"post":{"sendKey":"AAAA","senderId":"1"},"queue":{"queueId":"cXVldWUtaWQtMDEyMzQ1Njc4OQ","relay":"https://relay.example"}},"seq":3,"sig":"MEQCIHVfMaiLyVpEOBNH92RVO9UBSyGyVr6+29FceCc26Fv8AiAoP4SuFavcqOpXNpqVGO7xp9vYy7IA+mQBWwQeUyuCBw==","type":"group","v":1}"""
    }
}
