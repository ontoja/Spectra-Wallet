package pl.adixlink.spectra.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.RuntimeShader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import pl.adixlink.spectra.PinUse
import pl.adixlink.spectra.Screen
import kotlin.math.hypot
import kotlin.math.min

data class Look(val moon: Offset, val cover: Float = 0.9286f, val glow: Float = 1f, val millis: Int = 900)

object Phase {
    private val From = Offset(0.768f, -0.64f)
    val Logo = Look(Offset(0.343f, -0.2857f))
    val Full = Look(Offset.Zero, 1.012f)
    val Lit = Look(Offset(-2.5f, 2.1f), glow = 0.8f)

    fun at(part: Float, glow: Float = 1f): Look {
        val done = part.coerceIn(0f, 1f)
        return Look(From * (1.5f * (1 - done)), 0.93f + 0.082f * done, glow, 520)
    }
}

class Sky {
    internal var look by mutableStateOf(Phase.Logo.copy(glow = 0f))
    internal var center by mutableStateOf(Offset.Unspecified)
    internal var radius by mutableFloatStateOf(0f)
    internal val pull = Animatable(Offset.Zero, Offset.VectorConverter)
    internal var lean by mutableStateOf(Offset.Zero)
    val flare = Animatable(0f)
    internal val moon = Animatable(Phase.Logo.moon, Offset.VectorConverter)
    internal val grain = Animatable(0f)
    internal val settle = Animatable(0f)
    internal var specks by mutableStateOf(FloatArray(0))
    var time by mutableFloatStateOf(0f)
        internal set
}

val LocalSky = compositionLocalOf<Sky?> { null }

fun lively(): Boolean = ValueAnimator.areAnimatorsEnabled()

internal val Screen.starry: Boolean
    get() = this == Screen.ChoosePin(PinUse.New) || this in listOf(Screen.Welcome, Screen.Intro, Screen.CameraNoise, Screen.NewPhrase, Screen.CheckPhrase, Screen.Import, Screen.OfferFingerprint, Screen.Ready)

@Composable
fun SkySlot(look: Look, modifier: Modifier = Modifier, radius: Dp = Dp.Unspecified, most: Dp = Dp.Infinity, content: @Composable BoxScope.() -> Unit = {}) {
    val sky = LocalSky.current
    val stage = LocalStage.current
    val live by rememberUpdatedState(stage == null || stage.visible.transition.targetState == EnterExitState.Visible)
    val fixed = with(LocalDensity.current) { if (radius.isSpecified) radius.toPx() else 0f }
    val limit = with(LocalDensity.current) { most.toPx() }
    SideEffect { if (live) sky?.look = look }
    Box(
        modifier.onGloballyPositioned {
            if (!live || sky == null) return@onGloballyPositioned
            val bounds = it.boundsInRoot()
            sky.center = bounds.center
            sky.radius = if (fixed > 0) fixed else min(min(bounds.width, bounds.height) * SHARE, limit)
        },
        Alignment.Center,
        content = content,
    )
}

