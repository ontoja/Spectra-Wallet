package pl.adixlink.spectra

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

internal class Refused(val code: Int, override val message: String) : Exception(message)

internal object Wire {
    const val MAX_PAYLOADS = 10
    const val TRANSACTION_BYTES = 1_232
    const val MESSAGE_BYTES = 16_384
    const val REJECTED = "User rejected the request."
    const val NOT_CONNECTED = "This site isn’t connected to Spectra."
    const val UNREADABLE = "Spectra can’t read this request."
    const val REJECTED_CODE = 4001
    const val NOT_CONNECTED_CODE = 4100
    const val CHAIN_CODE = 4901
    const val LOCKED_CODE = 4900
    const val INVALID_CODE = -32602
    const val UNKNOWN_CODE = -32601
    const val NOT_SENT_CODE = -32603

    fun JsonObject?.text(key: String): String? = (this?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun JsonObject?.flag(key: String): Boolean = (this?.get(key) as? JsonPrimitive)?.booleanOrNull == true

    fun JsonObject.strings(key: String): List<String> = (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content }

    fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun decode(text: String, limit: Int): ByteArray? = try {
        Base64.getDecoder().decode(text).takeIf { it.isNotEmpty() && it.size <= limit }
    } catch (_: IllegalArgumentException) {
        null
    }

    fun payloads(body: JsonObject, key: String, limit: Int): List<ByteArray> {
        val accounts = body.strings("accounts")
        val payloads = body.strings(key).map { decode(it, limit) ?: throw Refused(INVALID_CODE, UNREADABLE) }
        if (payloads.isEmpty() || payloads.size > MAX_PAYLOADS || payloads.size != accounts.size) throw Refused(INVALID_CODE, UNREADABLE)
        return payloads
    }

    fun options(body: JsonObject): SendOptions = (body["options"] as? JsonObject)?.let { given ->
        SendOptions(given.flag("skipPreflight"), (given["minContextSlot"] as? JsonPrimitive)?.intOrNull, given.text("commitment"), given.flag("serial"))
    } ?: SendOptions(skipPreflight = false, minContextSlot = null, commitment = null, waitBetween = false)

    fun signer(body: JsonObject, owner: String): List<String> = if (body.strings("accounts").distinct() == listOf(owner)) listOf(owner) else emptyList()

    fun answer(answer: SignAnswer): JsonObject = when (answer) {
        is SignAnswer.Signed -> buildJsonObject { put("signed", buildJsonArray { answer.payloads.forEach { add(encode(it)) } }) }
        is SignAnswer.Sent -> buildJsonObject { put("signatures", buildJsonArray { answer.signatures.forEach { add(encode(it)) } }) }
        is SignAnswer.NotSent -> error(NOT_SENT_CODE, "Solana didn’t accept the transaction.")
        is SignAnswer.Invalid -> error(INVALID_CODE, UNREADABLE)
        SignAnswer.Declined -> error(REJECTED_CODE, REJECTED)
        SignAnswer.NotAllowed -> error(NOT_CONNECTED_CODE, NOT_CONNECTED)
    }

    fun error(code: Int, message: String): JsonObject = buildJsonObject { error(code, message) }

    private fun JsonObjectBuilder.error(code: Int, message: String) = putJsonObject("error") {
        put("code", code)
        put("message", message)
    }
}
