package com.wing.mobileagent.devicelink

import com.wing.mobileagent.config.JsonCodec
import kotlinx.serialization.json.JsonObject
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * device-link framing: 4-byte big-endian length + UTF-8 JSON. The length
 * counts JSON bytes only. Matches agent/core/device-link/frame.js.
 */
object DeviceProtocol {
    const val HEADER_BYTES = 4
    const val DEFAULT_MAX_FRAME = 64 * 1024

    class FrameTooLarge(val size: Int) : Exception("frame too large: $size")

    fun encode(message: JsonObject, maxFrame: Int = DEFAULT_MAX_FRAME): ByteArray {
        val json = JsonCodec.json.encodeToString(JsonObject.serializer(), message)
        val body = json.toByteArray(StandardCharsets.UTF_8)
        if (body.size > maxFrame) throw FrameTooLarge(body.size)
        val header = ByteBuffer.allocate(HEADER_BYTES).putInt(body.size).array()
        return header + body
    }

    /** Streaming decoder: feed any chunk boundary, returns complete messages. */
    class Decoder(private val maxFrame: Int = DEFAULT_MAX_FRAME) {
        private var buffer = ByteArray(0)
        private var expected: Int? = null

        fun feed(chunk: ByteArray): List<JsonObject> {
            buffer += chunk
            val out = mutableListOf<JsonObject>()
            while (true) {
                if (buffer.size < HEADER_BYTES) break
                if (expected == null) {
                    val size = ByteBuffer.wrap(buffer, 0, HEADER_BYTES).int
                    if (size < 0 || size > maxFrame) throw FrameTooLarge(size)
                    expected = size
                }
                val total = HEADER_BYTES + expected!!
                if (buffer.size < total) break
                val body = buffer.copyOfRange(HEADER_BYTES, total)
                buffer = buffer.copyOfRange(total, buffer.size)
                expected = null
                val text = String(body, StandardCharsets.UTF_8)
                out += JsonCodec.json.parseToJsonElement(text) as JsonObject
            }
            return out
        }

        fun reset() {
            buffer = ByteArray(0)
            expected = null
        }
    }
}
