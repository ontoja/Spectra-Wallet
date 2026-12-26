package pl.adixlink.spectra.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.NoiseFlow
import pl.adixlink.spectra.NoiseStage
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

private val Bold = Type.Display.copy(fontSize = 38.sp, lineHeight = 42.sp, letterSpacing = (-0.03).em)

private const val HELD = 56f
private const val MOTES = 110

@Composable
fun CameraNoiseScreen(model: AppModel) = Page {
    val flow = model.noising ?: return@Page
    val context = LocalContext.current
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val sky = LocalSky.current
    val stage = flow.stage
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        refused = !it
        if (it) flow.begin()
    }
    val part by animateFloatAsState(flow.part, spring(1f, 60f), label = "part")
    val gathering = stage == NoiseStage.Gather || stage == NoiseStage.Done

    LifecycleResumeEffect(flow) {
        flow.resume()
        onPauseOrDispose { flow.pause() }
    }
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(flow.specks) {
        val old = sky?.specks ?: return@LaunchedEffect
        sky.specks = FloatArray(flow.specks.size) { old.getOrElse(it) { 0f } * 0.5f + flow.specks[it] * 0.5f }
    }
    LaunchedEffect(stage) {
        if (sky == null) return@LaunchedEffect
        when (stage) {
            NoiseStage.Gather -> {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                sky.settle.snapTo(0f)
                sky.grain.animateTo(1f, tween(900))
            }
            NoiseStage.Done -> {
                launch { sky.settle.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
                delay(520)
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                launch { sky.grain.animateTo(0f, tween(700)) }
                sky.shine(0.3f)
            }
            else -> sky.grain.animateTo(0f, tween(400))
        }
    }

    TopBar("Camera noise", model::back)
    Box(Modifier.weight(1f).fillMaxWidth()) {
        SkySlot(
            if (gathering) Phase.at(0.18f + 0.82f * part).copy(millis = 0) else if (stage == NoiseStage.Failed) Phase.Logo.copy(glow = 0.5f) else Phase.Logo.copy(glow = 0.7f, millis = 700),
            Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(if (gathering || stage == NoiseStage.Failed) 1f else 0.56f),
        )
        Table(stage)
    }
    Column(Modifier.fillMaxWidth().heightIn(min = 172.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        AnimatedContent(if (refused && stage == NoiseStage.Offer) null else stage, Modifier.fillMaxWidth(), { EnterTransition.None togetherWith fadeOut(tween(180)) using null }, label = "words") { now ->
            Column {
                Rise(title(now), Bold)
                Gap(12)
                Label(note(now), style = Type.Body.copy(fontSize = 17.sp, lineHeight = 24.sp), color = Tone.Mute)
            }
        }
    }
    Gap(18)
    Column(Modifier.fillMaxWidth().heightIn(min = 124.dp), Arrangement.Bottom) {
        when (stage) {
            NoiseStage.Offer -> {
                if (refused) Pill("Open settings", { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) })
                else Pill("Read the noise", { if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) flow.begin() else ask.launch(Manifest.permission.CAMERA) })
                Gap(8)
                Pill("Skip", model::finishNoise, primary = false)
            }
            NoiseStage.Lay, NoiseStage.Gather -> Pill("Skip", model::finishNoise, primary = false)
            NoiseStage.Done -> Pill("Get my words", model::finishNoise)
            NoiseStage.Failed -> Pill("Continue without it", model::finishNoise)
        }
    }
    LifecycleResumeEffect(refused) {
        if (refused && context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) refused = false
        onPauseOrDispose {}
    }
}

private fun title(stage: NoiseStage?) = when (stage) {
    null -> "No access\nto the camera"
    NoiseStage.Offer -> "Add your\ncamera’s noise"
    NoiseStage.Lay -> "Lay it down,\nscreen up"
    NoiseStage.Gather -> "Reading\nthe noise"
    NoiseStage.Done -> "Mixed in.\nPick it up."
    NoiseStage.Failed -> "Nothing\nto read here"
}

private fun note(stage: NoiseStage?) = when (stage) {
    null -> "Allow the camera in settings, or skip this. Your words are safe without it."
    NoiseStage.Offer -> "In the dark, a camera still makes tiny random errors. Spectra can mix them into your recovery phrase. It’s optional, and no picture is saved."
    NoiseStage.Lay -> "The table should cover the camera. If light still gets in, put your finger over it."
    NoiseStage.Gather -> "Leave it still for a few seconds."
    NoiseStage.Done -> "The noise joins the phone’s own randomness, so your words depend on both."
    NoiseStage.Failed -> "This camera doesn’t give enough noise. Your words are safe without it."
}

@Composable
private fun Table(stage: NoiseStage) {
    val shown by animateFloatAsState(if (stage == NoiseStage.Offer || stage == NoiseStage.Lay) 1f else 0f, tween(420), label = "table")
    val demo = remember { Animatable(HELD) }
    val real = if (stage == NoiseStage.Lay) tilt() else null
    LaunchedEffect(stage) {
        if (stage != NoiseStage.Offer) return@LaunchedEffect
        if (!lively()) return@LaunchedEffect demo.snapTo(14f)
        while (true) {
            demo.animateTo(HELD, tween(1100, 300, FastOutSlowInEasing))
            demo.animateTo(0f, tween(1500, 700, FastOutSlowInEasing))
            delay(1_400)
        }
    }
    val angle by animateFloatAsState(real ?: demo.value, spring(0.9f, if (real == null) 10_000f else 160f), label = "angle")
    if (shown > 0f) Canvas(Modifier.fillMaxSize()) { table(angle.coerceIn(0f, 74f), shown) }
}

