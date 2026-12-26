package pl.adixlink.spectra.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import pl.adixlink.spectra.AppModel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private data class Scene(val title: String, val text: String, val look: Look)

private val SCENES = listOf(
    Scene("Only you\nhold the keys", "Your wallet lives on this phone. There is no account, and nobody can restore it for you.", Phase.Logo.copy(millis = 1900)),
    Scene("Four networks,\none wallet", "Solana, Bitcoin, Ethereum and Litecoin, all from a single recovery phrase.", Phase.Full.copy(millis = 1500)),
    Scene("See it before\nyou sign", "Spectra shows what leaves your wallet and what arrives. Then you decide.", Phase.Lit.copy(millis = 1700)),
)

private const val SCENE_MILLIS = 4_800L
private const val COVERED = 0.09f

private val Poster = Type.Display.copy(fontSize = 46.sp, lineHeight = 50.sp, letterSpacing = (-0.035).em)

@Composable
fun Rise(text: String, style: TextStyle, modifier: Modifier = Modifier, wait: Int = 0, align: Alignment.Horizontal = Alignment.Start) = Column(
    modifier.clearAndSetSemantics {
        this.text = AnnotatedString(text.replace('\n', ' '))
        heading()
    },
    horizontalAlignment = align,
) {
    var before = 0
    text.split('\n').forEach { line ->
        val words = line.split(' ')
        val first = before
        before += words.size
        FlowRow(horizontalArrangement = Arrangement.spacedBy(0.dp, align)) {
            words.forEachIndexed { index, word ->
                val up = remember(text) { Animatable(0f) }
                LaunchedEffect(text) { up.animateTo(1f, tween(620, wait + (first + index) * 55, Glide)) }
                Label(
                    if (index < words.lastIndex) "$word " else word,
                    Modifier.graphicsLayer {
                        alpha = up.value
                        translationY = (1 - up.value) * 26.dp.toPx()
                    },
                    style,
                )
            }
        }
    }
}

@Composable
private fun Late(shown: Boolean, wait: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val up by animateFloatAsState(if (shown) 1f else 0f, tween(560, wait, Glide), label = "late")
    Box(modifier.graphicsLayer {
        alpha = up
        translationY = (1 - up) * 18.dp.toPx()
    }) { content() }
}

@Composable
private fun Coins(radius: () -> Float) {
    val sky = LocalSky.current
    val near = remember { Animatable(0f) }
    LaunchedEffect(Unit) { near.animateTo(1f, tween(1300, 500, Glide)) }
    listOf(false, true).forEach { front ->
        Box(
            Modifier.fillMaxSize().drawWithContent {
                if (front) return@drawWithContent drawContent()
                val disc = Path().apply { addOval(Rect(center, radius())) }
                clipPath(disc, ClipOp.Difference) { this@drawWithContent.drawContent() }
            },
            Alignment.Center,
        ) {
            ORBIT.forEachIndexed { index, logo ->
                BuiltInLogo(
                    logo,
                    Modifier.size(46.dp).graphicsLayer {
                        val turn = (sky?.time ?: 0f) * 0.55f + index * 2 * PI.toFloat() / ORBIT.size + 0.7f + (1 - near.value) * 2.4f
                        val x = cos(turn) * 1.5f
                        val y = sin(turn) * 0.42f
                        val depth = sin(turn)
                        val far = radius() * (0.4f + 0.6f * near.value)
                        translationX = (x * TILT_COS + y * TILT_SIN) * far
                        translationY = (y * TILT_COS - x * TILT_SIN) * far
                        val grown = (0.86f + 0.2f * depth) * near.value
                        scaleX = grown
                        scaleY = grown
                        alpha = if ((depth >= 0) == front) (near.value * 1.6f).coerceAtMost(1f) else 0f
                    },
                )
            }
        }
    }
}

private val ORBIT = listOf(Logo.Solana, Logo.Bitcoin, Logo.Ethereum, Logo.Litecoin)
private const val TILT_COS = 0.956f
private const val TILT_SIN = 0.292f

@Composable
private fun Verdict() = Column(Modifier.clearAndSetSemantics { contentDescription = "Example: 1 ETH leaves, 1 stETH arrives" }, Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
    Rise("−1 ETH", Type.Display.copy(color = Tone.OnAccent.copy(alpha = 0.62f), fontSize = 28.sp), wait = 950)
    Rise("+1 stETH", Type.Display.copy(color = Tone.OnAccent, fontSize = 28.sp), wait = 1250)
}

