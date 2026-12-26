package pl.adixlink.spectra.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit

enum class NameRefusal { NotFound, Retired, Busy, Broken, UnknownWallet, OtherOwner, Older, Taken, TooMany, WrongTime }

class NameRefused(val refusal: NameRefusal) : Exception(refusal.name)

class KnownName(val owner: String, val serial: Long)

class NameQuery(val nick: String, val wallet: String?)

class NameRecord(
    val nick: String,
    val wallet: String,
    val network: String,
    val owner: String,
    val addresses: Map<String, String>,
    val serial: Long,
    val updated: String,
    val signature: String = "",
) {
    fun on(chain: Chain): String? = addresses[chain.name.lowercase()]

    fun message(): String = (
        listOf(Names.HEADER, "name: $nick@$wallet", "network: $network", "owner: $owner") +
            addresses.toSortedMap().map { (chain, address) -> "address $chain: $address" } +
            listOf("serial: $serial", "updated: $updated")
        ).joinToString("\n")

    fun signed(privateKey: ByteArray) =
        NameRecord(nick, wallet, network, owner, addresses, serial, updated, Base58.encode(Transaction.sign(message().toByteArray(), privateKey)))

    fun json(): JsonObject = buildJsonObject {
        put("version", 1)
        put("nick", nick)
        put("wallet", wallet)
        put("network", network)
        put("owner", owner)
        putJsonObject("addresses") { addresses.toSortedMap().forEach { (chain, address) -> put(chain, address) } }
        put("serial", serial)
        put("updated", updated)
        put("signature", signature)
    }
}

class OwnName(val record: NameRecord?, val serial: Long, val left: Int, val names: List<String> = emptyList())

class Names(private val http: Http, test: Boolean, private val servers: Map<String, String>, private val own: String = OWN, private val clock: () -> Instant = Instant::now) {
    private val network = if (test) "testnet" else "mainnet"

    val ready: Boolean get() = own in servers

    fun title(nick: String, wallet: String): String = if (wallet == own) "@$nick" else "$nick@$wallet"

    fun foreign(wallet: String): Boolean = wallet != own

    fun read(text: String): NameQuery? {
        val parts = text.trim().removePrefix("@").lowercase().split('@')
        if (parts.size > 2 || !NICK.matches(parts[0]) || parts.size == 2 && !WALLET.matches(parts[1])) return null
        return NameQuery(parts[0], parts.getOrNull(1))
    }

    suspend fun find(query: NameQuery, known: (nick: String, wallet: String) -> KnownName? = { _, _ -> null }): NameRecord {
        val wallet = query.wallet ?: own
        val server = servers[wallet] ?: throw NameRefused(NameRefusal.UnknownWallet)
        val answer = refusing { http.bytes("$server/v1/names/${query.nick}?network=$network", LIMIT) }
        val json = try {
            Json.parseToJsonElement(answer.toString(Charsets.UTF_8))
        } catch (_: SerializationException) {
            throw NameRefused(NameRefusal.Broken)
        }
        val record = check(json, query.nick, wallet, network)
        val before = known(query.nick, wallet) ?: return record
        if (before.owner != record.owner) throw NameRefused(NameRefusal.OtherOwner)
        if (record.serial < before.serial) throw NameRefused(NameRefusal.Older)
        return record
    }

    suspend fun mine(owner: String, privateKey: ByteArray): OwnName {
        val answer = order("mine", owner, 0, privateKey)
        val serial = answer["serial"].long ?: throw NameRefused(NameRefusal.Broken)
        val shown = answer["record"]
        val record = shown?.let { check(it, it["nick"].text.orEmpty(), own, network) }
        if (record != null && record.owner != owner) throw NameRefused(NameRefusal.Broken)
        return OwnName(record, serial, answer["left"].long?.toInt() ?: 0, answer["names"].list.mapNotNull { it.text })
    }

    suspend fun claim(nick: String, owner: String, addresses: Map<Chain, String>, privateKey: ByteArray): OwnName {
        val before = mine(owner, privateKey)
        val all = addresses.map { (chain, address) -> chain.name.lowercase() to address }.toMap()
        val record = NameRecord(nick, own, network, owner, all, before.serial + 1, now()).signed(privateKey)
        try {
            refusing { http.post("${server()}/v1/names/$nick", record.json().toString()) }
        } catch (refused: NameRefused) {
            if (refused.refusal != NameRefusal.Older) throw refused
        }
        val after = mine(owner, privateKey)
        if (after.record?.nick != nick || after.record.message() != record.message()) throw NameRefused(NameRefusal.Broken)
        return after
    }

    suspend fun remove(owner: String, privateKey: ByteArray): OwnName {
        val before = mine(owner, privateKey)
        if (before.record != null) order("remove", owner, before.serial + 1, privateKey)
        return OwnName(null, before.serial + 1, before.left, before.names)
    }

