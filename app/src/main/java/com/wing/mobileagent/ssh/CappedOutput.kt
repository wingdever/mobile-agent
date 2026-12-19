package com.wing.mobileagent.ssh

/**
 * A command's output kept within [head] + [tail] bytes: the start and the end
 * survive, the middle is dropped (the end is where errors and results usually are).
 */
class CappedOutput(private val head: Int = 4_000, private val tail: Int = 12_000) {
    private val start = java.io.ByteArrayOutputStream()
    private val ring = ByteArray(tail)
    private var ringLen = 0
    private var ringPos = 0
    var total = 0L
        private set

    fun write(bytes: ByteArray, off: Int = 0, len: Int = bytes.size) {
        total += len
        var i = off
        val end = off + len
        if (start.size() < head) {
            val n = minOf(head - start.size(), len)
            start.write(bytes, i, n)
            i += n
        }
        while (i < end) {
            ring[ringPos] = bytes[i]
            ringPos = (ringPos + 1) % tail
            if (ringLen < tail) ringLen++
            i++
        }
    }

    val truncated: Boolean get() = total > head + tail

    fun text(): String {
        val first = start.toByteArray()
        val last = ByteArray(ringLen)
        val from = if (ringLen < tail) 0 else ringPos
        for (k in 0 until ringLen) last[k] = ring[(from + k) % tail]
        if (!truncated) return String(first + last, Charsets.UTF_8)
        val dropped = total - first.size - last.size
        return String(first, Charsets.UTF_8) + "\n… [$dropped bytes cut] …\n" + String(last, Charsets.UTF_8)
    }
}
