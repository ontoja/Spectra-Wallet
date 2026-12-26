package pl.adixlink.spectra.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.webkit.WebViewCompat
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.BrowserModel
import pl.adixlink.spectra.BuildConfig
import pl.adixlink.spectra.Dapp
import pl.adixlink.spectra.core.Sites

private class Pick(val name: String, val host: String, val note: String)

private val Popular = listOf(
    Pick("Jupiter", "jup.ag", "Swap any Solana token"),
    Pick("Raydium", "raydium.io", "Swap and provide liquidity"),
    Pick("Orca", "orca.so", "Concentrated liquidity pools"),
    Pick("Meteora", "app.meteora.ag", "Liquidity pools and vaults"),
    Pick("Kamino", "app.kamino.finance", "Lend, borrow and earn"),
    Pick("Marinade", "app.marinade.finance", "Stake SOL"),
    Pick("Sanctum", "app.sanctum.so", "Liquid staking tokens"),
    Pick("Drift", "app.drift.trade", "Trade perpetuals"),
)

@Composable
fun ExploreScreen(model: AppModel) = Page {
    val browser = model.browser
    var typed by rememberSaveable { mutableStateOf("") }
    TopTabs(model)
    val list = rememberLazyListState()
    LazyColumn(Modifier.weight(1f).sheet(list), list, contentPadding = spread(0)) {
        item { Label("Explore", Modifier.padding(top = 18.dp, bottom = 14.dp), Type.Heading) }
        item {
            Row(Modifier.padding(bottom = if (Glassy.on) 14.dp else 0.dp).fillMaxWidth().panel(CircleShape).height(56.dp).padding(horizontal = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Glyph(Icons.Search, 20.dp, Tone.Soft)
                BasicTextField(
                    value = typed,
                    onValueChange = { typed = it.take(2_000) },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Search or type a site" },
                    textStyle = Type.Body.copy(fontSize = 17.sp),
                    singleLine = true,
                    cursorBrush = SolidColor(Tone.Accent),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { model.openSite(typed) }),
                    decorationBox = { inner ->
                        Box {
                            if (typed.isEmpty()) Label("Search or type a site", style = Type.Body.copy(fontSize = 17.sp), color = Tone.Mute)
                            inner()
                        }
                    },
                )
                if (typed.isNotEmpty()) Box(Modifier.press { typed = "" }.size(28.dp), Alignment.Center) { Glyph(Icons.Close, 18.dp, Tone.Mute, "Clear") }
            }
        }
        if (model.testNetwork) item {
            Label(
                "Spectra Test runs on Solana devnet. Sites on mainnet will see the wrong network, and Spectra won’t sign their transactions.",
                Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp),
                Type.Small,
            )
        }
        if (browser.recents.isNotEmpty()) {
            item { Section("Recent") }
            items(browser.recents, key = { "recent ${it.origin}" }) { site -> SiteRow(site.title, site.host, Dapp(site.title, site.host, null, null)) { model.openSite(site.origin) } }
        }
        item { Section("Popular on Solana") }
        items(Popular, key = { it.host }) { pick -> SiteRow(pick.name, pick.note, Dapp(pick.name, pick.host, null, null)) { model.openSite("https://${pick.host}") } }
        item {
            Label(
                "Clear browsing data",
                Modifier.padding(top = 18.dp).press(onClick = browser::clearData).padding(horizontal = 4.dp, vertical = 8.dp),
                Type.Strong,
                Tone.Accent,
            )
        }
        item { Gap(16) }
    }
}

@Composable
private fun Section(text: String) = Label(text, Modifier.padding(start = if (Glassy.on) 0.dp else 4.dp, top = 22.dp, bottom = 6.dp), Type.Section)

