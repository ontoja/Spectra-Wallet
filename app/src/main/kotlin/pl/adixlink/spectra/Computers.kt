package pl.adixlink.spectra

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import pl.adixlink.spectra.Wire.flag
import pl.adixlink.spectra.Wire.strings
import pl.adixlink.spectra.Wire.text
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.EthereumAddress
import pl.adixlink.spectra.core.EthereumCall
import pl.adixlink.spectra.core.Hex
import pl.adixlink.spectra.core.Kdf
import pl.adixlink.spectra.core.LinkChannel
import pl.adixlink.spectra.core.LinkCode
import pl.adixlink.spectra.core.Sealer
import pl.adixlink.spectra.core.Sites
import pl.adixlink.spectra.core.TypedData
import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest

class Computer(internal val link: LinkChannel, val name: String, val since: Long, val sites: Set<String> = emptySet()) {
    val id: String get() = link.channel

    internal fun with(sites: Set<String>) = Computer(link, name, since, sites)
}

class Ask(val computer: Computer, val id: String, val kind: String, val body: JsonObject) {
    var over by mutableStateOf(false)
        internal set
    internal var claimed = false
}

sealed interface Pairing {
    data object Asking : Pairing
    data object Waiting : Pairing
    class Done(val name: String) : Pairing
    class Failed(val reason: String) : Pairing
}

