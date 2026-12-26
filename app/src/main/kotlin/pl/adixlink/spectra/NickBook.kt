package pl.adixlink.spectra

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.KnownName
import pl.adixlink.spectra.core.NameQuery
import pl.adixlink.spectra.core.NameRecord
import pl.adixlink.spectra.core.NameRefusal
import pl.adixlink.spectra.core.NameRefused
import pl.adixlink.spectra.core.Names
import pl.adixlink.spectra.core.OwnName
import pl.adixlink.spectra.core.explain
import java.io.IOException
import java.security.MessageDigest

private const val PAUSE = 400L
private const val AGAIN = 4_000L

sealed interface NameStep {
    data object Looking : NameStep
    class Found(val record: NameRecord, val address: String, val title: String, val foreign: Boolean, val known: Boolean) : NameStep
    class Stopped(val title: String, val at: Long?) : NameStep
    class Refused(val reason: String) : NameStep
}

private class Friend(val nick: String, val wallet: String, val owner: String, val serial: Long, val at: Long, val addresses: Set<String>)

class NickBook(context: Context, private val names: Names, private val owner: String, private val addresses: Map<Chain, String>, private val scope: CoroutineScope, private val key: suspend () -> ByteArray?) {
    private val store = FileStore(context, "names-" + MessageDigest.getInstance("SHA-256").digest(owner.toByteArray()).take(8).joinToString("") { "%02x".format(it) })
    private var friends by mutableStateOf(load())
    private var loading: Job? = null

    var own by mutableStateOf<OwnName?>(null)
        private set
    val nick: String? get() = own?.record?.let { names.title(it.nick, it.wallet) }

    init {
        refresh()
    }

    fun refresh() {
        if (own != null || loading?.isActive == true) return
        loading = scope.launch {
            try {
                own = signing { names.mine(owner, it) }
            } catch (_: IOException) {
            } catch (_: NameRefused) {
            }
        }
    }

    suspend fun ready() {
        if (own == null) own = signing { names.mine(owner, it) }
    }

    fun close() {
        loading?.cancel()
    }

    fun read(text: String): NameQuery? = names.read(text)

    fun title(address: String?): String? = friends.filter { address in it.addresses }.maxByOrNull { it.at }?.let { names.title(it.nick, it.wallet) }

    private fun friend(nick: String, wallet: String) = friends.firstOrNull { it.nick == nick && it.wallet == wallet }

    suspend fun find(query: NameQuery, chain: Chain, valid: (String) -> String?): NameStep? {
        val title = names.title(query.nick, query.wallet ?: Names.OWN)
        return try {
            val record = names.find(query) { nick, wallet -> friend(nick, wallet)?.let { KnownName(it.owner, it.serial) } }
            val address = record.on(chain) ?: return NameStep.Refused("$title has no ${chain.name} address.")
            val checked = valid(address) ?: return NameStep.Refused("The ${chain.name} address of $title is wrong, so you can’t send to it.")
            NameStep.Found(record, checked, title, names.foreign(record.wallet), checked in friend(record.nick, record.wallet)?.addresses.orEmpty())
        } catch (refused: NameRefused) {
            if (refused.refusal == NameRefusal.OtherOwner) NameStep.Stopped(title, friend(query.nick, query.wallet ?: Names.OWN)?.at) else NameStep.Refused(refused.refusal.explain(title))
        } catch (_: IOException) {
            null
        }
    }

    fun remember(found: NameStep.Found) {
        val record = found.record
        val before = friend(record.nick, record.wallet)
        val friend = Friend(record.nick, record.wallet, record.owner, record.serial, System.currentTimeMillis() / 1000, before?.addresses.orEmpty() + found.address)
        friends = friends.filter { it !== before } + friend
        try {
            save()
        } catch (_: IOException) {
        }
    }

    suspend fun free(nick: String): String? = try {
        names.find(NameQuery(nick, null))
        if (own?.record?.nick == nick) "This is your nick." else NameRefusal.Taken.explain("@$nick")
    } catch (refused: NameRefused) {
        when (refused.refusal) {
            NameRefusal.NotFound -> null
            NameRefusal.Retired -> if (nick in own?.names.orEmpty()) null else NameRefusal.Taken.explain("@$nick")
            NameRefusal.Broken -> NameRefusal.Taken.explain("@$nick")
            else -> refused.refusal.explain("@$nick")
        }
    }

    suspend fun take(nick: String) {
        own = signing { names.claim(nick, owner, addresses, it) }
    }

