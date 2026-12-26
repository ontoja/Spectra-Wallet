package pl.adixlink.spectra.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import pl.adixlink.spectra.Screen

val Glide = CubicBezierEasing(0.2f, 0f, 0f, 1f)

data class Place(val screen: Screen, val depth: Int)

@OptIn(ExperimentalSharedTransitionApi::class)
class Stage(val screen: Screen, val from: Screen, val shared: SharedTransitionScope, val visible: AnimatedVisibilityScope) {
    val unlocked: Boolean get() = screen == Screen.Wallet && (from == Screen.Unlock || from == Screen.Ready)
}

val LocalStage = compositionLocalOf<Stage?> { null }

fun AnimatedContentTransitionScope<Place>.travel(): ContentTransform {
    val from = initialState.screen
    val to = targetState.screen
    val tabs = TABS.indexOf(from) to TABS.indexOf(to)
    val side = if (tabs.first >= 0 && tabs.second >= 0) (if (tabs.second < tabs.first) -1 else 1) else if (targetState.depth < initialState.depth || to == Screen.Wallet) -1 else 1
    return when {
        from == Screen.Unlock && to == Screen.Wallet -> EnterTransition.None togetherWith ExitTransition.None
        from == Screen.Ready && to == Screen.Wallet -> EnterTransition.None togetherWith fadeOut(tween(260))
        to == Screen.Ready -> fadeIn(tween(300)) togetherWith fadeOut(tween(200))
        to == Screen.Unlock -> fadeIn(tween(240)) togetherWith fadeOut(tween(120))
        to == Screen.SendResult || to == Screen.SwapResult || to == Screen.CashResult || to == Screen.StakeResult -> fadeIn(tween(320, 80)) + scaleIn(tween(420, easing = Glide), 0.92f) togetherWith fadeOut(tween(140))
        to == Screen.PayResult -> (if (from == Screen.Pay) EnterTransition.None else fadeIn(tween(220))) togetherWith fadeOut(tween(300))
        to is Screen.Asset && targetState.depth > initialState.depth -> slideInVertically(tween(440, easing = Glide)) { it } togetherWith fadeOut(tween(300, 140), 0.5f)
        from is Screen.Asset && targetState.depth < initialState.depth -> (fadeIn(tween(200), 0.5f) togetherWith slideOutVertically(tween(320, easing = Glide)) { it }).apply { targetContentZIndex = -1f }
        else -> fadeIn(tween(240, 60)) + slideInHorizontally(tween(380, easing = Glide)) { side * it / 6 } togetherWith
            fadeOut(tween(150)) + slideOutHorizontally(tween(260, easing = Glide)) { -side * it / 12 }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.shared(key: String): Modifier {
    val stage = LocalStage.current ?: return this
    return with(stage.shared) {
        this@shared.sharedElement(rememberSharedContentState(key), stage.visible, boundsTransform = { _, _ -> spring(0.86f, 260f) })
    }
}

@Composable
fun Modifier.arrive(step: Int): Modifier {
    val stage = LocalStage.current?.takeIf { it.unlocked } ?: return this
    val shown by stage.visible.transition.animateFloat({ tween(520, 140 + step * 60, Glide) }, "arrive") { if (it == EnterExitState.PreEnter) 0f else 1f }
    return graphicsLayer {
        alpha = shown
        translationY = (1 - shown) * 44.dp.toPx()
    }
}

@Composable
fun Modifier.leave(distance: Int): Modifier {
    val stage = LocalStage.current?.takeIf { it.screen == Screen.Unlock } ?: return this
    val left by stage.visible.transition.animateFloat({ tween(260, easing = Glide) }, "leave") { if (it == EnterExitState.PostExit) 1f else 0f }
    return graphicsLayer {
        alpha = 1 - left
        translationY = left * distance.dp.toPx()
    }
}

fun Modifier.deaf(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}
