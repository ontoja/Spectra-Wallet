package pl.adixlink.spectra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.core.Mnemonic
import pl.adixlink.spectra.core.PhraseCheck
import pl.adixlink.spectra.core.Secret

private fun extraName(size: Int) = "${size + 1}th word"

private fun extraProblem(text: String): String? = when {
    text.isEmpty() -> "Type a word or a sentence."
    text != text.trim() -> "Remove the space at the start or the end."
    text.toByteArray().size > Secret.MAX_PASSPHRASE_BYTES -> "Make it shorter."
    else -> null
}

private const val SPREAD = 0.55f
private const val MOST_WORDS = 24

@Composable
private fun WordTile(number: Int, modifier: Modifier, small: Boolean, lit: Boolean = false, content: @Composable () -> Unit) {
    val back by animateColorAsState(if (lit) Tone.Glass else Tone.Surface, label = "tile")
    Row(
        modifier.clip(TileShape).background(back).height(if (small) 38.dp else 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label("$number", Modifier.width(24.dp), Type.Small.copy(fontSize = 13.sp), if (lit) Tone.Accent else Tone.Mute)
        content()
    }
}

@Composable
private fun WordGrid(words: List<String>, open: () -> Float) {
    val small = words.size == 24
    val style = if (small) Type.Strong.copy(fontSize = 14.sp) else Type.Strong.copy(fontSize = 17.sp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        words.withIndex().chunked(if (small) 3 else 2).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                line.forEach { (index, word) ->
                    val part = { ((open() - (1 - SPREAD) * index / words.size) / SPREAD).coerceIn(0f, 1f) }
                    val any by remember(words) { derivedStateOf { part() > 0f } }
                    WordTile(index + 1, Modifier.weight(1f), small) {
                        if (any) Label(
                            word,
                            Modifier.graphicsLayer {
                                val shown = part()
                                alpha = shown
                                translationY = (1 - shown) * 10.dp.toPx()
                                val haze = (1 - shown) * 9.dp.toPx()
                                renderEffect = if (haze > 0.5f) BlurEffect(haze, haze, TileMode.Decal) else null
                            },
                            style,
                        ) else Box(Modifier.size(if (small) 40.dp else 64.dp, 8.dp).clip(CircleShape).background(Tone.Raised))
                    }
                }
            }
        }
    }
}

@Composable
fun NewPhraseScreen(model: AppModel) = Page {
    val draft = model.draft ?: return@Page
    val words = remember(draft) { draft.words() }
    val reveal = remember(words.size) { Animatable(0f) }
    var shown by remember(words.size) { mutableStateOf(false) }
    var extra by remember { mutableStateOf(draft.passphrase.isNotEmpty()) }
    var passphrase by remember { mutableStateOf(draft.passphrase) }
    val problem = if (extra) extraProblem(passphrase) else null
    TopBar("Recovery phrase", model::back) { MoonStep(1, if (shown) 0.3f else 0.12f) }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(16)
        Headline("Write these words down")
        Gap(8)
        Label("On paper, in this order. Anyone who has them can take your money.", color = Tone.Mute)
        if (model.noisy) {
            Gap(6)
            Label("Your camera’s noise is mixed in.", color = Tone.Accent)
        }
        Gap(20)
        WordGrid(words) { if (shown) 1f else reveal.value }
        Gap(14)
        Segments(Mnemonic.SIZES.map { it to "$it words" }, words.size) { if (it != words.size) model.resizePhrase(it) }
        Gap(10)
        Card {
            SettingRow("Add a ${extraName(words.size)}", "Opens a separate wallet. You need it and the words to get back in.") {
                Toggle(extra, "Add a ${extraName(words.size)}") { extra = !extra }
            }
            if (extra) {
                Field(passphrase, { passphrase = it }, "Your own word or sentence", back = Tone.Raised)
                if (passphrase.isNotEmpty() && problem != null) Label(problem, Modifier.padding(top = 8.dp), Type.Small, Tone.Down)
                Gap(12)
            }
        }
        Gap(16)
    }
    if (shown) Pill("I wrote them down", { model.phraseWritten(if (extra) passphrase else "") }, enabled = problem == null)
    else HoldButton("Hold to show the words", true, reveal) { shown = true }
}

