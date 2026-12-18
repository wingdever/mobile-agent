package com.wing.mobileagent.devicelink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiTreeTextTest {
    private val tree = """
        {"screen":{"page":"agents-tab","title":"智能体","busy":false,"layers":["page","modal:permission"],"actions":["back"]},
         "ui":{"id":"root","name":"root","children":[
           {"id":"page","name":"page","type":"layer","covered":true,"children":[
             {"id":"page/agents-tab/agent-grid/agent-card[translator]","name":"agent-card","type":"button","text":"中英翻译"}]},
           {"id":"modal:permission","name":"modal:permission","type":"layer","children":[
             {"id":"modal:permission/perm-allow-btn","name":"perm-allow-btn","type":"button","text":"允许","protected":true},
             {"id":"modal:permission/api-key","name":"api-key","type":"edit","secret":true,"actions":["setText"]}]}]}}
    """.trimIndent()

    @Test fun rendersTheSameShapeAsTheDesktopTool() {
        val text = UiTreeText.render(tree, listOf("DONE: back on screen"))
        val lines = text.lines()
        assertTrue(lines[0] == "DONE: back on screen")
        assertTrue(lines[1].startsWith("SCREEN agents-tab \"智能体\" · busy=no · layers: page › modal:permission"))
        assertTrue(text.contains("GLOBAL (node_id \"screen\"): back"))
        assertTrue(text.contains("page layer {covered: no actions}"))
        assertTrue(text.contains("\n  agent-card[translator] button \"中英翻译\""))
        assertTrue(text.contains("perm-allow-btn button \"允许\" {protected: user only}"))
        assertTrue(text.contains("[modal:permission/api-key] edit {secret: value hidden} → setText"))
        assertFalse(text.contains("[page/agents-tab"))
    }

    @Test fun cutNodesShowTheirFullIdSoTheyCanBeRead() {
        val long = "长".repeat(400)
        val cut = """
            {"screen":{"page":"chat-page","layers":["page"]},
             "ui":{"id":"root","name":"root","children":[{"id":"page","name":"page","type":"layer","children":[
               {"id":"page/chat-page/message-list/assistant[3]/content","name":"content","text":"开头…","cut":true},
               {"id":"page/chat-page/message-list/assistant[5]/content","name":"content","text":"$long"},
               {"id":"page/chat-page/message-list/user[4]/content","name":"content","text":"短"}]}]}}
        """.trimIndent()
        val text = UiTreeText.render(cut)
        assertTrue(text.contains("[page/chat-page/message-list/assistant[3]/content] \"开头…\" {${UiTreeText.CUT}}"))
        // The renderer's own shortening counts as cut too.
        assertTrue(text.contains("[page/chat-page/message-list/assistant[5]/content]"))
        assertTrue(text.contains("\n  content \"短\""))
    }

    @Test fun rendersFullTextWithLineBreaksAndErrors() {
        val ok = """{"nodeId":"page/x/content","name":"content","type":"container","text":"第一行\n第二行","length":7,"truncated":false}"""
        assertTrue(UiTreeText.renderText(ok) == "TEXT of page/x/content (container, 7 chars)\n第一行\n第二行")
        val big = """{"nodeId":"n","type":"edit","text":"abc","length":50000,"truncated":true}"""
        assertTrue(UiTreeText.renderText(big).startsWith("TEXT of n (edit, 50000 chars, first 3 shown)"))
        assertTrue(UiTreeText.renderText("""{"error":"node is secret: n"}""") == "error: node is secret: n")
    }

    @Test fun reportsAnUnavailableTree() {
        assertTrue(UiTreeText.render("{\"ui\":{},\"enabled\":false}").contains("unavailable"))
        assertTrue(UiTreeText.render("not json").contains("unavailable"))
    }
}
