package pl.adixlink.spectra

import pl.adixlink.spectra.ui.Festive
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import pl.adixlink.spectra.ui.ConnectApp

class ConnectActivity : ComponentActivity() {
    private val model: ConnectModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        super.onCreate(savedInstanceState)
        window.setHideOverlayWindows(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setRecentsScreenshotEnabled(false)
        Festive.on = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("festive", false)
        setContent { ConnectApp(model, ::finish) }
        if (savedInstanceState == null) begin(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        begin(intent)
    }

    private fun begin(opened: Intent) {
        val uri = opened.data?.takeIf { it.scheme == SCHEME && (opened.action == null || opened.action == Intent.ACTION_VIEW) } ?: return finish()
        model.begin(uri, caller())
    }

    private fun caller(): String? {
        val name = callingPackage ?: return null
        return try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(name, 0)).toString().take(40)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !isFinishing) {
            model.end()
            finish()
        }
    }

    private companion object {
        const val SCHEME = "solana-wallet"
    }
}
