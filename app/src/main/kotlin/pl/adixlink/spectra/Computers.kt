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
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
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
import pl.adixlink.spectra.core.DayLimit
import pl.adixlink.spectra.core.GuardMode
import pl.adixlink.spectra.core.Hex
import pl.adixlink.spectra.core.Kdf
import pl.adixlink.spectra.core.LinkChannel
import pl.adixlink.spectra.core.LinkCode
import pl.adixlink.spectra.core.Sealer
import pl.adixlink.spectra.core.Sites
import pl.adixlink.spectra.core.Spent
import pl.adixlink.spectra.core.TouchProof
import pl.adixlink.spectra.core.TypedData
import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest

class Guard(val mode: GuardMode = GuardMode.Phone, val limit: Int = DayLimit.USUAL, val finger: Boolean = true, internal val key: String? = null)

class Computer(
    internal val link: LinkChannel,
    val name: String,
    val since: Long,
    val sites: Set<String> = emptySet(),
    val guard: Guard = Guard(),
    internal val spent: List<Spent> = emptyList(),
    internal val used: Map<String, Long> = emptyMap(),
) {
    val id: String get() = link.channel
    val left: Double get() = DayLimit.left(guard.limit, spent, System.currentTimeMillis() / 1000)

    internal fun with(sites: Set<String> = this.sites, guard: Guard = this.guard, spent: List<Spent> = this.spent, used: Map<String, Long> = this.used) = Computer(link, name, since, sites, guard, spent, used)
}

class Ask(val computer: Computer, val id: String, val kind: String, val body: JsonObject, val proven: Boolean = false) {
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

    fun askHere(computer: Computer) {
        change(computer) { it.with(guard = Guard(limit = it.guard.limit)) }
        current(computer)?.let(::show)
    }

    fun leave(computer: Computer, site: String) {
        change(computer) { it.with(sites = it.sites - site) }
        say(computer.link, "l.$site".take(64), buildJsonObject { put("type", "leave"); put("origin", site) }, DAY)
    }

    fun alone(ask: Ask): Boolean = ask.proven && ask.kind in ALONE && current(ask.computer)?.guard?.mode == GuardMode.Touch

    private fun joins(ask: Ask) = ask.kind == "connect" && alone(ask)

    fun spend(ask: Ask, usd: Double): Boolean {
        val computer = current(ask.computer) ?: return false
        val now = System.currentTimeMillis() / 1000
        if (ask.over || !alone(ask) || !DayLimit.allows(computer.guard.limit, computer.spent, usd, now)) return false
        change(computer) { it.with(spent = DayLimit.recent(it.spent, now) + Spent(now, usd)) }
        current(computer)?.let(::show)
        return true
    }

