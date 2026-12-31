package com.wing.mobileagent.remote

import com.wing.mobileagent.config.JsonCodec
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Vectors from agent-specs `docs/v2/identity/approval.md`. */
class ApprovalTest {
    @Test fun argsHashMatchesSpecVector() {
        val args = JsonCodec.json.parseToJsonElement("""{"unit":"nginx.service"}""").jsonObject
        assertEquals("8800b5d13f899797ce0d95d81aa77e04ba63c633151822427676895e0fa60066", Approval.argsHash(args))
    }

    @Test fun argsHashIsKeyOrderIndependent() {
        val a = JsonCodec.json.parseToJsonElement("""{"b":2,"a":1}""").jsonObject
        val b = JsonCodec.json.parseToJsonElement("""{"a":1,"b":2}""").jsonObject
        assertEquals(Approval.argsHash(a), Approval.argsHash(b))
    }

    @Test fun payloadMatchesSpecVector() {
        val text = Approval.payload(
            proposalId = 42,
            action = "services.stop",
            hash = "8800b5d13f899797ce0d95d81aa77e04ba63c633151822427676895e0fa60066",
            choice = "approve",
            expires = 1798732800000,
            device = "SHA256:NWWKnPEINRgM+SwFDQuYOPrd0Gh5wEpo7wyeFUQRCWM",
        )
        assertEquals(
            listOf(
                "sysmgr-approval/v1",
                "proposal: 42",
                "action: services.stop",
                "args: 8800b5d13f899797ce0d95d81aa77e04ba63c633151822427676895e0fa60066",
                "choice: approve",
                "expires: 1798732800000",
                "device: SHA256:NWWKnPEINRgM+SwFDQuYOPrd0Gh5wEpo7wyeFUQRCWM",
            ).joinToString("\n"),
            text,
        )
    }

    @Test fun signWithArgsJsonRejectsBadChoice() {
        try {
            Approval.signWithArgsJson(1, "services.stop", "{}", "maybe", 1)
            throw AssertionError("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // ok
        }
    }
}