    private suspend fun order(action: String, owner: String, serial: Long, privateKey: ByteArray): JsonElement {
        val updated = now()
        val message = listOf(HEADER, "action: $action", "network: $network", "owner: $owner", "serial: $serial", "updated: $updated").joinToString("\n")
        val body = buildJsonObject {
            put("network", network)
            put("owner", owner)
            put("serial", serial)
            put("updated", updated)
            put("signature", Base58.encode(Transaction.sign(message.toByteArray(), privateKey)))
        }
        return refusing { http.post("${server()}/v1/$action", body.toString()) }
    }

    private fun server(): String = servers[own] ?: throw NameRefused(NameRefusal.UnknownWallet)

    private fun now(): String = clock().truncatedTo(ChronoUnit.SECONDS).toString()

    private suspend fun <T> refusing(work: suspend () -> T): T = try {
        work()
    } catch (failure: HttpFailure) {
        throw when (failure.status) {
            400 -> NameRefused(NameRefusal.Broken)
            403 -> NameRefused(NameRefusal.TooMany)
            404 -> NameRefused(NameRefusal.NotFound)
            409 -> NameRefused(NameRefusal.Taken)
            410 -> NameRefused(NameRefusal.Retired)
            412 -> NameRefused(NameRefusal.Older)
            422 -> NameRefused(NameRefusal.WrongTime)
            429 -> NameRefused(NameRefusal.Busy)
            else -> failure
        }
    }

    companion object {
        const val OWN = "spectra"
        const val HEADER = "Wallet Names v1"
        private const val LIMIT = 8_192
        private const val MAX_ADDRESSES = 20
        private const val SIGNATURE = 64
        private val NICK = Regex("[a-z][a-z0-9_]{2,19}")
        private val WALLET = Regex("[a-z][a-z0-9-]{1,19}")
        private val ADDRESS = Regex("[A-Za-z0-9]{20,100}")
        private val TIME = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z")

        fun allowed(nick: String): Boolean = NICK.matches(nick)

        fun servers(text: String, test: Boolean): Map<String, String> = text.split(',').mapNotNull { entry ->
            val wallet = entry.substringBefore('=').trim()
            val server = entry.substringAfter('=', "").trim().removeSuffix("/")
            (wallet to server).takeIf { WALLET.matches(wallet) && (server.startsWith("https://") || test && server.startsWith("http://")) }
        }.toMap()

        internal fun check(json: JsonElement, nick: String, wallet: String, network: String): NameRecord {
            val broken = NameRefused(NameRefusal.Broken)
            val addresses = (json["addresses"] as? JsonObject)?.mapValues { it.value.text.orEmpty() } ?: throw broken
            val serial = json["serial"].long
            val owner = json["owner"].text.orEmpty()
            val updated = json["updated"].text.orEmpty()
            val signature = json["signature"].text.orEmpty()
            if (json["version"].long != 1L || !NICK.matches(nick) || json["nick"].text != nick || json["wallet"].text != wallet || json["network"].text != network) throw broken
            if (serial == null || serial < 1 || !TIME.matches(updated)) throw broken
            if (addresses.size !in 1..MAX_ADDRESSES || !addresses.all { (chain, address) -> WALLET.matches(chain) && ADDRESS.matches(address) }) throw broken
            val record = NameRecord(nick, wallet, network, owner, addresses, serial, updated, signature)
            if (!proven(owner, signature, record.message())) throw broken
            return record
        }

        private fun proven(owner: String, signature: String, message: String): Boolean {
            val key = Base58.decode(owner)?.takeIf { it.size == Address.LENGTH } ?: return false
            val proof = Base58.decode(signature)?.takeIf { it.size == SIGNATURE } ?: return false
            val text = message.toByteArray()
            return try {
                Ed25519Signer().run {
                    init(false, Ed25519PublicKeyParameters(key, 0))
                    update(text, 0, text.size)
                    verifySignature(proof)
                }
            } catch (_: IllegalArgumentException) {
                false
            }
        }
    }
}

fun NameRefusal.explain(name: String): String = when (this) {
    NameRefusal.NotFound -> "Nobody has the nick $name."
    NameRefusal.Retired -> "$name isn’t in use anymore. Ask for the new nick."
    NameRefusal.Busy -> "Too many tries. Wait a minute."
    NameRefusal.Broken -> "Spectra couldn’t confirm who owns $name, so you can’t send to it."
    NameRefusal.UnknownWallet -> "Spectra doesn’t know the wallet in $name."
    NameRefusal.OtherOwner -> "$name now belongs to another wallet."
    NameRefusal.Older -> "Spectra got old details for $name. Try again later."
    NameRefusal.Taken -> "$name is taken."
    NameRefusal.TooMany -> "You already used five nicks. Go back to one of them."
    NameRefusal.WrongTime -> "Your phone’s clock is off. Set the right time and try again."
}
