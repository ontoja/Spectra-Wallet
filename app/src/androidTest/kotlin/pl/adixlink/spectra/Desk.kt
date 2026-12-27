package pl.adixlink.spectra

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.bouncycastle.math.ec.rfc7748.X25519
import org.junit.Assert.assertEquals
import pl.adixlink.spectra.core.Kdf
import pl.adixlink.spectra.core.Sealer
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class Desk(network: String = "test") : Relay {
    private val name = "Spectra Link v1".toByteArray()
    private val private = ByteArray(32).also(SecureRandom()::nextBytes)
    private val public = ByteArray(32).also { X25519.scalarMultBase(private, 0, it, 0) }
    private val secret = ByteArray(32).also(SecureRandom()::nextBytes)
    private val channel = web(Kdf.derive(secret, name, "channel".toByteArray(), 32))
    val code = "spectra-computer:1:$network:${web(public)}:${web(secret)}"
    val answers = LinkedBlockingQueue<JsonObject>()
    @Volatile var wallet: JsonObject? = null
    @Volatile var activity: JsonObject? = null
    @Volatile var lines = 0
    private lateinit var send: ByteArray
    private lateinit var take: ByteArray
    private var sent = 0L
    private var mail = 0L
    private val kept = mutableListOf<String>()
    @Volatile private var heard: ((String) -> Unit)? = null

    private fun web(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    private fun raw(text: String) = Base64.getUrlDecoder().decode(text)

    override fun open(channel: String, heard: (String) -> Unit, lost: () -> Unit): Line {
        assertEquals(this.channel, channel)
        lines++
        this.heard = heard
        heard("""{"peer":true}""")
        synchronized(kept) { kept.forEach(heard) }
        return object : Line {
            override fun say(text: String): Boolean {
                val frame = Json.parseToJsonElement(text).jsonObject
                frame["got"]?.let { got -> synchronized(kept) { kept.removeAll { "\"mail\":${got.jsonPrimitive.content}," in it } } }
                val body = frame["put"]?.jsonPrimitive?.content ?: return true
                heard("""{"kept":"${frame.getValue("id").jsonPrimitive.content}"}""")
                receive(Json.parseToJsonElement(body).jsonObject)
                return true
            }

            override fun close() {
                if (this@Desk.heard === heard) this@Desk.heard = null
            }
        }
    }

    private fun receive(envelope: JsonObject) {
        val number = envelope.getValue("n").jsonPrimitive.long
        envelope["key"]?.let {
            val phone = raw(it.jsonPrimitive.content)
            val shared = ByteArray(32).also { out -> X25519.calculateAgreement(private, 0, phone, 0, out, 0) }
            val keys = Kdf.derive(shared, secret, name + public + phone, 64)
            send = keys.copyOf(32)
            take = keys.copyOfRange(32, 64)
        }
        val body = Json.parseToJsonElement(Sealer(take).open(raw(envelope.getValue("box").jsonPrimitive.content), "Spectra Link v1|$channel|phone|$number".toByteArray())!!.decodeToString()).jsonObject
        when (body.getValue("type").jsonPrimitive.content) {
            "hello" -> tell(buildJsonObject { put("type", "hello"); put("name", "Safari on MacBook Air") })
            "wallet" -> wallet = body
            "activity" -> activity = body
            else -> answers += body
        }
    }

    fun tell(body: JsonObject) {
        sent++
        val box = web(Sealer(send).seal(body.toString().toByteArray(), "Spectra Link v1|$channel|desk|$sent".toByteArray()))
        deliver("""{"n":$sent,"box":"$box"}""")
    }

    var last = ""
    fun deliver(envelope: String) {
        last = envelope
        mail++
        val frame = buildJsonObject { put("mail", mail); put("body", envelope) }.toString()
        synchronized(kept) { kept += frame }
        heard?.invoke(frame)
    }

    fun ask(id: String, kind: String, origin: String? = "https://app.example.com", at: Long = System.currentTimeMillis() / 1000, more: JsonObjectBuilder.() -> Unit = {}) = tell(
        buildJsonObject {
            put("type", "ask")
            put("id", id)
            put("kind", kind)
            put("at", at)
            origin?.let { put("origin", it) }
            put("title", "Example Swap")
            more()
        },
    )

    private fun fresh() = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    private var finger = fresh()

    fun touch(id: String, kind: String, origin: String? = "https://app.example.com", at: Long = System.currentTimeMillis() / 1000, forged: Boolean = false, more: JsonObjectBuilder.() -> Unit = {}) {
        val ask = buildJsonObject {
            put("type", "ask")
            put("id", id)
            put("kind", kind)
            put("at", at)
            origin?.let { put("origin", it) }
            put("title", "Example Swap")
            more()
        }.toString()
        val proof = Signature.getInstance("SHA256withECDSA").run {
            initSign((if (forged) fresh() else finger).private)
            update("Spectra Touch v1|$channel|$ask".toByteArray())
            sign()
        }
        tell(buildJsonObject { put("type", "touch"); put("ask", ask); put("proof", web(proof)) })
    }

    fun guard(id: String, mode: String, limit: Int = 50, forged: Boolean = false) {
        finger = fresh()
        touch(id, "guard", null, forged = forged) {
            put("mode", mode)
            put("limit", "$limit")
            put("way", "touch")
            put("key", web(finger.public.encoded.takeLast(65).toByteArray()))
        }
    }

    fun answer(id: String): JsonObject {
        while (true) {
            val got = answers.poll(20, TimeUnit.SECONDS) ?: throw AssertionError("No answer to $id")
            if (got["id"]?.jsonPrimitive?.content == id) return got
        }
    }
}