@Composable
private fun SiteRow(name: String, note: String, dapp: Dapp, onClick: () -> Unit) = Row(
    Modifier.padding(vertical = RowGap).fillMaxWidth().press(onClick = onClick).cell(76),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    DappMark(dapp, null, 44)
    Column(Modifier.weight(1f)) {
        BasicText(name, style = Type.Strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText(note, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Glyph(Icons.Forward, 18.dp, Tone.Mute)
}

@Composable
fun BrowserScreen(model: AppModel) {
    val browser = model.browser
    val context = LocalContext.current
    val view = remember(browser.generation) { browserView(context, browser) }
    DisposableEffect(view) {
        onDispose {
            browser.approvals.cancel()
            (view.parent as? ViewGroup)?.removeView(view)
            view.stopLoading()
            view.destroy()
        }
    }
    LifecycleResumeEffect(view) {
        view.onResume()
        onPauseOrDispose { view.onPause() }
    }
    LaunchedEffect(view, browser.target) {
        browser.target?.takeIf { it != view.url }?.let(view::loadUrl)
    }
    BackHandler(browser.canGoBack) { view.goBack() }
    Box(Modifier.fillMaxSize().background(Tone.Ground)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            AddressBar(model, browser, view)
            Box(Modifier.fillMaxWidth().height(2.dp)) {
                if (browser.progress in 1..99) Box(Modifier.fillMaxHeight().fillMaxWidth(browser.progress / 100f).background(Tone.Accent))
            }
            if (!browser.walletReady) Label(
                "Update Android System WebView to use your wallet on sites.",
                Modifier.fillMaxWidth().background(Tone.Alarm).padding(horizontal = 20.dp, vertical = 10.dp),
                Type.Small,
                Tone.Ink,
            )
            AndroidView({ view }, Modifier.weight(1f).fillMaxWidth())
        }
        ApprovalSheet(browser.approvals)
    }
}

@Composable
private fun AddressBar(model: AppModel, browser: BrowserModel, view: WebView) {
    var editing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    BackHandler(editing) { editing = false }
    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Round(Icons.Close, "Close browser", onClick = model::closeSite)
        if (editing) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            BasicTextField(
                value = typed,
                onValueChange = { typed = it.take(2_000) },
                modifier = Modifier.weight(1f).focusRequester(focus).panel(CircleShape).height(44.dp).padding(horizontal = 16.dp, vertical = 11.dp).semantics { contentDescription = "Site address" },
                textStyle = Type.Body,
                singleLine = true,
                cursorBrush = SolidColor(Tone.Accent),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = {
                    Sites.target(typed)?.let(view::loadUrl)
                    editing = false
                }),
            )
        } else {
            val secure = browser.origin != null
            Row(
                Modifier.weight(1f).press {
                    typed = browser.url.orEmpty()
                    editing = true
                }.panel(CircleShape).height(44.dp).padding(horizontal = 16.dp),
                Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                Alignment.CenterVertically,
            ) {
                Glyph(if (secure) Icons.Lock else Icons.Warning, 15.dp, if (secure) Tone.Soft else Tone.Down, if (secure) "Secure site" else "Not secure")
                BasicText(browser.url?.let(Sites::shown).orEmpty(), style = Type.Strong.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.StartEllipsis)
            }
        }
        Round(Icons.Reload, "Reload", onClick = view::reload)
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun browserView(context: Context, browser: BrowserModel): WebView = WebView(context).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    setBackgroundColor(android.graphics.Color.BLACK)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.setGeolocationEnabled(false)
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    settings.setSupportMultipleWindows(false)
    settings.javaScriptCanOpenWindowsAutomatically = false
    settings.mediaPlaybackRequiresUserGesture = true
    settings.safeBrowsingEnabled = true
    settings.userAgentString = settings.userAgentString + " Spectra/" + BuildConfig.VERSION_NAME
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
    if (browser.walletReady) {
        WebViewCompat.addWebMessageListener(this, BRIDGE, setOf("*")) { _, message, origin, mainFrame, reply ->
            val text = message.data ?: return@addWebMessageListener
            browser.request(origin.toString(), mainFrame, text) { answer ->
                try {
                    reply.postMessage(answer)
                } catch (_: IllegalStateException) {
                }
            }
        }
        WebViewCompat.addDocumentStartJavaScript(this, browser.script, setOf("*"))
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            val scheme = request.url.scheme?.lowercase()
            return scheme != "https" && scheme != "http"
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val page = browser.serve?.invoke(request.url.toString()) ?: return null
            return WebResourceResponse("text/html", "utf-8", page.byteInputStream())
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = browser.started(url)

        override fun onPageFinished(view: WebView, url: String?) = browser.finished(url, view.title)

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = browser.visited(url, view.canGoBack())

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            browser.crashed()
            return true
        }
    }
    webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) = browser.loading(newProgress)

        override fun onReceivedTitle(view: WebView, title: String?) = browser.titled(title)

        override fun onReceivedIcon(view: WebView, icon: Bitmap?) = browser.iconed(icon)
    }
    if (browser.takeWipe()) clearCache(true)
}

private const val BRIDGE = "spectraBridge"
