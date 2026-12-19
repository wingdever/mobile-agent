package com.wing.mobileagent.rpc

import com.wing.mobileagent.rpc.commands.CHAT_SEND_PARAMS
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every param the H5 puts on chat.send must pass the RPC allowlist. */
class RpcParamsTest {
    @Test fun chatSendAcceptsEveryParamTheAppSends() {
        val allowed = CHAT_SEND_PARAMS
        val js = File("src/main/assets/web/js/chat.js").readText()
        val send = js.substringAfter("function send() {").substringBefore("function stop() {")
        val sent = Regex("""\bparams\.(\w+)\s*=""").findAll(send).map { it.groupValues[1] }.toSet()
        assertTrue("no params found in app.js", sent.isNotEmpty())
        val missing = sent - allowed
        assertTrue("chat.send params not allowed by chat.send: $missing", missing.isEmpty())
    }
}
