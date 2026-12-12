package com.openui.minecraft.fabric

import com.openui.lang.OpenUIErrorCode
import com.openui.lang.OpenUIErrorSource
import com.openui.lang.OpenUIValue
import com.openui.minecraft.runtime.ActionEvent
import com.openui.minecraft.runtime.OpenUISession
import com.openui.minecraft.runtime.RenderFrame
import com.openui.minecraft.runtime.ToolProvider
import java.io.BufferedReader
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue

/** The built-in command has no registered tools. Resolve attempts through the standard diagnostic path. */
internal fun liveCommandSession(onAction: (ActionEvent) -> Unit): OpenUISession =
    OpenUISession(demoLibrary, tools = ToolProvider { _, _ -> null }, onAction = onAction)

/** Reads HTTP on a virtual thread and drains deltas on the screen's owner thread. */
internal class LiveStream(uri: URI) : AutoCloseable {
    private sealed interface Event {
        data class Delta(val text: String) : Event
        data class End(val error: String? = null) : Event
    }

    private val queue = ArrayBlockingQueue<Event>(64)
    @Volatile private var closed = false
    private val worker = Thread.ofVirtual().name("OpenUI HTTP stream").start { read(uri) }
    private var terminal: Event.End? = null
    val done: Boolean get() = terminal != null

    fun tick(session: OpenUISession) {
        if (closed || done || queue.isEmpty()) return
        val batch = ArrayList<Event>()
        queue.drainTo(batch)
        val delta = buildString {
            for (event in batch) {
                if (event is Event.Delta) append(event.text)
            }
        }
        if (delta.isNotEmpty()) session.push(delta)

        // The reader always publishes its terminal event last.
        val end = batch.lastOrNull() as? Event.End ?: return
        terminal = end
        if (end.error == null) session.end() else session.failStream()
    }

    fun status(frame: RenderFrame): String {
        val end = terminal ?: return if (frame.streaming) "Live stream - streaming" else "Live stream - connecting"
        return when {
            end.error != null -> "Live stream failed: ${end.error}"
            frame.root == null -> missingRootDiagnostic(frame)
            else -> unavailableToolDiagnostic(frame) ?: "Live stream - complete"
        }
    }

    private fun unavailableToolDiagnostic(frame: RenderFrame): String? {
        val unavailable = frame.errors.filter { it.code == OpenUIErrorCode.ToolNotFound }
        val error = unavailable.lastOrNull { it.source == OpenUIErrorSource.Mutation }
            ?: unavailable.firstOrNull() ?: return null
        return "${error.statementId} [${error.code.wire}]: Unavailable tool ${error.toolName}. ${error.hint.orEmpty()}".trimEnd()
    }

    private fun missingRootDiagnostic(frame: RenderFrame): String {
        val errors = frame.errors.filter { it.source == OpenUIErrorSource.Parser || it.source == OpenUIErrorSource.Runtime }
        val error = errors.firstOrNull { it.statementId == "root" }
            ?: errors.firstOrNull { it.code != OpenUIErrorCode.NoRoot }
            ?: errors.firstOrNull()
            ?: return "root [no-root]: No renderable root"
        val detail = if (error.code == OpenUIErrorCode.UnknownComponent && error.component != null) {
            "Unknown component ${error.component}"
        } else {
            error.message.lineSequence().first()
        }
        return "${error.statementId ?: "root"} [${error.code.wire}]: $detail"
    }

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
                        .header("Accept", "text/event-stream; openui-delta=json, text/event-stream, text/plain, application/x-ndjson")
                        .GET().build()
                    val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
                    response.body().bufferedReader(Charsets.UTF_8).use { reader ->
                        if (response.statusCode() !in 200..299) throw IOException("HTTP ${response.statusCode()}")
                        val contentType = response.headers().firstValue("Content-Type").orElse("").split(';')
                        when (contentType.first().trim().lowercase()) {
                            "text/event-stream" -> readEvents(reader, json = contentType.drop(1).any { parameter ->
                                parameter.substringBefore('=').trim().equals("openui-delta", ignoreCase = true) &&
                                    parameter.substringAfter('=', "").trim().removeSurrounding("\"").equals("json", ignoreCase = true)
                            })
                            "application/x-ndjson" -> readJsonLines(reader)
                            else -> readSource(reader)
                        }
                    }
                }
            publish(Event.End())
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Exception) {
            if (!closed) publish(Event.End(error.message ?: "Connection failed"))
        }
    }

    private fun readEvents(reader: BufferedReader, json: Boolean) {
        val data = ArrayList<String>()
        fun dispatch(): Boolean {
            if (data.isEmpty()) return true
            val payload = data.joinToString("\n")
            data.clear()
            if (payload == "[DONE]") return false
            emit(if (json) decodeString(payload) else payload)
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
        // EOF can terminate the last data line, but only [DONE] completes SSE.
        if (!closed && dispatch()) throw IOException("SSE ended before [DONE]")
    }

    private fun readJsonLines(reader: BufferedReader) {
        var first = true
        while (!closed) {
            val raw = reader.readLine() ?: return
            val line = if (first) raw.removePrefix("\uFEFF") else raw
            first = false
            if (line == "[DONE]") return
            if (line.isNotBlank()) emit(decodeString(line))
        }
    }

    private fun readSource(reader: BufferedReader) {
        val buffer = CharArray(4096)
        var first = true
        while (!closed) {
            val length = reader.read(buffer)
            if (length < 0) return
            val chunk = String(buffer, 0, length)
            emit(if (first) chunk.removePrefix("\uFEFF") else chunk)
            first = false
        }
    }

    private fun decodeString(text: String): String =
        runCatching { OpenUIValue.fromJson(text).stringOrNull() }.getOrNull()
            ?: throw IOException("Expected a JSON string delta")

    private fun emit(delta: String) {
        if (delta.isNotEmpty()) publish(Event.Delta(delta))
    }

    private fun publish(event: Event) {
        if (!closed) queue.put(event)
    }
}
