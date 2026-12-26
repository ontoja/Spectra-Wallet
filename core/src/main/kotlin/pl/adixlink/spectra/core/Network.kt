package pl.adixlink.spectra.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

class HttpFailure(val status: Int, val retryAfter: Long? = null) : IOException("HTTP $status")
class RpcFailure(val code: Int, message: String, val data: JsonObject?) : IOException(message)

interface Http {
    suspend fun get(url: String): JsonElement
    suspend fun post(url: String, body: String): JsonElement
    suspend fun bytes(url: String, limit: Int): ByteArray = throw IOException("Not supported")
    suspend fun postText(url: String, body: String): String = throw IOException("Not supported")
}

class UrlHttp : Http {
    override suspend fun get(url: String) = json(request(url, null))
    override suspend fun post(url: String, body: String) = json(request(url, body))
    override suspend fun bytes(url: String, limit: Int) = once(url, null, limit)
    override suspend fun postText(url: String, body: String) = once(url, body, TEXT_SIZE, "text/plain").toString(Charsets.UTF_8)

    private fun json(answer: ByteArray): JsonElement = try {
        Json.parseToJsonElement(answer.toString(Charsets.UTF_8))
    } catch (failure: SerializationException) {
        throw IOException("Unreadable answer", failure)
    }

    private suspend fun request(url: String, body: String?): ByteArray {
        var wait = 600L
        repeat(RETRIES) {
            try {
                return once(url, body)
            } catch (failure: HttpFailure) {
                if (failure.status != 429 && failure.status < 500) throw failure
                failure.retryAfter?.let { seconds ->
                    if (seconds * 1000 > MAX_WAIT) throw failure
                    wait = maxOf(wait, seconds * 1000 + 500)
                }
            }
            delay(wait)
            wait *= 3
        }
        return once(url, body)
    }

    private suspend fun once(url: String, body: String?, limit: Int = MAX_SIZE, type: String = "application/json"): ByteArray = runInterruptible(Dispatchers.IO) {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT
            connection.readTimeout = TIMEOUT
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", if (type == "application/json") type else "*/*")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", type)
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            if (connection.responseCode !in 200..299) throw HttpFailure(connection.responseCode, connection.getHeaderField("Retry-After")?.toLongOrNull())
            connection.inputStream.use { it.readNBytes(limit + 1) }.also { if (it.size > limit) throw IOException("The answer is too long") }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT = 12_000
        const val RETRIES = 2
        const val MAX_WAIT = 12_000L
        const val MAX_SIZE = 20_000_000
        const val TEXT_SIZE = 4_096
    }
}

class SolanaRpc(private val url: String, private val http: Http, private val backup: String? = null, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    @Volatile
    private var resting: Long? = null

    private suspend fun post(body: String): JsonElement {
        val spare = backup ?: return http.post(url, body)
        if (resting?.let { clock() - it < 0 } == true) return http.post(spare, body)
        return try {
            http.post(url, body)
        } catch (failure: IOException) {
            resting = clock() + if ((failure as? HttpFailure)?.status == NOT_READY) LONG_REST else SHORT_REST
            http.post(spare, body)
        }
    }

    suspend fun call(method: String, vararg params: JsonElement): JsonElement {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", method)
            put("params", JsonArray(params.toList()))
        }
        val answer = post(body.toString()) as? JsonObject ?: throw IOException("Unreadable answer")
        val error = answer["error"] as? JsonObject
        if (error != null) throw RpcFailure(error["code"].long?.toInt() ?: 0, error["message"].text ?: "Unknown error", error["data"] as? JsonObject)
        return answer["result"] ?: throw IOException("Unreadable answer")
    }

    suspend fun value(method: String, vararg params: JsonElement): JsonElement = call(method, *params)["value"] ?: JsonNull

    private companion object {
        const val NOT_READY = 424
        const val LONG_REST = 600_000L
        const val SHORT_REST = 60_000L
    }
}

internal fun options(fill: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
    put("commitment", "confirmed")
    fill()
}

internal fun clean(text: String?, limit: Int): String? = text?.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }?.trim()?.take(limit)?.ifEmpty { null }

internal fun text(value: String) = JsonPrimitive(value)
internal fun number(value: Number) = JsonPrimitive(value)
internal operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)?.takeIf { it !is JsonNull }
internal val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray).orEmpty()
internal val JsonElement?.text: String? get() = (this as? JsonPrimitive)?.contentOrNull
internal val JsonElement?.long: Long? get() = text?.toLongOrNull()
internal val JsonElement?.double: Double? get() = text?.toDoubleOrNull()
internal val JsonElement?.bool: Boolean get() = text == "true"
