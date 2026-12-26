package pl.adixlink.spectra

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.Wire.flag
import pl.adixlink.spectra.Wire.text
import pl.adixlink.spectra.core.Sites
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

class Site(val origin: String, val title: String) {
    val host: String get() = Sites.host(origin)
}

class BrowserModel(
    private val application: Application,
    scope: CoroutineScope,
    http: Http,
    val testNetwork: Boolean,
    private val session: () -> Session?,
) {
    val approvals = Approvals(scope, http, testNetwork, inApp = true, session = session)
    val chain: String = if (testNetwork) "solana:devnet" else "solana:mainnet"
    private val network = if (testNetwork) "devnet" else "mainnet"
    private val prefs = application.getSharedPreferences("browser", Context.MODE_PRIVATE)

    var target by mutableStateOf<String?>(null)
        private set
    var url by mutableStateOf<String?>(null)
        private set
    var title by mutableStateOf("")
        private set
    var progress by mutableIntStateOf(0)
        private set
    var canGoBack by mutableStateOf(false)
        private set
    var favicon by mutableStateOf<ImageBitmap?>(null)
        private set
    var generation by mutableIntStateOf(0)
        private set
    var recents by mutableStateOf<List<Site>>(emptyList())
        private set

    val origin: String? get() = Sites.origin(url)
    val walletReady: Boolean by lazy {
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    }
    val script: String by lazy {
        val icon = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(ICON.toByteArray())
        application.assets.open("spectra-wallet.js").bufferedReader().use { it.readText() }.replace("__CHAIN__", chain).replace("__ICON__", icon)
    }
    private var wipeCache = false
    internal var serve: ((String) -> String?)? = null

    fun refresh() {
        recents = readRecents()
    }

    fun open(link: String) {
        claimData()
        approvals.cancel()
        target = link
        url = link
        title = ""
        progress = 0
        favicon = null
        canGoBack = false
    }

    fun close() {
        approvals.cancel()
        target = null
        url = null
        title = ""
        favicon = null
        canGoBack = false
    }

    fun takeWipe(): Boolean = wipeCache.also { wipeCache = false }

    fun started(link: String?) {
        moved(link)
        progress = 0
    }

    fun visited(link: String?, back: Boolean) {
        moved(link)
        canGoBack = back
    }

    fun finished(link: String?, shown: String?) {
        moved(link)
        titled(shown)
        val site = Sites.origin(link) ?: return
        remember(Site(site, name(site)))
    }

    fun loading(value: Int) {
        progress = value.coerceIn(0, 100)
    }

    fun titled(shown: String?) {
        title = shown?.takeUnless { it.startsWith("http://") || it.startsWith("https://") }.orEmpty()
    }

    fun iconed(icon: Bitmap?) {
        favicon = icon?.asImageBitmap()
    }

    fun crashed() {
        approvals.cancel()
        target = url
        generation++
    }

    private fun moved(link: String?) {
        if (link == null || link == url) return
        if (Sites.origin(link) != origin) {
            approvals.cancel()
            favicon = null
            title = ""
        }
        url = link
    }

    private fun name(site: String) = Dapp.of(title.ifBlank { null }, Uri.parse(site), null, null).name

    fun request(source: String, mainFrame: Boolean, text: String, reply: (String) -> Unit) {
        if (!mainFrame || text.length > LONGEST) return
        val site = Sites.origin(source) ?: return
        if (site != origin) return
        val body = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: return
        val id = (body["id"] as? JsonPrimitive)?.longOrNull ?: return
        val talk = Talk(id, reply)
        val owner = session()?.address ?: return talk.error(Wire.LOCKED_CODE, "Spectra is locked.")
        val dapp = Dapp.of(title.ifBlank { null }, Uri.parse(site), null, null, verified = true)
        try {
            answer(site, owner, dapp, body, talk)
        } catch (refused: Refused) {
            talk.error(refused.code, refused.message)
        }
    }

    private fun answer(site: String, owner: String, dapp: Dapp, body: JsonObject, talk: Talk) {
        when (val method = body.text("method")) {
            "connect" -> connect(site, owner, dapp, body.flag("silent"), talk)
            "disconnect" -> {
                forget(site, owner)
                talk.ok {}
            }
            "signTransaction", "signAndSendTransaction" -> transactions(site, owner, dapp, body, method == "signAndSendTransaction", talk)
            "signMessage" -> messages(site, owner, dapp, body, talk)
            else -> talk.error(Wire.UNKNOWN_CODE, "Spectra doesn’t support this request.")
        }
    }

    private fun connect(site: String, owner: String, dapp: Dapp, silent: Boolean, talk: Talk) = when {
        trusted(site, owner) -> talk.ok { accounts(owner) }
        silent -> talk.ok { put("accounts", JsonArray(emptyList())) }
        else -> take(
            Plea.Connect(
                dapp,
                approve = { address ->
                    allow(site, address)
                    talk.ok { accounts(address) }
                },
                decline = { talk.error(Wire.REJECTED_CODE, Wire.REJECTED) },
            ),
        )
    }

    private fun transactions(site: String, owner: String, dapp: Dapp, body: JsonObject, send: Boolean, talk: Talk) {
        if (!trusted(site, owner)) return talk.error(Wire.NOT_CONNECTED_CODE, Wire.NOT_CONNECTED)
        val asked = body.text("chain")
        if (asked != null && asked != chain) return talk.error(Wire.CHAIN_CODE, "Spectra is on Solana $network. Switch the site to $network.")
        val payloads = Wire.payloads(body, "transactions", Wire.TRANSACTION_BYTES)
        take(Plea.Sign(dapp, Wire.signer(body, owner), payloads, if (send) Wire.options(body) else null) { talk.send(Wire.answer(it)) })
    }

    private fun messages(site: String, owner: String, dapp: Dapp, body: JsonObject, talk: Talk) {
        if (!trusted(site, owner)) return talk.error(Wire.NOT_CONNECTED_CODE, Wire.NOT_CONNECTED)
        val payloads = Wire.payloads(body, "messages", Wire.MESSAGE_BYTES)
        take(Plea.Message(dapp, Wire.signer(body, owner), payloads) { talk.send(Wire.answer(it)) })
    }

    private fun take(plea: Plea) {
        approvals.hold(plea)
        approvals.icon = favicon
        approvals.handle()
    }

    private fun JsonObjectBuilder.accounts(address: String) = putJsonArray("accounts") {
        addJsonObject {
            put("address", address)
            put("publicKey", Wire.encode(Address.bytes(address)))
        }
    }

    fun trusted(site: String, address: String): Boolean = site in prefs.getStringSet(sitesKey(address), emptySet()).orEmpty()

    fun sites(address: String): List<String> = prefs.getStringSet(sitesKey(address), emptySet()).orEmpty().sorted()

    private fun allow(site: String, address: String) {
        prefs.edit().putStringSet(sitesKey(address), prefs.getStringSet(sitesKey(address), emptySet()).orEmpty() + site).apply()
    }

    fun forget(site: String, address: String) {
        prefs.edit().putStringSet(sitesKey(address), prefs.getStringSet(sitesKey(address), emptySet()).orEmpty() - site).apply()
    }

    fun clearData() {
        wipe()
        val owner = session()?.address ?: return
        prefs.edit().remove(recentKey(owner)).apply()
        recents = emptyList()
    }

    private fun claimData() {
        val owner = session()?.address ?: return
        if (prefs.getString(OWNER, null) == tag(owner)) return
        wipe()
        prefs.edit().putString(OWNER, tag(owner)).apply()
    }

    private fun wipe() {
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().run {
            removeAllCookies(null)
            flush()
        }
        wipeCache = true
    }

    private fun remember(site: Site) {
        val owner = session()?.address ?: return
        val list = (listOf(site) + readRecents().filter { it.origin != site.origin }).take(RECENTS)
        prefs.edit().putString(recentKey(owner), buildJsonArray { list.forEach { addJsonObject { put("origin", it.origin); put("title", it.title) } } }.toString()).apply()
        recents = list
    }

    private fun readRecents(): List<Site> {
        val owner = session()?.address ?: return emptyList()
        val saved = prefs.getString(recentKey(owner), null) ?: return emptyList()
        return try {
            Json.parseToJsonElement(saved).let { it as? JsonArray }.orEmpty().mapNotNull { item ->
                val fields = item.jsonObject
                val site = Sites.origin(fields["origin"]?.jsonPrimitive?.contentOrNull) ?: return@mapNotNull null
                Site(site, fields["title"]?.jsonPrimitive?.contentOrNull ?: Sites.host(site))
            }
        } catch (_: SerializationException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    private fun sitesKey(address: String) = "sites." + tag(address)

    private fun recentKey(address: String) = "recent." + tag(address)

    private fun tag(address: String) = MessageDigest.getInstance("SHA-256").digest("spectra.browser.$address".toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    private class Talk(private val id: Long, private val reply: (String) -> Unit) {
        private val done = AtomicBoolean()

        fun ok(content: JsonObjectBuilder.() -> Unit) = send(buildJsonObject(content))

        fun error(code: Int, message: String) = send(Wire.error(code, message))

        fun send(body: JsonObject) {
            if (done.compareAndSet(false, true)) reply(JsonObject(mapOf("id" to JsonPrimitive(id)) + body).toString())
        }
    }

    private companion object {
        const val LONGEST = 400_000
        const val RECENTS = 8
        const val OWNER = "owner"
        const val ICON = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108"><rect width="108" height="108" rx="32" fill="#0B0612"/><path fill="#B18CFF" transform="translate(-12.3 -18.8) scale(1.3)" d="M72.536 63.869A21 21 0 1 1 47.644 33.985A19.5006 19.5006 0 0 0 72.536 63.869Z"/></svg>"""
    }
}
