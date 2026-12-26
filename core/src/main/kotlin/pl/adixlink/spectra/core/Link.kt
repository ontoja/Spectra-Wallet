package pl.adixlink.spectra.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.math.ec.rfc7748.X25519
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object Web64 {
    fun of(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun read(text: String?): ByteArray? = try {
        text?.takeIf { '=' !in it }?.let { Base64.getUrlDecoder().decode(it) }?.takeIf { of(it) == text }
    } catch (_: IllegalArgumentException) {
        null
    }
}

object Kdf {
    fun derive(secret: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray = ByteArray(size).also {
        HKDFBytesGenerator(SHA256Digest()).run {
            init(HKDFParameters(secret, salt, info))
            generateBytes(it, 0, size)
        }
    }
}

class Sealer(private val key: ByteArray, private val random: SecureRandom = SecureRandom()) {
    fun seal(plain: ByteArray, about: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        return nonce + cipher(Cipher.ENCRYPT_MODE, nonce, about).doFinal(plain)
    }

    fun open(sealed: ByteArray, about: ByteArray): ByteArray? {
        if (sealed.size < NONCE + TAG) return null
        return try {
            cipher(Cipher.DECRYPT_MODE, sealed.copyOf(NONCE), about).doFinal(sealed, NONCE, sealed.size - NONCE)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    private fun cipher(mode: Int, nonce: ByteArray, about: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
        updateAAD(about)
    }

    private companion object {
        const val NONCE = 12
        const val TAG = 16
    }
}

sealed interface LinkScan {
    class Valid(val code: LinkCode) : LinkScan
    class OtherNetwork(val test: Boolean) : LinkScan
    data object NeedsUpdate : LinkScan
}

class LinkCode internal constructor(internal val deskKey: ByteArray, internal val secret: ByteArray) {
    val channel: String get() = Web64.of(Kdf.derive(secret, LinkChannel.NAME, "channel".toByteArray(), 32))

    companion object {
        private const val PREFIX = "spectra-computer:"

        fun read(text: String, test: Boolean): LinkScan? {
            val given = text.trim()
            if (!given.startsWith(PREFIX)) return null
            val parts = given.removePrefix(PREFIX).split(':')
            if (parts.firstOrNull() != "1") return LinkScan.NeedsUpdate
            if (parts.size != 4) return null
            val network = when (parts[1]) {
                "test" -> true
                "main" -> false
                else -> return null
            }
            val key = Web64.read(parts[2])?.takeIf { it.size == 32 } ?: return null
            val secret = Web64.read(parts[3])?.takeIf { it.size == 32 } ?: return null
            return if (network == test) LinkScan.Valid(LinkCode(key, secret)) else LinkScan.OtherNetwork(network)
        }
    }
}

class LinkChannel private constructor(
    val channel: String,
    private val sendKey: ByteArray,
    private val takeKey: ByteArray,
    private val phoneKey: String?,
    sent: Long,
    taken: Long,
) {
    var sent = sent
        private set
    var taken = taken
        private set

    fun seal(body: JsonObject): String {
        sent++
        val box = Sealer(sendKey).seal(body.toString().toByteArray(), about("phone", sent))
        return buildJsonObject {
            put("n", sent)
            put("box", Web64.of(box))
            if (sent == 1L && phoneKey != null) put("key", phoneKey)
        }.toString()
    }

    fun open(text: String): JsonObject? {
        val envelope = parse(text) ?: return null
        val number = (envelope["n"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it > taken } ?: return null
        val box = Web64.read((envelope["box"] as? JsonPrimitive)?.contentOrNull) ?: return null
        val plain = Sealer(takeKey).open(box, about("desk", number)) ?: return null
        val body = parse(plain.toString(Charsets.UTF_8)) ?: return null
        taken = number
        return body
    }

    fun save(): JsonObject = buildJsonObject {
        put("channel", channel)
        put("send", Web64.of(sendKey))
        put("take", Web64.of(takeKey))
        put("sent", sent)
        put("taken", taken)
    }

    fun wipe() {
        sendKey.fill(0)
        takeKey.fill(0)
    }

    private fun about(side: String, number: Long) = "Spectra Link v1|$channel|$side|$number".toByteArray()

    companion object {
        internal val NAME = "Spectra Link v1".toByteArray()

        fun join(code: LinkCode, random: SecureRandom = SecureRandom()): LinkChannel? {
            val secret = ByteArray(32).also(random::nextBytes)
            val mine = ByteArray(32).also { X25519.scalarMultBase(secret, 0, it, 0) }
            val shared = ByteArray(32)
            try {
                if (!X25519.calculateAgreement(secret, 0, code.deskKey, 0, shared, 0)) return null
                val keys = Kdf.derive(shared, code.secret, NAME + code.deskKey + mine, 64)
                return LinkChannel(code.channel, keys.copyOfRange(32, 64), keys.copyOf(32), Web64.of(mine), 0, 0).also { keys.fill(0) }
            } finally {
                secret.fill(0)
                shared.fill(0)
            }
        }

        fun load(saved: JsonObject): LinkChannel? {
            fun key(name: String) = Web64.read((saved[name] as? JsonPrimitive)?.contentOrNull)?.takeIf { it.size == 32 }
            fun count(name: String) = (saved[name] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 }
            val channel = (saved["channel"] as? JsonPrimitive)?.contentOrNull?.takeIf { Web64.read(it)?.size == 32 } ?: return null
            return LinkChannel(channel, key("send") ?: return null, key("take") ?: return null, null, count("sent") ?: return null, count("taken") ?: return null)
        }

        private fun parse(text: String): JsonObject? = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
