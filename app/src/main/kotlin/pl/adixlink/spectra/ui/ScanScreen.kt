package pl.adixlink.spectra.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.Screen
import pl.adixlink.spectra.core.QrFound
import pl.adixlink.spectra.core.QrPoint
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

private const val GONE_AFTER = 700L
private const val COMPLAINT_STAYS = 4_000L
private const val BLOOM = 1_250
private const val BLOOM_AFTER = 200
private const val TICK_AT = 1_100L

private class Aim {
    var held by mutableStateOf<String?>(null)
    var corners by mutableStateOf<List<Offset>>(emptyList())
    var target = emptyList<Offset>()
    var seenAt = 0L
    val lock = Animatable(0f)
    val ring = Animatable(0f)
    val shake = Animatable(1f)
    var swarm by mutableStateOf<Swarm?>(null)
    val bloom = Animatable(0f)
    val leave = Animatable(0f)
    var squares = emptyList<QrPoint>()
    var across = 1

    fun see(code: QrFound, points: List<Offset>, dots: () -> List<QrPoint>) {
        if (held == null) {
            corners = points
            squares = dots()
            across = code.cellsAcross
            held = code.text
        }
        if (held != code.text) return
        target = points
        seenAt = SystemClock.elapsedRealtime()
    }

    suspend fun follow() {
        var last = 0L
        while (true) withFrameNanos { now ->
            val pull = 1 - exp(-(now - last) / 1e9f * 16)
            last = now
            corners = corners.zip(target) { from, to -> lerp(from, to, pull) }
        }
    }
}

private fun Context.seesAllowed() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

@Composable
fun ScanScreen(model: AppModel) = BoxWithConstraints(Modifier.fillMaxSize().background(Tone.Ground)) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val lens = rememberLens()
    val aim = remember { Aim() }
    var allowed by remember { mutableStateOf(context.seesAllowed()) }
    var refused by remember { mutableStateOf(false) }
    var complaint by remember { mutableStateOf<String?>(null) }
    var wrong by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        refused = !it
    }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    LifecycleResumeEffect(Unit) {
        if (context.seesAllowed()) {
            allowed = true
            refused = false
        }
        onPauseOrDispose {}
    }
    LaunchedEffect(aim.held) {
        val text = aim.held ?: return@LaunchedEffect
        complaint = null
        launch { aim.lock.animateTo(1f, spring(0.74f, 340f)) }
        val ring = launch { aim.ring.animateTo(1f, tween(420, 80, Glide)) }
        var next: (() -> Unit)? = null
        val answer = model.scanned(text) { next = it }
        val open = next
        if (open != null) {
            aim.swarm = Swarm(aim.squares, aim.across)
            val tick = launch {
                delay(TICK_AT)
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            }
            joinAll(tick, launch { aim.bloom.animateTo(1f, tween(BLOOM, BLOOM_AFTER, LinearEasing)) })
            if (model.screen != Screen.Scan) return@LaunchedEffect
            open()
            aim.leave.animateTo(1f, tween(340))
            return@LaunchedEffect
        }
        ring.join()
        if (model.screen != Screen.Scan) return@LaunchedEffect
        haptics.performHapticFeedback(HapticFeedbackType.Reject)
        complaint = answer
        wrong = true
        launch { aim.ring.animateTo(0f, tween(320, easing = Glide)) }
        launch {
            aim.shake.snapTo(0f)
            aim.shake.animateTo(1f, tween(460))
        }
        while (SystemClock.elapsedRealtime() - aim.seenAt < GONE_AFTER) delay(100)
        wrong = false
        aim.lock.animateTo(0f, tween(420, easing = Glide))
        aim.held = null
    }
    LaunchedEffect(aim.held != null) { if (aim.held != null) aim.follow() }
    LaunchedEffect(complaint, aim.held) {
        if (complaint == null || aim.held != null) return@LaunchedEffect
        delay(COMPLAINT_STAYS)
        complaint = null
    }

    val side = minOf(maxWidth * 0.7f, maxHeight * 0.42f)
    val middle = maxHeight * 0.42f
    val width = constraints.maxWidth.toFloat()
    val height = constraints.maxHeight.toFloat()
    val open by animateFloatAsState(if (lens.live || refused) 1f else 0f, tween(640, easing = Glide), label = "open")
    val tone by animateColorAsState(if (refused) Tone.Track else if (wrong) Tone.Down else Tone.Accent, label = "tone")

    if (allowed) LensView(lens, Modifier.fillMaxSize().graphicsLayer { alpha = open }.semantics { contentDescription = "Camera" }) { sight ->
        val points = sight.code.onScreen(sight.turn, width, height).map { Offset(it.x, it.y) }
        if (Rect(0f, 0f, width, height).contains(points.center())) aim.see(sight.code, points) { sight.code.cellsOnScreen(sight.turn, width, height) }
    }
    Reticle(aim, side, middle, { open }, { tone })
    if (refused) Box(Modifier.fillMaxWidth().padding(top = middle - 22.dp), Alignment.Center) { Glyph(Icons.Scan, 44.dp, Tone.Mute) }
    Words(
        complaint,
        if (refused) "Camera is off" else "Point at a code",
        if (refused) "Spectra needs the camera to read codes. Nothing is recorded." else model.scanHint,
        Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = middle + side / 2 + 34.dp).graphicsLayer { alpha = 1 - (aim.bloom.value * 5).coerceAtMost(1f) },
    )
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp)) {
        TopBar("Scan", model::back)
        if (refused) Pill(
            "Open settings",
            { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) },
            Modifier.align(Alignment.BottomCenter),
        )
        AnimatedVisibility(
            allowed && lens.live && lens.hasLight,
            Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
            enter = fadeIn(tween(300)) + scaleIn(tween(420, easing = Glide), 0.8f),
            exit = fadeOut() + scaleOut(),
        ) { LightButton(lens.lit) { lens.light(!lens.lit) } }
    }
}

