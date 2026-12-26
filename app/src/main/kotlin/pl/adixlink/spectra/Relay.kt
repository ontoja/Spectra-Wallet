package pl.adixlink.spectra

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

interface Line {
    fun say(text: String): Boolean
    fun close()
}

fun interface Relay {
    fun open(channel: String, heard: (String) -> Unit, lost: () -> Unit): Line
}

class SocketRelay private constructor(private val base: String) : Relay {
    private val http = OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS).connectTimeout(15, TimeUnit.SECONDS).followRedirects(false).build()

    override fun open(channel: String, heard: (String) -> Unit, lost: () -> Unit): Line {
        val socket = http.newWebSocket(
            Request.Builder().url("$base/v1/link/$channel/phone").build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) = heard(text)

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost()

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost()
            },
        )
        return object : Line {
            override fun say(text: String) = socket.send(text)

            override fun close() {
                if (!socket.close(1000, null)) socket.cancel()
            }
        }
    }

    companion object {
        fun of(address: String, test: Boolean): SocketRelay? {
            val base = address.trim().trimEnd('/')
            val fine = base.startsWith("https://") || test && base.startsWith("http://")
            return if (fine) SocketRelay(base) else null
        }
    }
}

class Post(private val relay: Relay, private val channel: String, private val scope: CoroutineScope, private val heard: (String) -> Unit, private val present: (Boolean) -> Unit) {
    private class Letter(val id: String, val body: String, val life: Int, val swap: Boolean)

    private val letters = ArrayDeque<Letter>()
    private var line: Line? = null
    private var job: Job? = null
    private var turn = 0

    fun start() {
        if (job?.isActive == true) return
        connect(0)
    }

    fun stop() {
        job?.cancel()
        job = null
        turn++
        line?.close()
        line = null
        present(false)
    }

    fun send(id: String, body: String, life: Int, swap: Boolean = false) {
        if (swap) letters.removeAll { it.id == id }
        val letter = Letter(id, body, life, swap)
        letters += letter
        while (letters.size > MOST) letters.removeFirst()
        line?.say(frame(letter))
    }

    private fun connect(tries: Int) {
        val now = ++turn
        job = scope.launch {
            if (tries > 0) delay((1_000L shl (tries - 1).coerceAtMost(5)).coerceAtMost(LONGEST_WAIT))
            var opened = false
            line = relay.open(
                channel,
                heard = { text ->
                    scope.launch {
                        if (now != turn) return@launch
                        if (!opened) {
                            opened = true
                            letters.forEach { line?.say(frame(it)) }
                        }
                        read(text)
                    }
                },
                lost = {
                    scope.launch {
                        if (now != turn) return@launch
                        line = null
                        present(false)
                        connect(if (opened) 1 else tries + 1)
                    }
                },
            )
        }
    }

    private fun read(text: String) {
        val frame = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return
        (frame["kept"] as? JsonPrimitive)?.contentOrNull?.let { id -> letters.firstOrNull { it.id == id }?.let(letters::remove) }
        (frame["peer"] as? JsonPrimitive)?.booleanOrNull?.let(present)
        val mail = (frame["mail"] as? JsonPrimitive)?.longOrNull ?: return
        val body = (frame["body"] as? JsonPrimitive)?.contentOrNull ?: return
        heard(body)
        line?.say(buildJsonObject { put("got", mail) }.toString())
    }

    private fun frame(letter: Letter): String = buildJsonObject {
        put("put", letter.body)
        put("id", letter.id)
        put("life", letter.life)
        if (letter.swap) put("swap", true)
    }.toString()

    private companion object {
        const val MOST = 24
        const val LONGEST_WAIT = 30_000L
    }
}
