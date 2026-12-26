package pl.adixlink.spectra.core

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.util.Base64

sealed interface SendResult {
    data object Confirmed : SendResult
    data object Expired : SendResult
    class Unknown(val signature: String) : SendResult
    class Rejected(val reason: String, val feePaid: Boolean) : SendResult
}

class Sender(private val rpc: SolanaRpc, private val jito: SolanaRpc? = null) {
    suspend fun send(compiled: Compiled, privateKey: ByteArray, onSigned: (String) -> Unit = {}): SendResult {
        val latest = rpc.value("getLatestBlockhash", options())
        val blockhash = latest["blockhash"].text ?: throw IOException("Unreadable answer")
        val lastHeight = latest["lastValidBlockHeight"].long ?: throw IOException("Unreadable answer")
        val transaction = Transaction.signed(compiled.message(blockhash), privateKey)
        val signature = Transaction.signature(transaction)
        onSigned(signature)
        var refusals = 0
        var accepted = false
        suspend fun offer(check: Boolean): SendResult? {
            try {
                submit(transaction, check)
                accepted = true
            } catch (failure: RpcFailure) {
                if (jito != null) refusals++
                else if (check && failure.code == PREFLIGHT && failure.data["err"].text !in UNDECIDED) return SendResult.Rejected(explain(failure.data), feePaid = false)
            } catch (failure: HttpFailure) {
                if (jito != null && failure.status in 400..499) refusals++ else accepted = true
            } catch (_: IOException) {
                accepted = true
            }
            return if (!accepted && refusals >= REFUSALS) SendResult.Rejected("Jito didn’t accept the transaction.", feePaid = false) else null
        }
        offer(check = true)?.let { return it }
        var expiredChecks = 0
        repeat(ROUNDS) { round ->
            delay(PAUSE)
            try {
                val status = status(signature, history = false)
                verdict(status)?.let { return it }
                if (status == null) {
                    if ((rpc.call("getBlockHeight", options()).long ?: 0) > lastHeight) {
                        if (++expiredChecks >= EXPIRED_CHECKS) return SendResult.Expired
                    } else if (round % 2 == 1) offer(check = false)?.let { return it }
                }
            } catch (_: IOException) {
            }
        }
        return SendResult.Unknown(signature)
    }

    suspend fun look(signature: String): SendResult? = verdict(status(signature, history = true))

    suspend fun broadcast(transaction: ByteArray, skipPreflight: Boolean, minContextSlot: Int?, commitment: String?): String {
        rpc.call("sendTransaction", text(Base64.getEncoder().encodeToString(transaction)), buildJsonObject {
            put("encoding", "base64")
            put("skipPreflight", skipPreflight)
            put("preflightCommitment", commitment?.takeIf { it in LEVELS } ?: "confirmed")
            if (minContextSlot != null) put("minContextSlot", minContextSlot)
        })
        return Transaction.signature(transaction)
    }

    suspend fun settle(signature: String): SendResult? {
        repeat(ROUNDS / 2) {
            delay(PAUSE)
            try {
                verdict(status(signature, history = false))?.let { return it }
            } catch (_: IOException) {
            }
        }
        return null
    }

    private suspend fun status(signature: String, history: Boolean): JsonElement? =
        rpc.value("getSignatureStatuses", JsonArray(listOf(text(signature))), buildJsonObject { put("searchTransactionHistory", history) }).list.firstOrNull().takeIf { it !is JsonNull }

    private fun verdict(status: JsonElement?): SendResult? {
        val level = status["confirmationStatus"].text
        return when {
            status["err"] != null -> SendResult.Rejected("Solana rejected the transaction.", feePaid = true)
            level == "confirmed" || level == "finalized" -> SendResult.Confirmed
            else -> null
        }
    }

    private suspend fun submit(transaction: ByteArray, check: Boolean) {
        val encoded = text(Base64.getEncoder().encodeToString(transaction))
        if (jito != null) jito.call("sendTransaction", encoded, buildJsonObject { put("encoding", "base64") })
        else rpc.call("sendTransaction", encoded, buildJsonObject {
            put("encoding", "base64")
            put("skipPreflight", !check)
            put("preflightCommitment", "confirmed")
            put("maxRetries", 0)
        })
    }

    private companion object {
        const val PREFLIGHT = -32002
        val UNDECIDED = listOf("AlreadyProcessed", "BlockhashNotFound")
        const val PAUSE = 1_500L
        const val ROUNDS = 80
        const val EXPIRED_CHECKS = 3
        const val REFUSALS = 5
        val LEVELS = setOf("processed", "confirmed", "finalized")
    }
}

internal fun explain(details: JsonObject?): String {
    val log = details["logs"].list.mapNotNull { it.text }.lastOrNull { "Error" in it || "insufficient" in it }?.substringAfter("Program log: ")
    val error = details["err"]
    if (error.text == "InvalidAccountForFee") return "This wallet is controlled by another program, so it can’t pay for transactions."
    return log?.take(140) ?: error.text?.take(140) ?: error?.toString()?.take(140) ?: "No reason was given."
}