class Computers(
    context: Context,
    private val relay: Relay,
    private val owner: Session,
    parent: CoroutineScope,
    private val testNetwork: Boolean,
    val approvals: Approvals,
    private val nick: () -> String?,
    private val wallet: () -> JsonObject?,
    private val activity: () -> JsonArray?,
    private val key: suspend () -> ByteArray?,
) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private val file = FileStore(context, "computers-" + MessageDigest.getInstance("SHA-256").digest(owner.address.toByteArray()).take(8).joinToString("") { "%02x".format(it) })
    private val about = "Spectra computers|${owner.address}".toByteArray()
    private var lock: ByteArray? = null
    private val posts = mutableMapOf<String, Post>()
    private var greeting: Pair<LinkChannel, CompletableDeferred<String>>? = null
    private var awake = true

    var list by mutableStateOf<List<Computer>?>(null)
        private set
    var asks by mutableStateOf<List<Ask>>(emptyList())
        private set
    var online by mutableStateOf<Set<String>>(emptySet())
        private set
    var pairing by mutableStateOf<Pairing>(Pairing.Asking)
        private set

    init {
        approvals.claimed = { asks.firstOrNull()?.let(::claim) }
        scope.launch {
            val private = key() ?: return@launch
            val made = withContext(Dispatchers.Default) { Kdf.derive(private, "Spectra computers".toByteArray(), about, 32).also { private.fill(0) } }
            lock = made
            load(made)
            start()
            launch {
                snapshotFlow(activity).filterNotNull().distinctUntilChanged().collectLatest { now ->
                    delay(SETTLES)
                    list.orEmpty().forEach { tell(it, now) }
                }
            }
            snapshotFlow(wallet).filterNotNull().distinctUntilChanged().collectLatest { now ->
                delay(SETTLES)
                list.orEmpty().forEach { share(it, now) }
            }
        }
    }

    fun start() {
        awake = true
        list.orEmpty().forEach { post(it.link).start() }
    }

    fun stop() {
        awake = false
        posts.values.forEach(Post::stop)
    }

    fun close() {
        stop()
        asks.forEach { it.over = true }
        approvals.claimed = {}
        approvals.cancel()
        scope.cancel()
        list.orEmpty().forEach { it.link.wipe() }
        greeting?.first?.wipe()
        lock?.fill(0)
        lock = null
        asks = emptyList()
        list = null
    }

    fun claim(ask: Ask) {
        ask.claimed = true
        save()
    }

    private fun post(link: LinkChannel): Post = posts.getOrPut(link.channel) {
        Post(relay, link.channel, scope, { heard(link, it) }) { here -> online = if (here) online + link.channel else online - link.channel }
    }

    fun ready() {
        pairing = Pairing.Asking
    }

    fun pair(code: LinkCode) {
        if (pairing == Pairing.Waiting) return
        if (list.orEmpty().size >= MOST) {
            pairing = Pairing.Failed("You already have $MOST computers connected. Disconnect one first.")
            return
        }
        pairing = Pairing.Waiting
        scope.launch {
            val link = withContext(Dispatchers.Default) { LinkChannel.join(code) }
            if (link == null || list.orEmpty().any { it.id == link.channel }) {
                pairing = Pairing.Failed("This code doesn’t work. Show a new one on your computer.")
                return@launch
            }
            val met = CompletableDeferred<String>()
            greeting = link to met
            val post = post(link)
            post.start()
            post.send("hello", link.seal(hello()), PAIRING)
            val name = withTimeoutOrNull(PATIENCE) { met.await() }
            greeting = null
            if (name == null) {
                drop(link)
                pairing = Pairing.Failed("Your computer didn’t answer. Check the internet on both, then show a new code.")
                return@launch
            }
            val computer = Computer(link, name, System.currentTimeMillis() / 1000)
            list = list.orEmpty() + computer
            save()
            show(computer)
            pairing = Pairing.Done(name)
        }
    }

    private fun hello(): JsonObject = buildJsonObject {
        put("type", "hello")
        put("device", Build.MODEL.take(40))
        put("network", if (testNetwork) "test" else "main")
        nick()?.let { put("nick", it) }
        putJsonObject("accounts") { Chain.entries.forEach { chain -> owner.on(chain)?.let { put(chain.name.lowercase(), it) } } }
    }

    fun disconnect(computer: Computer) {
        val post = post(computer.link)
        post.send("forget", computer.link.seal(buildJsonObject { put("type", "forget") }), DAY)
        remove(computer.id)
        scope.launch {
            delay(FAREWELL)
            drop(computer.link)
        }
    }

    private fun remove(id: String) {
        asks.filter { it.computer.id == id }.forEach(::withdraw)
        list = list.orEmpty().filter { it.id != id }
        save()
    }

    private fun drop(link: LinkChannel) {
        posts.remove(link.channel)?.stop()
        online = online - link.channel
        link.wipe()
    }

    private fun show(computer: Computer) {
        wallet()?.let { share(computer, it) }
        activity()?.let { tell(computer, it) }
    }

    private fun tell(computer: Computer, list: JsonArray) = say(computer.link, "activity", JsonObject(mapOf("type" to JsonPrimitive("activity"), "list" to list)), DAY, swap = true)

    private fun share(computer: Computer, wallet: JsonObject) {
        val body = JsonObject(mapOf("type" to JsonPrimitive("wallet"), "at" to JsonPrimitive(System.currentTimeMillis() / 1000)) + listOfNotNull(nick()?.let { "nick" to JsonPrimitive(it) }) + wallet)
        say(computer.link, "wallet", body, DAY, swap = true)
    }

    private fun say(link: LinkChannel, id: String, body: JsonObject, life: Int, swap: Boolean = false) {
        if (lock == null) return
        val sealed = link.seal(body)
        save()
        post(link).send(id, sealed, life, swap)
    }

    private fun heard(link: LinkChannel, text: String) {
        if (lock == null) return
        val body = link.open(text) ?: return
        greeting?.takeIf { it.first === link }?.let { (_, met) ->
            if (body.text("type") == "hello") met.complete(clean(body.text("name")) ?: "Your computer")
            return
        }
        val computer = list.orEmpty().firstOrNull { it.id == link.channel } ?: return
        when (body.text("type")) {
            "ask" -> ask(computer, body)
            "cancel" -> asks.firstOrNull { it.computer.id == computer.id && it.id == body.text("id") }?.let(::withdraw)
            "look" -> show(computer)
            "leave" -> body.text("origin")?.let { site -> change(computer) { it - site } }
            "forget" -> {
                remove(computer.id)
                drop(link)
            }
        }
        save()
    }

    private fun ask(computer: Computer, body: JsonObject) {
        val id = body.text("id")?.takeIf { it.length in 1..64 } ?: return
        val ask = Ask(computer, id, body.text("kind").orEmpty(), body)
        val at = (body["at"] as? JsonPrimitive)?.longOrNull ?: 0
        val age = System.currentTimeMillis() / 1000 - at
        when {
            asks.any { it.computer.id == computer.id && it.id == id } -> Unit
            age !in -OLDEST..OLDEST -> answer(ask, Wire.error(EXPIRED, "This request is too old. Try again."))
            asks.size >= MOST_ASKS -> answer(ask, Wire.error(BUSY, "Too many requests are waiting in Spectra."))
            else -> asks = asks + ask
        }
    }

    private fun withdraw(ask: Ask) {
        val shown = asks.firstOrNull() === ask
        ask.over = true
        asks = asks.filter { it !== ask }
        save()
        if (shown) approvals.cancel()
    }

    fun answer(ask: Ask, answer: JsonObject) {
        asks = asks.filter { it !== ask }
        if (ask.over) return
        ask.over = true
        say(ask.computer.link, "a." + ask.id, JsonObject(mapOf("type" to JsonPrimitive("answer"), "id" to JsonPrimitive(ask.id)) + answer), PAIRING)
    }

    private fun change(computer: Computer, work: (Set<String>) -> Set<String>) {
        list = list.orEmpty().map { if (it.id == computer.id) it.with(work(it.sites)) else it }
        save()
    }

    fun show(ask: Ask) {
        try {
            present(ask)
        } catch (refused: Refused) {
            answer(ask, Wire.error(refused.code, refused.message))
        }
    }

    private fun present(ask: Ask) {
        val body = ask.body
        val site = Sites.origin(body.text("origin"))?.takeIf { it == body.text("origin") } ?: throw Refused(Wire.INVALID_CODE, Wire.UNREADABLE)
        val dapp = Dapp.of(body.text("title")?.ifBlank { null }, Uri.parse(site), null, null, verified = true, desk = ask.computer.name)
        val trusted = site in list.orEmpty().firstOrNull { it.id == ask.computer.id }?.sites.orEmpty()
        if (ask.kind == "connect") {
            if (trusted) return answer(ask, accounts(body))
            return take(
                Plea.Connect(
                    dapp,
                    approve = {
                        change(ask.computer) { (it + site).toList().takeLast(MOST_SITES).toSet() }
                        answer(ask, accounts(body))
                    },
                    decline = { answer(ask, Wire.error(Wire.REJECTED_CODE, Wire.REJECTED)) },
                ),
            )
        }
        if (!trusted) throw Refused(Wire.NOT_CONNECTED_CODE, Wire.NOT_CONNECTED)
        when (ask.kind) {
            "solana.sign", "solana.send" -> {
                val payloads = Wire.payloads(body, "transactions", Wire.TRANSACTION_BYTES)
                take(Plea.Sign(dapp, Wire.signer(body, owner.address), payloads, if (ask.kind == "solana.send") Wire.options(body) else null) { answer(ask, Wire.answer(it)) })
            }
            "solana.message" -> take(Plea.Message(dapp, Wire.signer(body, owner.address), Wire.payloads(body, "messages", Wire.MESSAGE_BYTES)) { answer(ask, Wire.answer(it)) })
            "ethereum.send" -> take(Plea.EtherCall(dapp, body.text("from").orEmpty(), call(body), number(body, "gas")?.takeIf { it.bitLength() < 40 }?.toLong()) { reply(ask, it) })
            "ethereum.message" -> take(Plea.EtherMessage(dapp, body.text("from").orEmpty(), raw(body, "message", Wire.MESSAGE_BYTES), { reply(ask, it) }))
            "ethereum.typed" -> {
                val data = body.text("data")?.takeIf { it.length <= TYPED }?.let(TypedData::read) ?: throw Refused(Wire.INVALID_CODE, Wire.UNREADABLE)
                take(Plea.EtherTyped(dapp, body.text("from").orEmpty(), data, { reply(ask, it) }))
            }
            else -> throw Refused(Wire.UNKNOWN_CODE, "Spectra doesn’t support this request.")
        }
    }

    private fun take(plea: Plea) {
        approvals.hold(plea)
        approvals.handle()
    }

    private fun call(body: JsonObject): EthereumCall {
        val to = body.text("to")?.let { given -> Hex.read(given)?.takeIf { it.size == 20 && given.startsWith("0x") }?.let { EthereumAddress.checksum(given) } }
            ?: throw Refused(Wire.INVALID_CODE, "Spectra can’t send a transaction without an address.")
        val data = if (body.text("data").isNullOrEmpty() || body.text("data") == "0x") ByteArray(0) else raw(body, "data", CALL)
        return EthereumCall(to, number(body, "value") ?: BigInteger.ZERO, data)
    }

    private fun raw(body: JsonObject, name: String, most: Int): ByteArray =
        body.text(name)?.takeIf { it.startsWith("0x") }?.let(Hex::read)?.takeIf { it.size <= most } ?: throw Refused(Wire.INVALID_CODE, Wire.UNREADABLE)

    private fun number(body: JsonObject, name: String): BigInteger? {
        val given = body.text(name) ?: return null
        return given.takeIf { it.startsWith("0x") && it.length in 3..66 }?.drop(2)?.toBigIntegerOrNull(16)?.takeIf { it.signum() >= 0 } ?: throw Refused(Wire.INVALID_CODE, Wire.UNREADABLE)
    }

    private fun accounts(body: JsonObject): JsonObject = buildJsonObject {
        val asked = body.strings("chains")
        putJsonObject("accounts") { listOf(Chain.Solana, Chain.Ethereum).filter { it.name.lowercase() in asked }.forEach { chain -> owner.on(chain)?.let { put(chain.name.lowercase(), it) } } }
    }

    private fun reply(ask: Ask, answer: EtherAnswer) = answer(
        ask,
        when (answer) {
            is EtherAnswer.Done -> buildJsonObject { put("result", answer.hex) }
            is EtherAnswer.NotSent -> Wire.error(Wire.NOT_SENT_CODE, answer.reason)
            is EtherAnswer.Invalid -> Wire.error(Wire.INVALID_CODE, answer.reason)
            EtherAnswer.Declined -> Wire.error(Wire.REJECTED_CODE, Wire.REJECTED)
            EtherAnswer.NotAllowed -> Wire.error(Wire.NOT_CONNECTED_CODE, Wire.NOT_CONNECTED)
        },
    )

    private fun clean(name: String?): String? = name?.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }?.trim()?.take(40)?.ifEmpty { null }

    private fun save() {
        val key = lock ?: return
        val body = buildJsonArray {
            list.orEmpty().forEach { computer ->
                add(
                    buildJsonObject {
                        put("name", computer.name)
                        put("since", computer.since)
                        putJsonArray("sites") { computer.sites.forEach { add(it) } }
                        put("link", computer.link.save())
                        putJsonArray("asks") { asks.filter { it.computer.id == computer.id && !it.claimed }.forEach { add(it.body) } }
                    },
                )
            }
        }
        try {
            if (list.orEmpty().isEmpty()) file.delete() else file.write(Sealer(key).seal(body.toString().toByteArray(), about))
        } catch (_: IOException) {
        }
    }

    private fun load(key: ByteArray) {
        val plain = try {
            file.read()?.let { Sealer(key).open(it, about) }
        } catch (_: IOException) {
            null
        }
        val saved = try {
            plain?.let { Json.parseToJsonElement(it.toString(Charsets.UTF_8)) as? JsonArray }.orEmpty().mapNotNull { it as? JsonObject }
        } catch (_: SerializationException) {
            emptyList()
        }
        val found = saved.mapNotNull { fields ->
            val link = (fields["link"] as? JsonObject)?.let(LinkChannel::load) ?: return@mapNotNull null
            Computer(link, fields.text("name") ?: "Your computer", (fields["since"] as? JsonPrimitive)?.longOrNull ?: 0, fields.strings("sites").toSet()) to (fields["asks"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        }
        list = found.map { it.first }
        found.forEach { (computer, waiting) -> waiting.forEach { ask(computer, it) } }
    }

    companion object {
        private const val MOST = 5
        private const val MOST_ASKS = 8
        private const val MOST_SITES = 200
        private const val PAIRING = 300
        private const val DAY = 86_400
        private const val OLDEST = 360L
        private const val PATIENCE = 25_000L
        private const val FAREWELL = 4_000L
        private const val SETTLES = 1_500L
        private const val CALL = 131_072
        private const val TYPED = 131_072
        private const val EXPIRED = -32000
        private const val BUSY = -32005
    }
}