@Composable
private fun LightButton(on: Boolean, onClick: () -> Unit) {
    val back by animateColorAsState(if (on) Tone.Ink else Tone.Surface, label = "light")
    val ink by animateColorAsState(if (on) Tone.Ground else Tone.Ink, label = "beam")
    Box(Modifier.press(role = Role.Switch, onClick = onClick).clip(CircleShape).background(back).size(64.dp), Alignment.Center) {
        Glyph(Icons.Light, 26.dp, ink, if (on) "Turn the light off" else "Turn the light on")
    }
}

@Composable
private fun Words(complaint: String?, title: String, note: String, modifier: Modifier) = AnimatedContent(
    complaint,
    modifier.semantics { liveRegion = LiveRegionMode.Polite },
    transitionSpec = { fadeIn(tween(260, 80)) + scaleIn(tween(320, 80, Glide), 0.96f) togetherWith fadeOut(tween(120)) },
    contentAlignment = Alignment.TopCenter,
    label = "words",
) { problem ->
    if (problem != null) Row(
        Modifier.panel(CardShape).padding(horizontal = 18.dp, vertical = 14.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Glyph(Icons.Warning, 20.dp, Tone.Down)
        Label(problem, Modifier.weight(1f, fill = false))
    } else Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Label(title, style = Type.Figure, align = TextAlign.Center)
        Label(note, color = Tone.Soft, align = TextAlign.Center)
    }
}

@Composable
private fun Reticle(aim: Aim, side: Dp, middle: Dp, open: () -> Float, tone: () -> Color) {
    val breath by rememberInfiniteTransition("reticle").animateFloat(0f, 1f, infiniteRepeatable(tween(1900, easing = Glide), RepeatMode.Reverse), "breath")
    Canvas(Modifier.fillMaxSize()) {
        val shown = open()
        val lock = aim.lock.value
        val held = lock.coerceIn(0f, 1f)
        val ring = aim.ring.value
        val sway = sin(aim.shake.value * PI.toFloat() * 5) * (1 - aim.shake.value) * 9.dp.toPx()
        val half = side.toPx() / 2 * (0.8f + 0.2f * shown) * (1 - 0.025f * breath * (1 - held))
        val center = Offset(size.width / 2, middle.toPx())
        val rest = listOf(Offset(-half, -half), Offset(half, -half), Offset(half, half), Offset(-half, half)).map { center + it }
        val code = if (aim.corners.isEmpty()) rest else aim.corners.spread(16.dp.toPx())
        val frame = rest.zip(code) { from, to -> lerp(from, to, lock) + Offset(sway, 0f) }
        val curve = (40 - 24 * held).dp.toPx()
        val window = frame.outline(curve)
        val bloom = aim.bloom.value
        val cover = (bloom * 5).coerceAtMost(1f)
        val gone = ((bloom - 0.2f) * 4).coerceIn(0f, 1f)
        val veil = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            addPath(window)
        }
        val shade = 1 - 0.3f * shown + 0.14f * held * shown
        drawPath(veil, Color.Black.copy(alpha = shade + (0.92f - shade).coerceAtLeast(0f) * cover))
        if (ring > 0f) drawPath(window, tone().copy(alpha = 0.2f * ring * (1 - cover)))
        if (cover > 0f) drawPath(window, Color.Black.copy(alpha = 0.92f * cover))
        drawPath(frame.brackets(curve, 0.2f + 0.3f * ring), tone(), shown * (1 - gone), Stroke((5 - held).dp.toPx(), cap = StrokeCap.Round))
        if (bloom > 0f && aim.corners.size == 4) aim.swarm?.draw(this, aim.corners, center, side.toPx() * 0.4f, bloom, aim.leave.value)
    }
}

private fun List<Offset>.center() = reduce { sum, point -> sum + point } / size.toFloat()

private fun List<Offset>.spread(by: Float): List<Offset> {
    val center = center()
    return map { point -> (point - center).let { point + it * (by / it.getDistance().coerceAtLeast(1f)) } }
}

private fun Path.bend(corner: Offset, from: Offset, to: Offset, curve: Float, reach: Float, joined: Boolean) {
    val back = from - corner
    val ahead = to - corner
    val turn = minOf(curve, back.getDistance() * reach, ahead.getDistance() * reach)
    val start = corner + back * (turn / back.getDistance().coerceAtLeast(1f))
    val end = corner + ahead * (turn / ahead.getDistance().coerceAtLeast(1f))
    if (joined) lineTo(start.x, start.y) else {
        val far = corner + back * reach
        moveTo(far.x, far.y)
        lineTo(start.x, start.y)
    }
    val one = lerp(start, corner, 0.55f)
    val two = lerp(end, corner, 0.55f)
    cubicTo(one.x, one.y, two.x, two.y, end.x, end.y)
    if (!joined) {
        val far = corner + ahead * reach
        lineTo(far.x, far.y)
    }
}

private fun List<Offset>.outline(curve: Float) = Path().also { path ->
    val start = lerp(last(), first(), 0.5f)
    path.moveTo(start.x, start.y)
    forEachIndexed { i, corner -> path.bend(corner, this[(i + 3) % 4], this[(i + 1) % 4], curve, 0.5f, true) }
    path.close()
}

private fun List<Offset>.brackets(curve: Float, reach: Float) = Path().also { path ->
    forEachIndexed { i, corner -> path.bend(corner, this[(i + 3) % 4], this[(i + 1) % 4], curve, reach, false) }
}
