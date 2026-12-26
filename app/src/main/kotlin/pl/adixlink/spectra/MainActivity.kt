package pl.adixlink.spectra

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import pl.adixlink.spectra.ui.SpectraApp

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()
    private var splashed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        super.onCreate(savedInstanceState)
        window.setHideOverlayWindows(true)
        setRecentsScreenshotEnabled(false)
        splashScreen.setOnExitAnimationListener { splash ->
            val end = (splash.iconAnimationStart?.toEpochMilli() ?: 0L) + (splash.iconAnimationDuration?.toMillis() ?: 0L)
            val wait = (end - System.currentTimeMillis()).coerceIn(0L, SPLASH_WAIT)
            if (model.screen == Screen.Welcome) {
                splash.animate().alpha(0f).setStartDelay(wait).setDuration(HANDOFF).withEndAction {
                    splash.remove()
                    splashed = true
                }.start()
                return@setOnExitAnimationListener
            }
            splash.iconView?.animate()?.alpha(0f)?.scaleX(0.9f)?.scaleY(0.9f)?.setStartDelay(wait)?.setDuration(ICON_FADE)?.start()
            splash.animate().alpha(0f).setStartDelay(wait + ICON_FADE / 2).setDuration(SPLASH_FADE).withEndAction { splash.remove() }.start()
        }
        if (savedInstanceState != null) splashed = true
        window.decorView.postDelayed({ splashed = true }, SPLASH_LIMIT)
        setContent { SpectraApp(model, splashed) }
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) openLink(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    private fun openLink(opened: Intent) {
        val data = opened.data?.takeIf { opened.action == Intent.ACTION_VIEW && it.scheme == "spectra" && (it.host == "pay" || it.host == "login") && it.isHierarchical } ?: return
        val request = data.getQueryParameter("request").orEmpty().take(MAX_LINK)
        if (data.host == "login") model.openLogin(request) else model.openPayment(request)
    }

    override fun onStart() {
        super.onStart()
        model.returned()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) model.left()
    }

    private companion object {
        const val MAX_LINK = 500
        const val SPLASH_WAIT = 1_000L
        const val SPLASH_FADE = 240L
        const val ICON_FADE = 160L
        const val HANDOFF = 120L
        const val SPLASH_LIMIT = 2_500L
    }
}
