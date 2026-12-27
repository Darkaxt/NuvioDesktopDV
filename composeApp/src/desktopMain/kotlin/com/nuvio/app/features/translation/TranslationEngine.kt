package com.nuvio.app.features.translation

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * translateLocally (MIT, https://github.com/XapaJIaMnu/translateLocally), spoken to through its pipes: a length in
 * four little-endian bytes, then JSON. One process answers one text after another and is let go when idle; it also
 * ends by itself when its input closes, so it never outlives the app.
 */
internal class TranslationEngine(private val exe: Path, private val packs: Path, private val home: Path) {
    private var process: Process? = null
    private var idle: ScheduledFuture<*>? = null
    private var lastId = 0

    @Synchronized
    fun translate(text: String, from: String, to: String): String {
        idle?.cancel(false)
        val running = process?.takeIf { it.isAlive } ?: start().also { process = it }
        val deadline = timer.schedule({ running.destroyForcibly() }, ANSWER_SECONDS, TimeUnit.SECONDS)
        try {
            val id = ++lastId
            send(running, id, text, from, to)
            return answer(running, id)
        } catch (failure: Exception) {
            stop()
            throw failure
        } finally {
            deadline.cancel(false)
            if (process != null) idle = timer.schedule(::stop, IDLE_SECONDS, TimeUnit.SECONDS)
        }
    }

    /** Also needed after a new pack arrived: the program lists its packs when it starts. */
    @Synchronized
    fun stop() {
        idle?.cancel(false)
        process?.let { ending ->
            runCatching { ending.outputStream.close() }
            // Its files can be replaced only once it is gone.
            ending.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        }
        process = null
    }

    private fun start(): Process = ProcessBuilder(exe.toString(), "-p")
        .directory(packs.toFile())
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .apply {
            // What it keeps of its own goes into our folder, not into the user's profile.
            listOf("APPDATA", "LOCALAPPDATA", "TEMP", "TMP").forEach { environment()[it] = home.toString() }
        }
        .start()

    private fun send(running: Process, id: Int, text: String, from: String, to: String) {
        val body = buildJsonObject {
            put("id", id)
            put("command", "Translate")
            putJsonObject("data") {
                put("src", from)
                put("trg", to)
                put("text", text)
                put("html", false)
            }
        }.toString().toByteArray()
        running.outputStream.run {
            write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(body.size).array())
            write(body)
            flush()
        }
    }

    private fun answer(running: Process, id: Int): String {
        val input = DataInputStream(running.inputStream)
        while (true) {
            val size = Integer.reverseBytes(input.readInt())
            if (size !in 0..MAX_ANSWER) throw IOException("The translator's answer has an impossible length")
            val answer = Json.parseToJsonElement(ByteArray(size).also(input::readFully).decodeToString()).jsonObject
            // Progress notes come before the answer.
            if (answer["update"]?.jsonPrimitive?.booleanOrNull == true || answer["id"]?.jsonPrimitive?.intOrNull != id) continue
            if (answer["success"]?.jsonPrimitive?.booleanOrNull != true) {
                throw IOException("The translator said: ${answer["error"]?.jsonPrimitive?.contentOrNull?.take(200)}")
            }
            return ((answer["data"] as? JsonObject)?.get("target") as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull
                ?: throw IOException("The translator's answer has no text")
        }
    }

    private companion object {
        const val ANSWER_SECONDS = 60L
        const val IDLE_SECONDS = 60L
        const val MAX_ANSWER = 16 * 1024 * 1024
        /** Two, so an idle stop that waits for a running translation never holds up that one's deadline. */
        val timer = Executors.newScheduledThreadPool(2) { task -> Thread(task, "nuvio-translation-timer").apply { isDaemon = true } }
    }
}
