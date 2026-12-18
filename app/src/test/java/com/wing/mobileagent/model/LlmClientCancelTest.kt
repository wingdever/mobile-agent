package com.wing.mobileagent.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * A stop must abort a stream that is mid-flight: the server below sends one
 * token, then holds the connection open and silent, as a slow model does.
 */
class LlmClientCancelTest {
    @Test fun cancellingAbortsABlockedStream() = runBlocking {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            server.accept().use { socket ->
                val input = socket.getInputStream().bufferedReader()
                var length = 0
                while (true) {
                    val line = input.readLine() ?: return@thread
                    if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
                    if (line.isEmpty()) break
                }
                repeat(length) { input.read() }
                val out = socket.getOutputStream()
                out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n\r\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"hi\"}}]}\n\n").toByteArray(),
                )
                out.flush()
                Thread.sleep(60_000) // never finishes on its own
            }
        }
        val target = ModelTarget("test", "m", "http://127.0.0.1:${server.localPort}", "k", null)
        val firstToken = CompletableDeferred<String>()
        val running = async(Dispatchers.Default) {
            LlmClient().streamChat(target, emptyList(), emptyList()) { firstToken.complete(it) }
        }
        assertEquals("hi", withTimeout(5_000) { firstToken.await() })

        val started = System.currentTimeMillis()
        running.cancel()
        val outcome = runCatching { withTimeout(5_000) { running.await() } }.exceptionOrNull()
        val took = System.currentTimeMillis() - started
        assertTrue("expected a cancellation, got $outcome", outcome is CancellationException)
        assertTrue("stop took ${took}ms", took < 2_000)
        server.close()
    }
}