    private fun current(computer: Computer): Computer? = list.orEmpty().firstOrNull { it.id == computer.id }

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
        val body = JsonObject(mapOf("type" to JsonPrimitive("wallet"), "at" to JsonPrimitive(System.currentTimeMillis() / 1000)) + listOfNotNull(nick()?.let { "nick" to JsonPrimitive(it) }) + ("guard" to guard(computer)) + wallet)
        say(computer.link, "wallet", body, DAY, swap = true)
    }

    private fun guard(computer: Computer) = buildJsonObject {
        put("mode", computer.guard.mode.id)
        put("limit", computer.guard.limit)
        put("left", computer.left)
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
            "touch" -> touched(computer, body)
            "cancel" -> asks.firstOrNull { it.computer.id == computer.id && it.id == body.text("id") }?.let(::withdraw)
            "look" -> show(computer)
            "leave" -> body.text("origin")?.let { site -> change(computer) { it.with(sites = it.sites - site) } }
            "forget" -> {
                remove(computer.id)
                drop(link)
            }
        }
        save()
    }

    private fun touched(computer: Computer, letter: JsonObject) {
        val text = letter.text("ask") ?: return
        val body = TouchProof.ask(text) ?: return
        val key = if (body.text("kind") == GUARD) body.text("key") else computer.guard.key
        val proven = TouchProof.holds(computer.id, text, letter.text("proof"), key)
        val id = body.text("id")
        if (proven && id != null) {
            val now = System.currentTimeMillis() / 1000
            if (id in computer.used) return
            change(computer) { it.with(used = it.used.filterValues { at -> now - at < DAY + OLDEST } + (id to now)) }
        }
        ask(computer, body, proven)
    }

    private fun ask(computer: Computer, body: JsonObject, proven: Boolean = false) {
        val id = body.text("id")?.takeIf { it.length in 1..64 } ?: return
        val ask = Ask(computer, id, body.text("kind").orEmpty(), body, proven)
        val at = (body["at"] as? JsonPrimitive)?.longOrNull ?: 0
        val age = System.currentTimeMillis() / 1000 - at
        when {
            asks.any { it.computer.id == computer.id && it.id == id } -> Unit
            age !in -OLDEST..(if (joins(ask)) DAY.toLong() else OLDEST) -> answer(ask, Wire.error(EXPIRED, "This request is too old. Try again."))
            computer.guard.mode == GuardMode.Both && !proven && ask.kind != GUARD -> answer(ask, Wire.error(EXPIRED, "This needs ${if (computer.guard.finger) "Touch ID" else "your Mac password"} first. Try again, or choose it again in Settings."))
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

    private fun change(computer: Computer, work: (Computer) -> Computer) {
        list = list.orEmpty().map { if (it.id == computer.id) work(it) else it }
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
        if (ask.kind == GUARD) return guard(ask)
        val site = Sites.origin(body.text("origin"))?.takeIf { it == body.text("origin") } ?: throw Refused(Wire.INVALID_CODE, Wire.UNREADABLE)
        val dapp = Dapp.of(body.text("title")?.ifBlank { null }, Uri.parse(site), null, null, verified = true, desk = ask.computer.name)
        val trusted = site in current(ask.computer)?.sites.orEmpty()
        if (ask.kind == "connect") {
            if (!trusted && alone(ask)) join(ask, site)
            if (trusted || alone(ask)) return answer(ask, accounts(body))
            return take(
                Plea.Connect(
                    dapp,
                    approve = {
                        join(ask, site)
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

    private fun join(ask: Ask, site: String) = change(ask.computer) { it.with(sites = (it.sites + site).toList().takeLast(MOST_SITES).toSet()) }

    private fun guard(ask: Ask) {
        val body = ask.body
        val mode = GuardMode.of(body.text("mode"))
        val limit = body.text("limit")?.toIntOrNull()?.takeIf { it in DayLimit.CHOICES }
        if (mode == null || limit == null || body["origin"] != null) throw Refused(Wire.INVALID_CODE, Wire.UNREADABLE)
        if (mode != GuardMode.Phone && !ask.proven) throw Refused(Wire.INVALID_CODE, "Your Mac couldn’t confirm this. Try again.")
        val next = Guard(mode, limit, body.text("way") != "password", if (mode == GuardMode.Phone) null else body.text("key"))
        take(
            Plea.Guarding(
                Dapp(ask.computer.name, null, null, null),
                next,
                approve = {
                    change(ask.computer) { it.with(guard = next) }
                    answer(ask, buildJsonObject { current(ask.computer)?.let { put("guard", guard(it)) } })
                    current(ask.computer)?.let(::show)
                },
                decline = { answer(ask, Wire.error(Wire.REJECTED_CODE, Wire.REJECTED)) },
            ),
        )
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
                        putJsonArray("asks") { asks.filter { it.computer.id == computer.id && !it.claimed && !it.proven }.forEach { add(it.body) } }
                        putJsonArray("proven") { asks.filter { it.computer.id == computer.id && !it.claimed && it.proven }.forEach { add(it.body) } }
                        putJsonObject("guard") {
                            put("mode", computer.guard.mode.id)
                            put("limit", computer.guard.limit)
                            put("finger", computer.guard.finger)
                            computer.guard.key?.let { put("key", it) }
                        }
                        putJsonArray("spent") { computer.spent.forEach { add(buildJsonObject { put("at", it.at); put("usd", it.usd) }) } }
                        putJsonObject("used") { computer.used.forEach { (id, at) -> put(id, at) } }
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
            val spent = (fields["spent"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { one -> Spent((one["at"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null, (one["usd"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null) }
            val used = (fields["used"] as? JsonObject).orEmpty().mapNotNull { (id, at) -> (at as? JsonPrimitive)?.longOrNull?.let { id to it } }.toMap()
            Computer(link, fields.text("name") ?: "Your computer", (fields["since"] as? JsonPrimitive)?.longOrNull ?: 0, fields.strings("sites").toSet(), saved(fields["guard"] as? JsonObject), spent, used) to fields
        }
        list = found.map { it.first }
        found.forEach { (computer, fields) ->
            listOf("asks" to false, "proven" to true).forEach { (name, proven) -> (fields[name] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.forEach { ask(computer, it, proven) } }
        }
    }

    private fun saved(fields: JsonObject?): Guard {
        val key = fields.text("key")?.takeIf { TouchProof.key(it) != null }
        val mode = GuardMode.of(fields.text("mode"))?.takeIf { key != null } ?: GuardMode.Phone
        return Guard(mode, (fields?.get("limit") as? JsonPrimitive)?.intOrNull?.takeIf { it in DayLimit.CHOICES } ?: DayLimit.USUAL, fields == null || fields.flag("finger"), key)
    }

    companion object {
        private const val GUARD = "guard"
        private val ALONE = setOf("connect", "send", "swap", "pay")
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