@Composable
private fun Blank(number: Int, word: String?, now: Boolean, modifier: Modifier) {
    val pop = remember { Animatable(1f) }
    LaunchedEffect(word) {
        if (word == null) return@LaunchedEffect
        pop.snapTo(0.9f)
        pop.animateTo(1f, spring(0.4f, 500f))
    }
    val back by animateColorAsState(if (word != null) Tone.Accent else if (now) Tone.Glass else Tone.Surface, label = "blank")
    Column(
        modifier.graphicsLayer {
            scaleX = pop.value
            scaleY = pop.value
        }.clip(TileShape).background(back).height(76.dp).padding(horizontal = 14.dp),
        Arrangement.Center,
    ) {
        Label("$number", style = Type.Small.copy(fontSize = 13.sp, lineHeight = 17.sp), color = if (word != null) Tone.OnAccent else if (now) Tone.Accent else Tone.Mute)
        if (word != null) BasicText(word, style = Type.Strong.copy(color = Tone.OnAccent), maxLines = 1, autoSize = TextAutoSize.StepBased(11.sp, 17.sp, 0.5.sp))
        else Box(Modifier.padding(top = 9.dp, bottom = 5.dp).size(44.dp, 8.dp).clip(CircleShape).background(if (now) Tone.AccentDeep else Tone.Raised))
    }
}

