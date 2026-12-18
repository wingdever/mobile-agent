package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.model.SearchClient
import com.wing.mobileagent.model.SearchHit
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebToolsTest {
    private fun obj(json: String) = JsonCodec.json.parseToJsonElement(json) as JsonObject

    @Test fun parsesEachSearchApi() {
        assertEquals(
            listOf(SearchHit("博查", "https://a.cn", "摘要优先", "2026-12-01")),
            SearchClient.parseHits("bocha", obj("""{"code":200,"data":{"webPages":{"value":[
                {"name":"博查","url":"https://a.cn","snippet":"片段","summary":"摘要优先","datePublished":"2026-12-01"}]}}}""")),
        )
        assertEquals(
            listOf(SearchHit("T", "https://t.com", "body")),
            SearchClient.parseHits("tavily", obj("""{"results":[{"title":"T","url":"https://t.com","content":"body"}]}""")),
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

    @Test fun htmlBecomesReadableText() {
        val text = WebTools.htmlToText(
            """<html><head><title>x</title><style>p{color:red}</style></head><body>
               <nav>菜单</nav><script>alert(1)</script>
               <h1>标题</h1><p>第一段 &amp; 更多&nbsp;内容</p><p>第二段&#33;</p><footer>页脚</footer></body></html>""",
        )
        assertEquals("标题\n第一段 & 更多 内容\n第二段!", text)
    }

    @Test fun refusesLocalAddresses() {
        listOf("localhost", "127.0.0.1", "10.0.0.2", "192.168.1.1", "172.16.0.1", "169.254.1.1", "printer.local", "::1")
            .forEach { assertFalse("$it must be refused", WebTools.isPublicHost(it)) }
        assertTrue(WebTools.isPublicHost("8.8.8.8"))
    }
}
