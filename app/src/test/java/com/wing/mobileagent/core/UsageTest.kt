package com.wing.mobileagent.core

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.model.Usage
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageTest {
    private fun parse(json: String) = Usage.parse(JsonCodec.json.parseToJsonElement(json) as JsonObject)

    @Test fun openAiStyleWithDetails() {
        assertEquals(
            Usage(input = 1200, output = 300, reasoning = 120, cached = 1000),
            parse("""{"prompt_tokens":1200,"completion_tokens":300,"total_tokens":1500,
                "prompt_tokens_details":{"cached_tokens":1000},
                "completion_tokens_details":{"reasoning_tokens":120}}"""),
        )
    }

    @Test fun deepSeekCacheHitAndPlainCounts() {
        assertEquals(Usage(50, 7, null, 32), parse("""{"prompt_tokens":50,"completion_tokens":7,"prompt_cache_hit_tokens":32}"""))
        assertEquals(Usage(5, 0), parse("""{"prompt_tokens":5}"""))
    }

    @Test fun anthropicStyle() {
        assertEquals(Usage(10, 20, null, 4), parse("""{"input_tokens":10,"output_tokens":20,"cache_read_input_tokens":4}"""))
    }

    @Test fun nothingUsableIsNull() {
        assertNull(Usage.parse(null))
        assertNull(parse("""{"total_tokens":9}"""))
    }
}