@Composable
private fun ColumnScope.Opening(ready: Boolean, only: Pair<String, String>? = null) {
    val sky = LocalSky.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var index by rememberSaveable { mutableIntStateOf(0) }
    var held by remember { mutableStateOf(false) }
    var own by remember { mutableFloatStateOf(0f) }
    val scene = SCENES[index]
    val next = { index = (index + 1) % SCENES.size }
    LaunchedEffect(index, held, ready) {
        if (!ready || held || only != null || !lively()) return@LaunchedEffect
        delay(SCENE_MILLIS)
        next()
    }
    SkySlot(
        if (ready) scene.look else scene.look.copy(glow = 0f),
        Modifier.weight(1f).fillMaxWidth().onSizeChanged { own = min(it.width, it.height) * SHARE }.pointerInput(sky) {
            if (sky == null) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                held = true
                var covered = false
                drag(down.id) { change ->
                    val step = change.positionChange() / sky.radius.coerceAtLeast(1f)
                    change.consume()
                    val pulled = sky.pull.targetValue + step
                    scope.launch { sky.pull.snapTo(pulled) }
                    val near = (sky.look.moon + pulled).getDistance() < COVERED
                    if (near && !covered) {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        scope.launch { sky.shine(0f) }
                    }
                    covered = near
                }
                held = false
                scope.launch { sky.release() }
            }
        },
    ) {
        if (ready && only == null) Scenery(index) { own }
    }
    Column(Modifier.fillMaxWidth().heightIn(min = 184.dp).pointerInput(only) {
        if (only == null) awaitEachGesture {
            awaitFirstDown()
            next()
        }
    }) {
        if (ready) AnimatedContent(index, Modifier.fillMaxWidth(), { EnterTransition.None togetherWith fadeOut(tween(220)) + slideOutVertically(tween(260)) { -it / 14 } using null }, Alignment.BottomStart, "scene") { number ->
            Column {
                Rise(only?.first ?: SCENES[number].title, Poster, wait = 200)
                Gap(14)
                var here by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { here = true }
                Late(here, 460) { Label(only?.second ?: SCENES[number].text, style = Type.Body.copy(fontSize = 17.sp, lineHeight = 24.sp), color = Tone.Mute) }
            }
        }
    }
    Gap(24)
}

@Composable
private fun BoxScope.Scenery(index: Int, radius: () -> Float) {
    when (index) {
        1 -> Coins(radius)
        2 -> Verdict()
    }
}

@Composable
fun WelcomeScreen(model: AppModel, ready: Boolean) = Page {
    val lost = if (model.keyLost) "Restore\nyour wallet" to "The key stored in this phone is gone, so your PIN no longer works. Use your recovery phrase to get back in." else null
    Opening(ready, lost)
    Late(ready, 620) {
        Column {
            Pill("Create a wallet", model::startNew, primary = lost == null)
            Gap(8)
            Pill("I have a recovery phrase", model::startImport, primary = lost != null)
        }
    }
}

@Composable
fun IntroScreen(model: AppModel) = Page {
    Opening(ready = true)
    Pill("Back to settings", model::back, primary = false)
}

@Composable
fun MoonStep(step: Int, part: Float) = SkySlot(Phase.at(part, 0.9f), Modifier.size(44.dp).semantics { contentDescription = "Step $step of 3" }, 11.dp)

@Composable
fun OfferFingerprintScreen(model: AppModel) = Page {
    val activity = LocalActivity.current
    val secret = model.session?.secret ?: return@Page
    Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        SkySlot(Phase.Full, Modifier.size(260.dp), 74.dp) { Glyph(Icons.Fingerprint, 58.dp, Tone.Accent) }
        Gap(12)
        Headline("Unlock with your fingerprint?", align = TextAlign.Center)
        Gap(8)
        Label(if (secret.duress) "It opens the small wallet only. The main one always needs its PIN." else "Your PIN keeps working too.", color = Tone.Mute, align = TextAlign.Center)
    }
    Pill("Turn on fingerprint", { activity?.let { model.turnFingerprintOn(it, leave = true) } })
    Gap(8)
    Pill("Not now", model::skipFingerprint, primary = false)
}

@Composable
fun ReadyScreen(model: AppModel) = Page {
    val sky = LocalSky.current
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(Unit) {
        delay(520)
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        sky?.shine(0.3f)
        delay(1_500)
        model.openWallet()
    }
    Column(
        Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                model.openWallet()
            }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SkySlot(Phase.Full, Modifier.weight(1f).fillMaxWidth())
        Rise(if (model.restored) "Welcome back" else "Your wallet\nis ready", Poster.copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth(), 420, Alignment.CenterHorizontally)
        Gap(96)
    }
}