@Composable
private fun tilt(): Float {
    val context = LocalContext.current
    var angle by remember { mutableFloatStateOf(HELD) }
    LifecycleResumeEffect(Unit) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val gravity = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                angle = atan2(hypot(event.values[0], event.values[1]), event.values[2]) * 180f / PI.toFloat()
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (gravity != null) sensors.registerListener(listener, gravity, SensorManager.SENSOR_DELAY_GAME)
        onPauseOrDispose { sensors.unregisterListener(listener) }
    }
    return angle
}

private fun DrawScope.table(angle: Float, shown: Float) {
    val long = min(size.width * 0.58f, 210.dp.toPx())
    val thick = 13.dp.toPx()
    val floor = size.height - 34.dp.toPx() + (1 - shown) * 60.dp.toPx()
    val pivot = Offset((size.width - long) / 2, floor)
    val turn = angle * PI.toFloat() / 180f
    val lens = long * 0.86f
    val eye = pivot + Offset(cos(turn), -sin(turn)) * lens
    val reach = min(lens * tan(turn), 150.dp.toPx())
    if (reach > 1f) {
        val out = Offset(sin(turn), cos(turn))
        val side = Offset(cos(turn), -sin(turn))
        val wide = 5.dp.toPx() + reach * 0.34f
        val end = eye + out * reach
        val beam = Path().apply {
            moveTo(eye.x - side.x * 5.dp.toPx(), eye.y - side.y * 5.dp.toPx())
            lineTo(eye.x + side.x * 5.dp.toPx(), eye.y + side.y * 5.dp.toPx())
            lineTo(end.x + side.x * wide, min(end.y + side.y * wide, floor))
            lineTo(end.x - side.x * wide, min(end.y - side.y * wide, floor))
            close()
        }
        drawPath(beam, Tone.Accent, 0.2f * shown)
    }
    drawLine(Tone.Track, Offset(size.width * 0.08f, floor + 1.5.dp.toPx()), Offset(size.width * 0.92f, floor + 1.5.dp.toPx()), 3.dp.toPx(), StrokeCap.Round, alpha = shown)
    rotate(-angle, pivot) {
        val body = Offset(pivot.x, pivot.y - thick)
        val round = CornerRadius(6.dp.toPx())
        drawRoundRect(Tone.Raised, body, Size(long, thick), round, alpha = shown)
        drawRoundRect(Tone.Soft, body, Size(long, thick), round, Stroke(2.dp.toPx()), alpha = shown)
        drawLine(Tone.Accent, body + Offset(10.dp.toPx(), 0f), body + Offset(long - 10.dp.toPx(), 0f), 3.dp.toPx(), StrokeCap.Round, alpha = shown)
        drawCircle(lerp(Tone.Accent, Tone.Track, (1 - angle / 20f).coerceIn(0f, 1f)), 4.5.dp.toPx(), Offset(pivot.x + lens, pivot.y - 2.dp.toPx()), shown)
    }
}

private fun dice(number: Int): Float {
    val value = sin(number * 127.1f + 11.7f) * 43758.547f
    return value - kotlin.math.floor(value)
}

internal fun DrawScope.grain(sky: Sky, center: Offset, radius: Float, moon: Offset, cover: Float, strength: Float) {
    val specks = sky.specks
    val side = NoiseFlow.SPECKS
    if (specks.size < side * side) return
    val out = sky.settle.value
    val cell = 2 * cover / side
    for (row in 0 until side) for (column in 0 until side) {
        val at = Offset((column + 0.5f) * cell - cover, (row + 0.5f) * cell - cover)
        val far = at.getDistance()
        if (far > cover * 0.95f) continue
        val value = specks[row * side + column]
        val moved = at * (1 + out * (radius / far.coerceAtLeast(cell * 0.5f) - 1))
        val color = lerp(Tone.AccentDeep, Color.White, (value * 1.15f - 0.3f).coerceIn(0f, 1f))
        drawCircle(color, cell * (0.1f + 0.27f * value), moon + moved, (0.16f + 0.84f * value) * strength * (1 - out * 0.6f))
    }
    if (!lively()) return
    for (i in 0 until MOTES) {
        val life = (sky.time * (0.16f + 0.14f * dice(i)) + dice(i + 500)) % 1f
        val near = life * life * (3 - 2 * life)
        val turn = (dice(i + 900) * 2 + near * 0.55f) * PI.toFloat()
        val far = radius * (2.7f - 1.68f * near)
        val bright = 0.35f + 0.65f * specks[(i * 37) % specks.size]
        drawCircle(lerp(Tone.Accent, Color.White, near * 0.6f), (1f + 1.5f * dice(i + 77)).dp.toPx() * (1 - near * 0.4f), center + Offset(cos(turn), sin(turn)) * far, sin(life * PI.toFloat()) * bright * strength * (1 - out))
    }
}
