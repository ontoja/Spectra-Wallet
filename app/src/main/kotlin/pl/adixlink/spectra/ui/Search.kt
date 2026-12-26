package pl.adixlink.spectra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Dollars
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Pool

private val Stakeable = listOf(Holding.SOL, Pool.JITOSOL, Holding.ETH)

private fun Holding.matches(query: String) =
    query.isEmpty() || name.lowercase().contains(query) || symbol.lowercase().contains(query.replace(" ", "")) || query.length > 2 && "staking".startsWith(query) && id in Stakeable

@Composable
fun SearchScreen(model: AppModel) = Page {
    val typed = model.searchText
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (typed.isEmpty()) focus.requestFocus() }
    val query = typed.trim().lowercase()
    val mint = Address.read(typed.trim())
    LaunchedEffect(query) {
        if (mint == null) model.search(query)
    }
    val held = model.feed?.assets.orEmpty().filter { (it.amount.signum() > 0 || it.mint == null) && it.matches(query) && !(Glassy.on && it.mint == Dollars.LENT) }
    val pool = model.feed?.takeIf { model.earning?.liquid == true }?.jitosol
    val (asked, answer) = model.found
    val done = query.length < 2 || asked == query
    val live = if (query.length < 2) emptyList() else if (asked == query) answer else answer.filter { it.matches(query) }
    val popular = (listOfNotNull(pool) + model.popular.filter { pool == null || it.id != pool.id }).filter { it.matches(query) }
    val tokens = (popular + live).distinctBy { it.id }.filter { coin -> held.none { it.id == coin.id } }
    Row(Modifier.fillMaxWidth().height(58.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Round(Icons.Back, "Back", onClick = model::back)
        Row(Modifier.weight(1f).panel(CircleShape).height(54.dp).padding(horizontal = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Glyph(Icons.Search, 20.dp, Tone.Soft)
            BasicTextField(
                value = typed,
                onValueChange = { model.searchText = it.take(80) },
                modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Search tokens" },
                textStyle = Type.Body.copy(fontSize = 17.sp),
                singleLine = true,
                cursorBrush = SolidColor(Tone.Accent),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
                decorationBox = { inner ->
                    Box {
                        if (typed.isEmpty()) Label("Name, symbol or address", style = Type.Body.copy(fontSize = 17.sp), color = Tone.Mute)
                        inner()
                    }
                },
            )
            if (typed.isNotEmpty()) Box(Modifier.press { model.searchText = "" }.size(28.dp), Alignment.Center) { Glyph(Icons.Close, 18.dp, Tone.Mute, "Clear") }
        }
    }
    if (Glassy.on) Gap(14)
    val list = rememberLazyListState()
    LazyColumn(Modifier.weight(1f).sheet(list), list, contentPadding = spread(0)) {
        if (mint != null) item {
            Row(
                Modifier.padding(top = 16.dp).fillMaxWidth().press { model.openToken(mint) }.panel(RowShape).height(80.dp).padding(horizontal = 16.dp),
                Arrangement.spacedBy(14.dp),
                Alignment.CenterVertically,
            ) {
                Box(Modifier.size(46.dp).clip(CircleShape).background(Tone.Glass), Alignment.Center) { Glyph(Icons.Shield, 22.dp, Tone.Accent) }
                Column(Modifier.weight(1f)) {
                    Label("Check this token", style = Type.Strong.copy(fontSize = 18.sp))
                    Label(Address.short(mint), style = Type.Small)
                }
                Glyph(Icons.Forward, 20.dp, Tone.Mute)
            }
        }
        if (held.isNotEmpty() && mint == null) {
            item { Section("Your tokens") }
            items(held, key = { it.id }) { coin -> AssetRow(coin, model.hidden) { model.openAsset(coin.id) } }
        }
        if (tokens.isNotEmpty() && mint == null) {
            item { Section(if (query.isEmpty()) "Popular" else "Tokens") }
            items(tokens, key = { "token ${it.id}" }) { coin -> NewCoinRow(coin) { model.openCoin(coin) } }
        }
        if (mint == null && (!done || held.isEmpty() && tokens.isEmpty())) item {
            Label(
                if (typed.length > 31) "This isn’t a Solana address." else if (!done) (if (model.searchOffline) "Search isn’t available right now. Check your connection." else "Searching") else "Nothing matches “${typed.trim()}”. Paste a token address to check any token.",
                Modifier.padding(horizontal = 4.dp, vertical = 20.dp),
                color = Tone.Mute,
            )
        }
        item { Gap(16) }
    }
}

@Composable
private fun Section(text: String) = Label(text, Modifier.padding(start = if (Glassy.on) 0.dp else 4.dp, top = 22.dp, bottom = 6.dp), Type.Section)
