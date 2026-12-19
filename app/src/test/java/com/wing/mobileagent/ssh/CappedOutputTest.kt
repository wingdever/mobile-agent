package com.wing.mobileagent.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CappedOutputTest {
    @Test fun shortOutputIsKeptWhole() {
        val out = CappedOutput(head = 4, tail = 6)
        out.write("hello".toByteArray())
        out.write(" you".toByteArray())
        assertFalse(out.truncated)
        assertEquals("hello you", out.text())
    }

    @Test fun exactlyFullIsNotCut() {
        val out = CappedOutput(head = 4, tail = 6)
        out.write("0123456789".toByteArray())
        assertFalse(out.truncated)
        assertEquals("0123456789", out.text())
    }

    @Test fun longOutputKeepsStartAndEnd() {
        val out = CappedOutput(head = 4, tail = 6)
        "abcdefghijklmnopqrstuvwxyz".forEach { out.write(byteArrayOf(it.code.toByte())) }
        assertTrue(out.truncated)
        assertEquals(26L, out.total)
        assertEquals("abcd\n… [16 bytes cut] …\nuvwxyz", out.text())
    }

    @Test fun writesWithOffset() {
        val out = CappedOutput(head = 2, tail = 3)
        out.write("xxABCDEFGyy".toByteArray(), 2, 7)
        assertEquals("AB\n… [2 bytes cut] …\nEFG", out.text())
    }
}
