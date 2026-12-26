package pl.adixlink.spectra

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.HttpFailure
import pl.adixlink.spectra.core.LoginLink
import pl.adixlink.spectra.core.LoginPayout
import pl.adixlink.spectra.core.LoginRefusal
import pl.adixlink.spectra.core.LoginRefused
import pl.adixlink.spectra.core.LoginRequest
import pl.adixlink.spectra.core.Logins

fun LoginRefusal.explain(): String = when (this) {
    LoginRefusal.UnknownPage -> "Spectra does not know this sign-in page."
    LoginRefusal.OtherNetwork -> "This sign-in is for the other Spectra app."
    LoginRefusal.NeedsUpdate -> "This sign-in needs a newer Spectra."
    LoginRefusal.Ended -> "This sign-in has ended. Show a new code and scan it."
    LoginRefusal.Suspicious -> "Spectra can’t trust this sign-in page’s answer. Nothing was signed."
}

class LoginFlow(private val logins: Logins, val link: LoginLink, val address: String, private val owned: (Chain) -> String?, val fromBrowser: Boolean, private val scope: CoroutineScope) {
    private var work: Job? = null
    private var endsAt = 0L

    var request by mutableStateOf<LoginRequest?>(null)
        private set
    var payouts by mutableStateOf<List<LoginPayout>>(emptyList())
        private set
    var trouble by mutableStateOf<PayTrouble?>(null)
        private set
    var signing by mutableStateOf(false)
        private set
    var done by mutableStateOf(false)
        private set

    val ready: Boolean get() = request != null && trouble == null && !signing && !done

    init {
        load()
    }

    fun load() {
        work?.cancel()
        request = null
        payouts = emptyList()
        trouble = null
        work = scope.launch {
            attempt {
                val found = logins.open(link)
                endsAt = SystemClock.elapsedRealtime() + found.millisLeft
                payouts = found.payouts(owned)
                request = found
            }
        }
    }

    fun start(): Boolean {
        if (!ready) return false
        if (SystemClock.elapsedRealtime() >= endsAt) {
            trouble = PayTrouble(LoginRefusal.Ended.explain(), again = false)
            return false
        }
        signing = true
        return true
    }

    suspend fun submit(privateKey: ByteArray) {
        val asked = request ?: return
        attempt {
            logins.approve(asked, address, privateKey, payouts)
            done = true
        }
        signing = false
    }

    fun close() {
        work?.cancel()
    }

    private suspend fun attempt(step: suspend () -> Unit) = try {
        step()
    } catch (refused: LoginRefused) {
        trouble = PayTrouble(refused.refusal.explain(), again = false)
    } catch (failure: IOException) {
        trouble = PayTrouble(if ((failure as? HttpFailure)?.status == 400) "The page did not accept this wallet’s signature." else "Can’t reach the sign-in page. Check your connection.", again = true)
    }
}