@Composable
fun SkyLayer(sky: Sky, screen: Screen, from: Screen, waiting: Boolean) {
    val density = LocalDensity.current
    val shown = remember { Animatable(0f) }
    val place = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val radius = remember { Animatable(0f) }
    val moon = sky.moon
    val cover = remember { Animatable(Phase.Logo.cover) }
    val glow = remember { Animatable(0f) }
    val burst = remember { Animatable(0f) }
    var size by remember { mutableStateOf(Size.Zero) }
    val on = screen.starry
    val leaving = screen == Screen.Wallet && from == Screen.Ready

    LaunchedEffect(on, leaving) {
        if (on) {
            burst.snapTo(0f)
            if (screen == Screen.Welcome && waiting) shown.snapTo(1f) else shown.animateTo(1f, tween(320))
        } else if (leaving) coroutineScope {
            launch { burst.animateTo(1f, tween(1100, easing = FastOutSlowInEasing)) }
            launch { shown.animateTo(0f, tween(700, 400)) }
        } else shown.animateTo(0f, tween(200))
        if (!on) {
            radius.snapTo(0f)
            sky.flare.snapTo(0f)
        }
    }
    LaunchedEffect(sky.center, sky.radius, waiting, size, on) {
        if (!on || size == Size.Zero) return@LaunchedEffect
        if (waiting) {
            val icon = with(density) { SPLASH_ICON.toPx() } / 108f
            place.snapTo(Offset(size.width / 2 + 3 * icon, size.height / 2 - 2 * icon))
            radius.snapTo(21 * icon)
            return@LaunchedEffect
        }
        if (!sky.center.isSpecified || sky.radius <= 0f) return@LaunchedEffect
        if (radius.value == 0f) {
            place.snapTo(sky.center)
            radius.snapTo(sky.radius)
            return@LaunchedEffect
        }
        launch { place.animateTo(sky.center, spring(0.86f, 90f)) }
        launch { radius.animateTo(sky.radius, spring(0.9f, if (sky.radius < radius.value * 0.5f) 420f else 90f)) }
    }
    LaunchedEffect(sky.look, waiting) {
        if (waiting) return@LaunchedEffect
        val look = sky.look
        launch { moon.animateTo(look.moon, tween(look.millis, easing = FastOutSlowInEasing)) }
        launch { cover.animateTo(look.cover, tween(look.millis, easing = FastOutSlowInEasing)) }
    }
    LaunchedEffect(sky.look.glow, waiting) {
        if (!waiting) glow.animateTo(sky.look.glow, tween(maxOf(sky.look.millis, 700)))
    }
    if (!on && !leaving && shown.value == 0f) return
    if (lively()) LaunchedEffect(Unit) {
        var last = 0L
        while (true) withInfiniteAnimationFrameMillis { now ->
            if (last > 0) sky.time += (now - last).coerceAtMost(64) / 1000f
            last = now
        }
    }
    if (screen == Screen.Welcome || screen == Screen.Intro || screen == Screen.Ready) Lean(sky)

    val shader = remember { RuntimeShader(ECLIPSE) }
    val brush = remember(shader) { ShaderBrush(shader) }
    Canvas(Modifier.fillMaxSize().onSizeChanged { size = Size(it.width.toFloat(), it.height.toFloat()) }) {
        val grown = radius.value * (1 + burst.value * 5)
        if (grown <= 0f || shown.value <= 0f) return@Canvas
        val middle = place.value
        val at = moon.value + sky.pull.value + sky.lean
        shader.setFloatUniform("c", middle.x, middle.y)
        shader.setFloatUniform("r", grown)
        shader.setFloatUniform("m", at.x, at.y)
        shader.setFloatUniform("mr", cover.value)
        shader.setFloatUniform("glow", glow.value * (1 - burst.value))
        shader.setFloatUniform("flare", sky.flare.value)
        shader.setFloatUniform("t", sky.time)
        val reach = grown * REACH
        val left = (middle.x - reach).coerceAtLeast(0f)
        val top = (middle.y - reach).coerceAtLeast(0f)
        val right = (middle.x + reach).coerceAtMost(this.size.width)
        val bottom = (middle.y + reach).coerceAtMost(this.size.height)
        if (right > left && bottom > top) drawRect(brush, Offset(left, top), Size(right - left, bottom - top), shown.value)
        if (sky.grain.value > 0f) grain(sky, middle, grown, middle + at * grown, grown * cover.value, sky.grain.value * shown.value)
    }
}