    suspend fun drop() {
        own = signing { names.remove(owner, it) }
    }

    private suspend fun <T> signing(work: suspend (ByteArray) -> T): T {
        val secret = key() ?: throw IOException("Locked")
        try {
            return work(secret)
        } finally {
            secret.fill(0)
        }
    }

    private fun load(): List<Friend> = try {
        (store.read()?.let { Json.parseToJsonElement(it.toString(Charsets.UTF_8)) } as? JsonArray).orEmpty().mapNotNull { item ->
            val entry = item as? JsonObject ?: return@mapNotNull null
            fun text(name: String) = (entry[name] as? JsonPrimitive)?.contentOrNull
            fun number(name: String) = (entry[name] as? JsonPrimitive)?.longOrNull
            Friend(
                text("nick") ?: return@mapNotNull null,
                text("wallet") ?: return@mapNotNull null,
                text("owner") ?: return@mapNotNull null,
                number("serial") ?: return@mapNotNull null,
                number("at") ?: return@mapNotNull null,
                (entry["addresses"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet(),
            )
        }
    } catch (_: SerializationException) {
        emptyList()
    } catch (_: IOException) {
        emptyList()
    }

    private fun save() = store.write(
        JsonArray(
            friends.map {
                buildJsonObject {
                    put("nick", it.nick)
                    put("wallet", it.wallet)
                    put("owner", it.owner)
                    put("serial", it.serial)
                    put("at", it.at)
                    put("addresses", JsonArray(it.addresses.map(::JsonPrimitive)))
                }
            },
        ).toString().toByteArray(),
    )
}

class NameLookup(private val book: NickBook?, private val chain: Chain, private val scope: CoroutineScope, private val valid: (String) -> String?) {
    private var job: Job? = null

    var step by mutableStateOf<NameStep?>(null)
        private set
    var offline by mutableStateOf(false)
        private set
    val on: Boolean get() = book != null
    val found: NameStep.Found? get() = step as? NameStep.Found
    val stopped: NameStep.Stopped? get() = step as? NameStep.Stopped

    val note: String?
        get() = when (val now = step) {
            NameStep.Looking -> if (offline) "Can’t look up nicks right now. Spectra keeps trying." else "Looking for this nick"
            is NameStep.Refused -> now.reason
            else -> null
        }

    fun type(text: String, before: NameLookup? = null) {
        job?.cancel()
        step = null
        offline = false
        val query = book?.read(text) ?: return
        if (valid(text) != null) return
        before?.found?.takeIf { before.chain == chain }?.let {
            step = it
            return
        }
        step = NameStep.Looking
        job = scope.launch {
            delay(PAUSE)
            while (step == NameStep.Looking) {
                book.find(query, chain, valid)?.let {
                    step = it
                    return@launch
                }
                offline = true
                delay(AGAIN)
            }
        }
    }

    fun sent(stage: SendStage?) {
        if (stage == SendStage.Sent || stage == SendStage.Unclear) found?.let { book?.remember(it) }
    }
}

class NickFlow(val book: NickBook, private val scope: CoroutineScope) {
    private var job: Job? = null

    var typed by mutableStateOf("")
        private set
    var free by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    val current: String? get() = book.nick
    val short: Boolean get() = !Names.allowed(typed)
    val again: Boolean get() = typed in book.own?.names.orEmpty()

    fun type(text: String) {
        if (busy) return
        val next = text.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.dropWhile { it !in 'a'..'z' }.take(20)
        if (next == typed) return
        typed = next
        look()
    }

    private fun look() {
        job?.cancel()
        free = false
        problem = null
        if (short) return
        val nick = typed
        job = scope.launch {
            delay(PAUSE)
            while (true) {
                try {
                    book.ready()
                    problem = book.free(nick)
                    free = problem == null
                    return@launch
                } catch (refused: NameRefused) {
                    problem = refused.refusal.explain("@$nick")
                } catch (_: IOException) {
                    problem = OFFLINE
                }
                delay(AGAIN)
            }
        }
    }

    fun take(done: () -> Unit) = work(done) { book.take(typed) }

    fun drop(done: () -> Unit) = work(done) { book.drop() }

    private fun work(done: () -> Unit, step: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try {
                step()
                done()
            } catch (refused: NameRefused) {
                free = false
                problem = refused.refusal.explain("@$typed")
            } catch (_: IOException) {
                problem = OFFLINE
            } finally {
                busy = false
            }
        }
    }

    private companion object {
        const val OFFLINE = "Can’t reach the nick list right now. Check your connection."
    }
}
