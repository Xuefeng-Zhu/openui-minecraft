package com.openui.minecraft.fabric

import com.openui.lang.OpenUIValue
import com.openui.minecraft.runtime.OpenUISession
import java.io.BufferedReader
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue

/** Reads HTTP on a virtual thread and drains deltas on the screen's owner thread. */
internal class LiveStream(uri: URI) : AutoCloseable {
    private sealed interface Event {
        data class Delta(val text: String) : Event
        data class End(val error: String? = null) : Event
    }

    private val queue = ArrayBlockingQueue<Event>(64)
    @Volatile private var closed = false
    private val worker = Thread.ofVirtual().name("OpenUI HTTP stream").start { read(uri) }
    private var message = "Live stream - connecting"
    var done = false
        private set

    fun tick(session: OpenUISession) {
        if (closed || done) return
        repeat(64) {
            when (val event = queue.poll() ?: return) {
                is Event.Delta -> {
                    message = "Live stream - streaming"
                    session.push(event.text)
                }
                is Event.End -> {
                    done = true
                    message = event.error?.let { "Live stream failed: $it" } ?: "Live stream - complete"
                    session.end()
                    return
                }
            }
        }
    }

    fun status(): String = message

    override fun close() {
        closed = true
        worker.interrupt()
        queue.clear()
    }

    private fun read(uri: URI) {
        try {
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL).build().use { client ->
                    val request = HttpRequest.newBuilder(uri)
                        .header("Accept", "text/event-stream, text/plain, application/x-ndjson")
                        .GET().build()
                    val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
                    response.body().bufferedReader(Charsets.UTF_8).use { reader ->
                        if (response.statusCode() !in 200..299) throw IOException("HTTP ${response.statusCode()}")
                        val type = response.headers().firstValue("Content-Type").orElse("")
                            .substringBefore(';').trim()
                        if (type.equals("text/event-stream", ignoreCase = true)) readEvents(reader)
                        else readLines(reader)
                    }
                }
            publish(Event.End())
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Exception) {
            if (!closed) publish(Event.End(error.message ?: "Connection failed"))
        }
    }

    private fun readEvents(reader: BufferedReader) {
        val data = ArrayList<String>()
        fun dispatch(): Boolean {
            if (data.isEmpty()) return true
            val payload = data.joinToString("\n")
            data.clear()
            if (payload == "[DONE]") return false
            emit(decodeString(payload) ?: payload)
            return true
        }
        var first = true
        while (!closed) {
            val raw = reader.readLine() ?: break
            val line = if (first) raw.removePrefix("\uFEFF") else raw
            first = false
            when {
                line.isEmpty() -> if (!dispatch()) return
                line == "data" -> data += ""
                line.startsWith("data:") -> data += line.substring(5).removePrefix(" ")
            }
        }
        if (!closed) dispatch()
    }

    private fun readLines(reader: BufferedReader) {
        var first = true
        while (!closed) {
            val raw = reader.readLine() ?: return
            val line = if (first) raw.removePrefix("\uFEFF") else raw
            first = false
            if (line == "[DONE]") return
            emit(decodeString(line) ?: "$line\n")
        }
    }

    private fun decodeString(text: String): String? =
        if (text.startsWith('"')) runCatching { OpenUIValue.fromJson(text).stringOrNull() }.getOrNull() else null

    private fun emit(delta: String) {
        if (delta.isNotEmpty()) publish(Event.Delta(delta))
    }

    private fun publish(event: Event) {
        if (!closed) queue.put(event)
    }
}