@Composable
fun CheckPhraseScreen(model: AppModel) = Page {
    val draft = model.draft ?: return@Page
    val words = remember(draft) { draft.words() }
    val asked = remember(draft) { words.indices.shuffled().take(3).sorted() }
    var step by remember(draft) { mutableIntStateOf(0) }
    var filled by remember(draft) { mutableIntStateOf(0) }
    var wrong by remember(draft) { mutableStateOf<String?>(null) }
    var typed by remember(draft) { mutableStateOf("") }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(filled) {
        if (filled <= step) return@LaunchedEffect
        delay(420)
        if (filled == asked.size && draft.passphrase.isEmpty()) model.phraseChecked() else step = filled
    }
    TopBar("Check your copy", model::back)
    Gap(20)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        asked.forEachIndexed { index, position -> Blank(position + 1, words[position].takeIf { index < filled }, index == filled, Modifier.weight(1f)) }
    }
    if (step < asked.size) {
        val position = asked[step]
        val options = remember(step) { ((words - asked.map(words::get).toSet()).distinct().shuffled().take(5) + words[position]).shuffled() }
        SkySlot(Phase.at(0.3f + filled * 0.1f), Modifier.weight(1f).fillMaxWidth(), most = 68.dp)
        Headline("Which word is number ${position + 1}?")
        Gap(8)
        Label(
            if (wrong != null) "Not that one. Check your paper." else "Question ${step + 1} of ${asked.size}",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = if (wrong != null) Tone.Down else Tone.Mute,
        )
        Gap(24)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { word ->
                        val gone by animateFloatAsState(if (filled > step) (if (word == words[position]) 0f else 0.3f) else 1f, tween(220), label = "gone")
                        Box(
                            Modifier.weight(1f).shake(wrong == word).graphicsLayer { alpha = gone }.press(filled == step) {
                                val right = word == words[position]
                                haptics.performHapticFeedback(if (right) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
                                wrong = if (right) null else word
                                if (right) filled++
                            }.clip(CircleShape).background(if (wrong == word) Tone.Alarm else Tone.Raised).height(60.dp),
                            Alignment.Center,
                        ) { Label(word, style = Type.Strong.copy(fontSize = 17.sp)) }
                    }
                }
            }
        }
    } else {
        Gap(28)
        Headline("Type your ${extraName(words.size)} again")
        Gap(8)
        Label("Upper and lower case matter.", color = Tone.Mute)
        Gap(24)
        Field(typed, { typed = it }, "Your own word or sentence")
        SkySlot(Phase.at(if (typed == draft.passphrase) 0.64f else 0.6f), Modifier.weight(1f).fillMaxWidth(), most = 68.dp)
        Pill("Continue", model::phraseChecked, enabled = typed == draft.passphrase)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImportScreen(model: AppModel) = Page {
    var words by remember { mutableStateOf(emptyList<String>()) }
    val entry = rememberTextFieldState()
    val typed = entry.text.toString()
    var spot by remember { mutableStateOf<Int?>(null) }
    var extra by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val haptics = LocalHapticFeedback.current
    val at = spot ?: words.size
    val whole = if (typed.isEmpty()) words else words.take(at) + typed + words.drop(at + 1)
    val check = remember(whole) { Mnemonic.check(whole) }
    val problem = if (extra) extraProblem(passphrase) else null
    val size = if (whole.size > 12) 24 else 12
    val keys = WindowInsets.isImeVisible
    val scroll = rememberScrollState()
    val put = { added: List<String> ->
        val place = spot ?: words.size
        words = (words.take(place) + added + words.drop(place + 1)).take(MOST_WORDS)
        spot = null
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
    val sort = remember {
        InputTransformation {
            val text = asCharSequence().toString()
            val parts = Mnemonic.split(text)
            val done = parts.size > 1 || parts.size == 1 && !text.last().isLetter()
            if (done) put(parts.map(Mnemonic::complete))
            val left = if (done) "" else parts.singleOrNull().orEmpty()
            if (left != text) replace(0, length, left)
        }
    }
    LaunchedEffect(Unit) {
        delay(420)
        runCatching { focus.requestFocus() }
    }
    LaunchedEffect(at, size, keys) { if (size == 24) scroll.animateScrollTo(scroll.maxValue * (at / 3) / 7) }
    TopBar("Restore a wallet", model::back) { MoonStep(1, 0.12f + 0.42f * (whole.count(Mnemonic::knows) / size.toFloat())) }
    Column(Modifier.weight(1f).verticalScroll(scroll)) {
        if (!keys) {
            Gap(16)
            Headline("Your recovery phrase")
            Gap(8)
            Label("Type the words one by one, or paste them all.", color = Tone.Mute)
        }
        Gap(if (keys) 10 else 20)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            (0 until size).chunked(3).forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    line.forEach { index ->
                        val word = whole.getOrNull(index).orEmpty()
                        val bad = word.isNotEmpty() && !Mnemonic.knows(word) && !(index == at && Mnemonic.starting(word, 1).isNotEmpty())
                        WordTile(
                            index + 1,
                            Modifier.weight(1f).press(index < words.size) {
                                spot = index
                                entry.setTextAndPlaceCursorAtEnd(words[index])
                                runCatching { focus.requestFocus() }
                            },
                            small = true,
                            lit = index == at,
                        ) { BasicText(word, style = Type.Strong.copy(color = if (bad) Tone.Down else Tone.Ink), maxLines = 1, autoSize = TextAutoSize.StepBased(10.sp, 14.sp, 0.5.sp)) }
                    }
                }
            }
        }
        if (!keys || extra) {
            Gap(14)
            Card {
                SettingRow("I use an extra word", "Also called a 25th word or a passphrase") { Toggle(extra, "I use an extra word") { extra = !extra } }
                if (extra) {
                    Field(passphrase, { passphrase = it }, "Your extra word", back = Tone.Raised)
                    Label(problem?.takeIf { passphrase.isNotEmpty() } ?: "A typo opens a different, empty wallet. Compare the address afterwards.", Modifier.padding(top = 8.dp), Type.Small)
                    Gap(12)
                }
            }
        }
        Gap(12)
    }
    val status = when {
        check is PhraseCheck.Valid -> "${whole.size} words, phrase is correct"
        check is PhraseCheck.UnknownWord && check.position != at + 1 -> "Word ${check.position} isn’t on the list. Tap it to fix it."
        check is PhraseCheck.UnknownWord && Mnemonic.starting(typed, 1).isEmpty() -> "This word isn’t on the list. Check the spelling."
        check is PhraseCheck.WrongOrder -> "These words don’t form a valid phrase. Check their order and spelling."
        else -> "${words.size} of $size words"
    }
    val hints = Mnemonic.starting(typed).takeIf { check !is PhraseCheck.Valid }.orEmpty()
    Box(Modifier.fillMaxWidth().height(44.dp), Alignment.CenterStart) {
        if (hints.isEmpty()) Label(status, Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, Type.Small, if (check is PhraseCheck.Valid) Tone.Accent else Tone.Mute)
        else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            hints.forEach { word ->
                Box(Modifier.press {
                    put(listOf(word))
                    entry.clearText()
                }.clip(CircleShape).background(Tone.Glass).height(38.dp).padding(horizontal = 13.dp), Alignment.Center) { Label(word, style = Type.Strong.copy(fontSize = 15.sp), color = Tone.Accent) }
            }
        }
    }
    Gap(6)
    if (words.size < MOST_WORDS || spot != null) {
        WordField(
            entry,
            sort,
            "Type or paste your words",
            Modifier.focusRequester(focus).onPreviewKeyEvent { event ->
                val erase = event.type == KeyEventType.KeyDown && event.key == Key.Backspace && typed.isEmpty() && spot == null && words.isNotEmpty()
                if (erase) {
                    entry.setTextAndPlaceCursorAtEnd(words.last())
                    words = words.dropLast(1)
                }
                erase
            },
        )
        Gap(8)
    }
    Pill("Continue", { (check as? PhraseCheck.Valid)?.let { model.imported(it.entropy, if (extra) passphrase else "") } }, enabled = check is PhraseCheck.Valid && problem == null)
}

