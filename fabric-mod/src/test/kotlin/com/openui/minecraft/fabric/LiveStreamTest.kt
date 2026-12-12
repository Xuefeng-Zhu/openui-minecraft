package com.openui.minecraft.fabric

import com.openui.lang.OpenUIValue
import com.openui.minecraft.runtime.OpenUISession
import com.openui.minecraft.runtime.QueryStatus
import com.openui.minecraft.runtime.ToolProvider
import com.sun.net.httpserver.HttpServer
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LiveStreamTest {
    @Test
    fun sseAndLineStreamsRevealPartialTextAndEndOnOwnerThread() {
        for (sse in listOf(true, false)) {
            val release = CountDownLatch(1)
            val owner = Thread.currentThread()
            val framesOnOwner = mutableListOf<Boolean>()
            val type = if (sse) "text/event-stream; charset=utf-8" else "application/x-ndjson"
            val start = "\"root = Stack([greeting])\\ngreeting = TextContent(\\\"Hel\""
            val finish = "\"lo 🌍\\\")\""
            fun wire(line: String) = if (sse) "data: $line\r\n\r\n" else "$line\n"
            withServer(type, { body ->
                body.writeIrregularly(wire(start))
                check(release.await(5, TimeUnit.SECONDS))
                body.writeIrregularly(wire(finish))
                if (sse) body.writeIrregularly(wire("[DONE]"))
            }) { uri ->
                OpenUISession(onFrame = { framesOnOwner += Thread.currentThread() === owner }).use { session ->
                    LiveStream(uri).use { stream ->
                        try {
                            await { stream.tick(session); text(session) == "Hel" }
                            assertTrue(session.frame.streaming)
                        } finally {
                            release.countDown()
                        }
                        await { stream.tick(session); stream.done }
                        assertFalse(session.frame.streaming)
                        assertEquals("Hello 🌍", text(session))
                        assertTrue(framesOnOwner.all { it })
                    }
                }
            }
        }
    }

    @Test
    fun shortHttpBodyKeepsPreviewAndBlocksActionsUntilACompleteRetry() {
        val source = "root = Stack([submit])\nsubmit = Button(\"Send\", @ToAssistant(\"Send\"))\n"
        val release = CountDownLatch(1)
        val events = mutableListOf<String>()
        OpenUISession(onAction = { events += it.humanFriendlyMessage }).use { session ->
            withServer("text/plain", { body ->
                body.writeIrregularly(source)
                check(release.await(5, TimeUnit.SECONDS))
            }, responseLength = source.length + 100L) { uri ->
                LiveStream(uri).use { stream ->
                    try {
                        await { stream.tick(session); session.frame.node("submit") != null }
                        assertTrue(session.frame.streaming)
                    } finally {
                        release.countDown()
                    }
                    val preview = checkNotNull(session.frame.node("submit"))
                    await { stream.tick(session); stream.done }
                    assertTrue(stream.status(session.frame).startsWith("Live stream failed: "))
                    assertFalse(session.frame.streaming)
                    assertTrue(session.frame.incomplete)
                    assertSame(preview.identity, session.frame.node("submit")?.identity)
                    assertFalse(session.frame.actionsEnabled)
                    assertFalse(session.press(preview.identity, "Send").toCompletableFuture().join())
                    session.end()
                    assertFalse(session.frame.actionsEnabled)
                    assertTrue(events.isEmpty())
                }
            }
            withServer("text/plain", { it.writeIrregularly(source) }) { uri ->
                LiveStream(uri).use { stream ->
                    await { stream.tick(session); stream.done }
                    assertEquals("Live stream - complete", stream.status(session.frame))
                    assertTrue(session.frame.actionsEnabled)
                    val submit = checkNotNull(session.frame.node("submit"))
                    assertTrue(session.press(submit.identity, "Send").toCompletableFuture().join())
                    assertEquals(listOf("Send"), events)
                }
            }
        }
    }

    @Test
    fun finishedStreamWithUnknownRootShowsDiagnosticAndKeepsQueryRetry() {
        val calls = mutableListOf<CompletableFuture<OpenUIValue>>()
        val source = "root = NoSuchCard()\nstock = Query(\"stock\", {}, \"Unknown\")\n"
        withServer("text/plain", { it.writeIrregularly(source) }) { uri ->
            OpenUISession(tools = ToolProvider { _, _ ->
                CompletableFuture<OpenUIValue>().also(calls::add)
            }).use { session ->
                LiveStream(uri).use { stream ->
                    await { stream.tick(session); stream.done }
                    assertNull(session.frame.root)
                    val diagnostic = "root [unknown-component]: Unknown component NoSuchCard"
                    assertEquals(diagnostic, stream.status(session.frame))

                    calls.single().completeExceptionally(IllegalStateException("Warehouse unavailable"))
                    session.tick()
                    assertTrue(queryFeedback(session.frame).single().retry(session))
                    calls.last().complete(OpenUIValue.of("24 crates"))
                    session.tick()
                    assertEquals(QueryStatus.Success, session.frame.queries["stock"]?.status)
                    assertEquals(diagnostic, stream.status(session.frame))
                }
            }
        }
    }

    @Test
    fun unknownChildKeepsRenderableSiblingAndCompleteStatus() {
        val source = "root = Stack([bad, greeting])\nbad = NoSuchCard()\ngreeting = TextContent(\"Hello\")\n"
        withServer("text/plain", { it.writeIrregularly(source) }) { uri ->
            OpenUISession().use { session ->
                LiveStream(uri).use { stream ->
                    await { stream.tick(session); stream.done }
                    assertNull(session.frame.node("bad"))
                    assertEquals("Hello", text(session))
                    assertEquals("Live stream - complete", stream.status(session.frame))
                }
            }
        }
    }

    @Test
    fun closeStopsDeliveryFromAnOpenResponse() {
        val release = CountDownLatch(1)
        val sent = CountDownLatch(1)
        withServer("text/plain", { body ->
            body.writeIrregularly("root = Stack([greeting])\ngreeting = TextContent(\"Hel\")\n")
            if (release.await(5, TimeUnit.SECONDS)) {
                try {
                    body.writeIrregularly("greeting = TextContent(\"Changed\")\n")
                } finally {
                    sent.countDown()
                }
            }
        }) { uri ->
            OpenUISession().use { session ->
                LiveStream(uri).use { stream ->
                    try {
                        await { stream.tick(session); text(session) == "Hel" }
                        stream.close()
                    } finally {
                        release.countDown()
                    }
                    assertTrue(sent.await(5, TimeUnit.SECONDS))
                    stream.tick(session)
                    assertEquals("Hel", text(session))
                    assertFalse(stream.done)
                }
            }
        }
    }

    private fun text(session: OpenUISession) =
        session.frame.node("greeting")?.element?.props?.get("text")?.stringOrNull()

    private fun withServer(type: String, serve: (OutputStream) -> Unit, responseLength: Long = 0, run: (URI) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                it.responseHeaders.set("Content-Type", type)
                it.sendResponseHeaders(200, responseLength)
                it.responseBody.use(serve)
            }
        }
        server.start()
        try {
            run(URI("http://127.0.0.1:${server.address.port}/"))
        } finally {
            server.stop(0)
        }
    }

    private fun OutputStream.writeIrregularly(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        var offset = 0
        while (offset < bytes.size) {
            val length = minOf(1 + offset % 5, bytes.size - offset)
            write(bytes, offset, length)
            flush()
            offset += length
        }
    }

    private fun await(ready: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!ready()) {
            check(System.nanoTime() < deadline) { "Timed out waiting for the HTTP stream" }
            Thread.sleep(5)
        }
    }
}
