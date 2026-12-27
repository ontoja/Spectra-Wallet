package pl.adixlink.spectra.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.bouncycastle.asn1.sec.SECNamedCurves
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

enum class GuardMode {
    Phone, Touch, Both;

    val id: String get() = name.lowercase()

    companion object {
        fun of(id: String?): GuardMode? = entries.firstOrNull { it.id == id }
    }
}

object TouchProof {
    private const val NAME = "Spectra Touch v1"
    private val HEAD = Hex.read("0x3059301306072a8648ce3d020106082a8648ce3d030107034200")!!
    private val CURVE = SECNamedCurves.getByName("secp256r1").curve

    fun key(text: String?): PublicKey? {
        val point = Web64.read(text)?.takeIf { it.size == 65 && it[0] == 4.toByte() } ?: return null
        return try {
            CURVE.decodePoint(point)
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(HEAD + point))
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun ask(text: String?): JsonObject? = try {
        text?.let { Json.parseToJsonElement(it) as? JsonObject }
    } catch (_: SerializationException) {
        null
    }

    fun holds(channel: String, ask: String, proof: String?, key: String?): Boolean {
        val signer = key(key) ?: return false
        val signature = Web64.read(proof) ?: return false
        return try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(signer)
                update("$NAME|$channel|$ask".toByteArray())
                verify(signature)
            }
        } catch (_: GeneralSecurityException) {
            false
        }
    }
}

class Spent(val at: Long, val usd: Double)

object DayLimit {
    const val USUAL = 50
    const val DAY = 86_400L
    val CHOICES = listOf(20, 50, 100, 250)

    fun recent(spent: List<Spent>, now: Long): List<Spent> = spent.filter { now - it.at < DAY }

    fun left(limit: Int, spent: List<Spent>, now: Long): Double = (limit - recent(spent, now).sumOf { it.usd }).coerceAtLeast(0.0)

    fun allows(limit: Int, spent: List<Spent>, usd: Double, now: Long): Boolean = usd.isFinite() && usd > 0 && usd <= left(limit, spent, now)
}
