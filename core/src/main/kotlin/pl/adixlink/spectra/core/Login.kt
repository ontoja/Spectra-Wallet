package pl.adixlink.spectra.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.time.Instant
import java.time.format.DateTimeParseException

class LoginLink internal constructor(internal val origin: String, val host: String, internal val id: String) {
    val url: String get() = "$origin/login/$id"
    internal val api: String get() = "$origin/api/login/$id"
    val nearby: Boolean get() = PayLink(origin, host, "").nearby
}

class LoginPayout(val chain: Chain, val address: String)

class LoginRequest(val link: LoginLink, val code: String, val millisLeft: Long, private val asksFor: List<Chain>, private val nonce: String, private val issued: String, private val expires: String) {
    fun payouts(owned: (Chain) -> String?): List<LoginPayout> = asksFor.mapNotNull { chain -> owned(chain)?.let { LoginPayout(chain, it) } }

    fun message(address: String, payouts: List<LoginPayout> = emptyList()): String = (listOf(
        "${link.host} wants you to sign in with your Solana account:",
        address,
        "",
        "Sign in to Spectra Pay. This does not move any money.",
        "",
        "URI: ${link.origin}",
        "Version: 1",
        "Nonce: $nonce",
        "Issued At: $issued",
        "Expiration Time: $expires",
    ) + if (payouts.isEmpty()) emptyList() else listOf("Payout addresses:") + payouts.map { "- ${it.chain.name}: ${it.address}" }).joinToString("\n")
}

enum class LoginRefusal { UnknownPage, OtherNetwork, NeedsUpdate, Ended, Suspicious }

class LoginRefused(val refusal: LoginRefusal) : Exception(refusal.name)

class Logins(private val http: Http, private val test: Boolean, private val hosts: Set<String>) {
    fun link(text: String): LoginLink? {
        val uri = try {
            URI(text.trim())
        } catch (_: URISyntaxException) {
            return null
        }
        val scheme = uri.scheme?.lowercase()
        val id = PATH.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1)
        if (scheme != "https" && scheme != "http" || id == null) return null
        val name = uri.host?.lowercase()
        if (name == null || uri.rawUserInfo != null) throw LoginRefused(LoginRefusal.UnknownPage)
        val host = if (uri.port == -1) name else "$name:${uri.port}"
        if (if (scheme == "https") host !in hosts else !test) throw LoginRefused(LoginRefusal.UnknownPage)
        return LoginLink("$scheme://$host", host, id)
    }

    suspend fun open(link: LoginLink): LoginRequest = ended { read(link, http.get(link.api)) }

    suspend fun approve(request: LoginRequest, address: String, privateKey: ByteArray, payouts: List<LoginPayout> = emptyList()) {
        val signature = Base58.encode(Transaction.sign(request.message(address, payouts).toByteArray(), privateKey))
        val answer = ended {
            http.post(request.link.api, buildJsonObject {
                put("address", address)
                put("signature", signature)
                if (payouts.isNotEmpty()) putJsonObject("addresses") { payouts.forEach { put(it.chain.name.lowercase(), it.address) } }
            }.toString())
        }
        if (!answer["ok"].bool) throw IOException("Unreadable answer")
    }

    private suspend fun <T> ended(call: suspend () -> T): T = try {
        call()
    } catch (failure: HttpFailure) {
        if (failure.status == 404 || failure.status == 409) throw LoginRefused(LoginRefusal.Ended)
        throw failure
    }

    private fun read(link: LoginLink, json: JsonElement): LoginRequest {
        if (json["object"].text != "login_request") throw IOException("Unreadable answer")
        if (json["version"].long != 1L) throw LoginRefused(LoginRefusal.NeedsUpdate)
        if (json["mode"].text != if (test) "test" else "live") throw LoginRefused(LoginRefusal.OtherNetwork)
        val code = json["code"].text?.takeIf(CODE::matches)
        val nonce = json["nonce"].text?.takeIf(NONCE::matches)
        val issued = json["issued_at"].text?.takeIf(TIME::matches)
        val expires = json["expires_at"].text?.takeIf(TIME::matches)
        if (json["id"].text != link.id || json["origin"].text != link.origin || code == null || nonce == null || issued == null || expires == null) throw LoginRefused(LoginRefusal.Suspicious)
        val left = try {
            Instant.parse(expires).toEpochMilli() - Instant.parse(json["server_time"].text.orEmpty()).toEpochMilli()
        } catch (failure: DateTimeParseException) {
            throw IOException("Unreadable answer", failure)
        }
        val asked = json["asks_for"].list.map { it.text }
        return LoginRequest(link, code, left, PAYOUTS.filter { it.name.lowercase() in asked }, nonce, issued, expires)
    }

    private companion object {
        val PAYOUTS = listOf(Chain.Bitcoin, Chain.Litecoin, Chain.Ethereum)
        val PATH = Regex("/login/(lgn_[0-9A-Za-z]{24})")
        val CODE = Regex("[0-9]{2}")
        val NONCE = Regex("[0-9A-Za-z]{16,64}")
        val TIME = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\\.[0-9]{3}Z")
    }
}