@Composable
private fun WordField(state: TextFieldState, sort: InputTransformation, hint: String, modifier: Modifier) = BasicTextField(
    state = state,
    modifier = modifier.fillMaxWidth().panel(TileShape).semantics { contentDescription = hint },
    inputTransformation = sort,
    textStyle = Type.Body.copy(fontSize = 17.sp),
    lineLimits = TextFieldLineLimits.SingleLine,
    cursorBrush = SolidColor(Tone.Accent),
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
    decorator = { inner ->
        Box(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            if (state.text.isEmpty()) Label(hint, style = Type.Body.copy(fontSize = 17.sp), color = Tone.Mute)
            inner()
        }
    },
)

@Composable
fun ShowPhraseScreen(model: AppModel) = Page {
    val secret = model.session?.secret ?: return@Page
    val words = remember(secret) { secret.words() }
    TopBar("Recovery phrase", model::back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(8)
        Label("Never type these words on a website or send them to anyone.", style = Type.Small)
        Gap(16)
        WordGrid(words) { 1f }
        if (secret.passphrase.isNotEmpty()) {
            Gap(12)
            Card { SettingRow("Your ${extraName(words.size)}", secret.passphrase) {} }
        }
    }
    Pill("Done", model::back)
}

@Composable
fun ExtraWordScreen(model: AppModel) = Page {
    val size = remember { model.session?.secret?.words()?.size ?: 24 }
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val problem = extraProblem(first)
    TopBar("Duress PIN", model::back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(8)
        Headline("Add a ${extraName(size)}")
        Gap(8)
        Label("It opens a new, empty main wallet. The wallet you use now becomes the small one, and the duress PIN opens it. Don’t move funds straight between them: that stays in the small wallet’s history and points to the main one.", color = Tone.Mute)
        Gap(8)
        Label("If you already have a duress PIN, this replaces your main wallet on this phone. A computer you paired still shows the balance of the wallet it was paired with.", style = Type.Small)
        Gap(20)
        Field(first, { first = it }, "Your own word or sentence")
        Gap(8)
        Field(second, { second = it }, "Type it again")
        Gap(10)
        Label(
            when {
                first.isNotEmpty() && problem != null -> problem
                second.isNotEmpty() && second != first -> "The two don’t match yet."
                else -> "Write it on paper, away from your recovery phrase. Without it nobody can open the main wallet, not even you."
            },
            Modifier.padding(horizontal = 4.dp),
            Type.Small,
        )
        Gap(16)
    }
    Pill("I wrote it down", { model.extraWordChosen(first) }, enabled = problem == null && first == second)
}