@Composable
private fun Lean(sky: Sky) {
    val context = LocalContext.current
    LifecycleResumeEffect(sky) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val gravity = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val listener = object : SensorEventListener {
            private var rest = Offset.Unspecified

            override fun onSensorChanged(event: SensorEvent) {
                val now = Offset(event.values[0], -event.values[1]) / SensorManager.GRAVITY_EARTH
                val before = if (rest.isSpecified) rest else now
                rest = before + (now - before) * 0.01f
                val turned = (now - rest) * 0.5f
                val far = hypot(turned.x, turned.y)
                val wanted = if (far > LEAN) turned * (LEAN / far) else turned
                sky.lean += (wanted - sky.lean) * 0.12f
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (gravity != null && lively()) sensors.registerListener(listener, gravity, SensorManager.SENSOR_DELAY_GAME)
        onPauseOrDispose {
            sensors.unregisterListener(listener)
            sky.lean = Offset.Zero
        }
    }
}

suspend fun Sky.shine(rest: Float) {
    flare.animateTo(1f, tween(260))
    flare.animateTo(rest, tween(900))
}

suspend fun Sky.release() = pull.animateTo(Offset.Zero, spring(0.5f, Spring.StiffnessVeryLow))

internal const val SHARE = 0.32f
private const val REACH = 2.9f
private const val LEAN = 0.12f
private val SPLASH_ICON = 288.dp

private const val ECLIPSE = """
uniform float2 c;
uniform float r;
uniform float2 m;
uniform float mr;
uniform float glow;
uniform float flare;
uniform float t;

float hash(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + float2(1, 0)), f.x), mix(hash(i + float2(0, 1)), hash(i + float2(1, 1)), f.x), f.y);
}

float cloud(float2 p) {
    return noise(p) * 0.55 + noise(p * 2.03 + 17.1) * 0.29 + noise(p * 4.11 + 5.3) * 0.16;
}

half4 main(float2 p) {
    float2 uv = (p - c) / r;
    float d = length(uv);
    float2 dir = uv / max(d, 0.0001);
    float soft = 1.2 / r;
    float disc = 1.0 - smoothstep(1.0 - soft, 1.0 + soft, d);
    float moon = 1.0 - smoothstep(mr - soft, mr + soft, length(uv - m));
    float off = length(m);
    float total = 1.0 - smoothstep(0.0, 0.8, off);
    float2 lit = off > 0.001 ? -m / off : float2(0.0);
    float side = mix(1.0, 0.3 + 0.7 * smoothstep(-0.9, 0.9, dot(dir, lit)), smoothstep(0.0, 0.4, off) * (1.0 - smoothstep(1.4, 2.2, off)));

    float h = max(d - 1.0, 0.0);
    float wide = cloud(dir * 2.3 + float2(t * 0.07, -t * 0.05) + 9.0);
    float fine = cloud(dir * 8.0 + float2(-t * 0.11, t * 0.09) + h * 0.5 + 31.0);
    float reach = 0.08 + 0.62 * wide * wide;
    float light = exp(-h * 13.0) * 0.8 + exp(-h / reach) * (0.12 + 0.95 * fine) * 0.62 + exp(-h * 70.0) * 0.5 * total;
    light *= side * glow * mix(0.5, 1.0, total) * (1.0 - smoothstep(1.5, 2.8, d)) * (1.0 - disc) * (1.0 - moon);

    float2 q = uv - float2(0.768, -0.64);
    float q2 = dot(q, q);
    float gem = flare * (exp(-q2 * 160.0) * 1.3 + exp(-sqrt(q2) * 5.5) * 0.5);

    float3 deep = float3(0.36, 0.20, 0.82);
    float3 violet = float3(0.694, 0.549, 1.0);
    float3 hot = float3(0.96, 0.93, 1.0);
    float sum = light + gem;
    float3 tint = mix(deep, violet, clamp(sum * 1.7, 0.0, 1.0));
    tint = mix(tint, hot, clamp((sum - 0.5) * 1.5, 0.0, 1.0));
    float body = disc * (1.0 - moon);
    float3 color = violet * body + tint * sum + (hash(p) - 0.5) / 200.0 * step(0.004, sum);
    return half4(half3(clamp(color, 0.0, 1.0)), 1.0);
}
"""
