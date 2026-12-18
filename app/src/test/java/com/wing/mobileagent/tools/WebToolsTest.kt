package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.model.SearchClient
import com.wing.mobileagent.model.SearchHit
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.policy.PermissionGate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress

/**
 * mobile-only parts of the web tools. What must match agent (result text,
 * query and URL rules) is checked by SpecFixturesTest against agent-specs.
 */
class WebToolsTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun obj(json: String) = JsonCodec.json.parseToJsonElement(json) as JsonObject

    @Test fun parsesCharset() {
        assertEquals("gbk", WebTools.parseCharset("text/html; Charset=\"GBK\""))
    }

    @Test fun onlyPublicAddresses() {
        listOf("127.0.0.1", "10.0.0.2", "192.168.1.1", "172.16.0.1", "169.254.1.1", "100.64.0.1", "0.0.0.0",
            "224.0.0.1", "::1", "fe80::1", "fc00::1", "::ffff:192.168.0.1", "2001:db8::1")
            .forEach { assertFalse("$it must be refused", WebTools.isPublicAddress(InetAddress.getByName(it))) }
        listOf("8.8.8.8", "1.1.1.1", "2606:4700:4700::1111", "::ffff:8.8.8.8")
            .forEach { assertTrue("$it is public", WebTools.isPublicAddress(InetAddress.getByName(it))) }
    }

    @Test fun fetchRefusesLocalHostsBeforeConnecting() = runBlocking {
        val providers = ProviderRegistry(File(tmp.root, "l"), File(tmp.root, "a"), File(tmp.root, "t"), File(tmp.root, "w"))
        val tools = WebTools(providers, PermissionGate(File(tmp.root, "p.json"), ApprovalBus()))
        suspend fun fetch(url: String) = tools.execute(ToolCall("c", "web_fetch", """{"url":"$url"}""")) {}
        assertTrue(fetch("http://127.0.0.1:9/").contains("non-public"))
        assertTrue(fetch("http://localhost:9/").contains("non-public"))
        assertTrue(fetch("file:///etc/hosts").contains("unsupported URL scheme"))
        // No web provider configured: the search says where to add one.
        assertTrue(tools.execute(ToolCall("c", "web_search", """{"queries":["x"]}""")) {}.contains("WEB"))
    }

    @Test fun htmlBecomesReadableText() {
        val text = WebTools.htmlToText(
            """<html><head><title>x</title><style>p{color:red}</style></head><body>
               <nav>菜单</nav><script>alert(1)</script><div hidden>藏</div>
               <h1>标题</h1><p>第一段 &amp; 更多&nbsp;内容</p><ul><li>一</li><li>二</li></ul><p>第二段&#33;</p><footer>页脚</footer></body></html>""",
        )
        assertEquals("# 标题\n第一段 & 更多 内容\n- 一\n- 二\n第二段!", text)
    }

    @Test fun parsesEachSearchApi() {
        assertEquals(
            listOf(SearchHit("博查", "https://a.cn", "摘要优先", "2026-12-01")),
            SearchClient.parseHits("bocha", obj("""{"code":200,"data":{"webPages":{"value":[
                {"name":"博查","url":"https://a.cn","snippet":"片段","summary":"摘要优先","datePublished":"2026-12-01"}]}}}""")),
        )
        assertEquals(
            listOf(SearchHit("T", "https://t.com", "body")),
            SearchClient.parseHits("tavily", obj("""{"answer":"ans","results":[{"title":"T","url":"https://t.com","content":"body"}]}""")),
        )
        assertEquals(
            listOf(SearchHit("B", "https://b.com", "desc", "2 days ago")),
            SearchClient.parseHits("brave", obj("""{"web":{"results":[{"title":"B","url":"https://b.com","description":"desc","age":"2 days ago"}]}}""")),
        )
        assertEquals(
            listOf(SearchHit("S", "https://s.org", "c")),
            SearchClient.parseHits("searxng", obj("""{"results":[{"title":"S","url":"https://s.org","content":"c"},{"title":"no url"}]}""")),
        )
        assertTrue(SearchClient.parseHits("bocha", obj("""{"code":403,"msg":"denied"}""")).isEmpty())
    }
}
