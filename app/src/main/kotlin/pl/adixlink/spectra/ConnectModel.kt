package pl.adixlink.spectra

import android.app.Activity
import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.solana.mobilewalletadapter.common.ProtocolContract
import com.solana.mobilewalletadapter.walletlib.association.AssociationUri
import com.solana.mobilewalletadapter.walletlib.association.LocalAssociationUri
import com.solana.mobilewalletadapter.walletlib.authorization.AuthIssuerConfig
import com.solana.mobilewalletadapter.walletlib.protocol.MobileWalletAdapterConfig
import com.solana.mobilewalletadapter.walletlib.scenario.AuthorizeRequest
import com.solana.mobilewalletadapter.walletlib.scenario.AuthorizedAccount
import com.solana.mobilewalletadapter.walletlib.scenario.DeauthorizedEvent
import com.solana.mobilewalletadapter.walletlib.scenario.LocalScenario
import com.solana.mobilewalletadapter.walletlib.scenario.ReauthorizeRequest
import com.solana.mobilewalletadapter.walletlib.scenario.Scenario
import com.solana.mobilewalletadapter.walletlib.scenario.SignAndSendTransactionsRequest
import com.solana.mobilewalletadapter.walletlib.scenario.SignMessagesRequest
import com.solana.mobilewalletadapter.walletlib.scenario.SignPayloadsRequest
import com.solana.mobilewalletadapter.walletlib.scenario.SignTransactionsRequest
import com.solana.mobilewalletadapter.walletlib.scenario.VerifiableIdentityRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.AttemptLimiter
import pl.adixlink.spectra.core.Base58
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.core.UrlHttp
import pl.adixlink.spectra.core.Vault
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.util.concurrent.atomic.AtomicBoolean

class ConnectModel @JvmOverloads constructor(
    application: Application,
    http: Http = UrlHttp(),
    val testNetwork: Boolean = BuildConfig.TEST_NETWORK,
) : AndroidViewModel(application) {
    private val deviceKey = KeystoreKey("spectra.pin")
    private val vault = Vault(FileStore(application, "vault"), deviceKey)
    private val limiter = AttemptLimiter(PreferenceAttempts(application), DeviceClock(application))
    private val fingerprint = Fingerprint(application)
    private var session by mutableStateOf<Session?>(null)
    val approvals = Approvals(viewModelScope, http, testNetwork, inApp = false) { session }
    val chain: String = if (testNetwork) ProtocolContract.CHAIN_SOLANA_DEVNET else ProtocolContract.CHAIN_SOLANA_MAINNET

    val stage: Stage get() = approvals.stage
    val dapp: Dapp? get() = approvals.dapp
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var blockedUntil by mutableLongStateOf(SystemClock.elapsedRealtime() + limiter.waitMillis())
        private set
    var fingerprintOn by mutableStateOf(fingerprint.enabled)
        private set
    var closed by mutableStateOf(false)
        private set

    private val hasWallet: Boolean get() = vault.exists && deviceKey.exists
    private var scenario: Scenario? = null

    fun take(plea: Plea) {
        approvals.hold(plea)
        when {
            !hasWallet -> approvals.fail(plea, SignAnswer.Declined, "Create or import your wallet in Spectra first.")
            session == null -> approvals.stage = Stage.Unlock
            else -> approvals.handle()
        }
    }

    fun unlock(pin: String) {
        if (busy || limiter.waitMillis() > 0) return
        background({
            limiter.begin()
            vault.open(pin)?.let { Session(it) }.also { if (it != null) limiter.succeed() }
        }) { opened ->
            blockedUntil = SystemClock.elapsedRealtime() + limiter.waitMillis()
            if (opened == null) error = "Wrong PIN" else enter(opened)
        }
    }

    fun unlockWithFingerprint(activity: Activity) {
        if (busy || !fingerprint.enabled) return
        fingerprint.open(activity, "Unlock Spectra") { result ->
            when (result) {
                is FingerprintResult.Opened -> background({ Session(result.secret) }, ::enter)
                FingerprintResult.Cancelled, FingerprintResult.PinInstead -> Unit
                FingerprintResult.Changed -> {
                    fingerprintOn = false
                    error = "Fingerprints on this phone changed. Use your PIN."
                }
            }
        }
    }

    private fun enter(opened: Session) {
        session?.secret?.wipe()
        session = opened
        error = null
        if (approvals.pending == null) approvals.stage = Stage.Starting else approvals.handle()
    }

    private fun <T> background(work: () -> T, done: (T) -> Unit) {
        busy = true
        error = null
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                try {
                    Result.success(work())
                } catch (failure: GeneralSecurityException) {
                    Result.failure(failure)
                } catch (failure: ProviderException) {
                    Result.failure(failure)
                } catch (failure: IOException) {
                    Result.failure(failure)
                } catch (failure: IllegalStateException) {
                    Result.failure(failure)
                }
            }
            busy = false
            result.fold(done) { error = "This phone’s secure storage didn’t respond. Try again." }
        }
    }

    fun begin(uri: Uri, from: String?) {
        end()
        closed = false
        approvals.stage = Stage.Starting
        val association = try {
            AssociationUri.parse(uri)
        } catch (_: IllegalArgumentException) {
            null
        }
        if (association !is LocalAssociationUri) {
            approvals.stage = Stage.Problem("Spectra only connects to apps on this phone.")
            return
        }
        val config = MobileWalletAdapterConfig(
            MAX_PAYLOADS,
            MAX_PAYLOADS,
            arrayOf<Any>(MobileWalletAdapterConfig.LEGACY_TRANSACTION_VERSION, 0),
            NO_CONNECTION_MS,
            arrayOf(ProtocolContract.FEATURE_ID_SIGN_TRANSACTIONS),
        )
        scenario = association.createScenario(getApplication(), config, AuthIssuerConfig(ISSUER), Bridge(from)).also { it.startAsync() }
    }

    fun end() {
        approvals.cancel()
        scenario?.close()
        scenario = null
    }

    override fun onCleared() {
        end()
        session?.secret?.wipe()
        session = null
    }

    private fun main(work: () -> Unit) {
        viewModelScope.launch(Dispatchers.Main.immediate) { work() }
    }

    private fun once(work: () -> Unit): () -> Unit {
        val done = AtomicBoolean()
        return { if (done.compareAndSet(false, true)) work() }
    }

    private inner class Bridge(private val from: String?) : LocalScenario.Callbacks {
        private fun dapp(request: VerifiableIdentityRequest) = Dapp.of(request.identityName, request.identityUri, request.iconRelativeUri, from)

        private fun accounts(found: Array<AuthorizedAccount>?) = found.orEmpty().map { Base58.encode(it.publicKey) }

        override fun onScenarioReady() = Unit
        override fun onScenarioServingClients() = Unit
        override fun onScenarioComplete() = Unit
        override fun onScenarioServingComplete() = main { scenario?.close() }
        override fun onScenarioError() = main { if (stage !is Stage.Done) approvals.stage = Stage.Problem("The connection to the app broke. Try again from the app.") }
        override fun onScenarioTeardownComplete() = main {
            approvals.cancel()
            closed = true
        }
        override fun onLowPowerAndNoConnection() = main { approvals.stage = Stage.Problem("Battery saver may be blocking the connection to the app. Turn it off and try again.") }

        override fun onAuthorizeRequest(request: AuthorizeRequest) {
            if (request.chain != chain) return request.completeWithClusterNotSupported()
            val shown = Dapp.of(request.identityName, request.identityUri, request.iconRelativeUri, from)
            val done = AtomicBoolean()
            val approve: (String) -> Unit = { address ->
                if (done.compareAndSet(false, true)) request.completeWithAuthorize(arrayOf(AuthorizedAccount(Address.bytes(address), "Spectra", null, arrayOf(chain), null)), null, address.toByteArray(), null)
            }
            val decline = { if (done.compareAndSet(false, true)) request.completeWithDecline() }
            main { take(Plea.Connect(shown, approve, decline)) }
        }

        override fun onReauthorizeRequest(request: ReauthorizeRequest) =
            if (request.chain == chain) request.completeWithReauthorize() else request.completeWithDecline()

        override fun onSignTransactionsRequest(request: SignTransactionsRequest) = payloads(request, messages = false)

        override fun onSignAndSendTransactionsRequest(request: SignAndSendTransactionsRequest) {
            val options = SendOptions(request.skipPreflight == true, request.minContextSlot, request.commitment, request.waitForCommitmentToSendNextTransaction == true)
            var answer: SignAnswer = SignAnswer.Declined
            val finish = once {
                when (val given = answer) {
                    is SignAnswer.Sent -> request.completeWithSignatures(given.signatures.toTypedArray())
                    is SignAnswer.NotSent -> request.completeWithNotSubmitted(given.signatures.toTypedArray())
                    is SignAnswer.Invalid -> request.completeWithInvalidSignatures(given.valid.toBooleanArray())
                    SignAnswer.NotAllowed -> request.completeWithAuthorizationNotValid()
                    else -> request.completeWithDecline()
                }
            }
            main { take(Plea.Sign(dapp(request), accounts(request.authorizedAccounts), request.payloads.toList(), options) { answer = it; finish() }) }
        }

        override fun onSignMessagesRequest(request: SignMessagesRequest) = payloads(request, messages = true)

        private fun payloads(request: SignPayloadsRequest, messages: Boolean) {
            var answer: SignAnswer = SignAnswer.Declined
            val finish = once {
                when (val given = answer) {
                    is SignAnswer.Signed -> request.completeWithSignedPayloads(given.payloads.toTypedArray())
                    is SignAnswer.Invalid -> request.completeWithInvalidPayloads(given.valid.toBooleanArray())
                    SignAnswer.NotAllowed -> request.completeWithAuthorizationNotValid()
                    else -> request.completeWithDecline()
                }
            }
            val shown = dapp(request)
            val accounts = accounts(request.authorizedAccounts)
            val payloads = request.payloads.toList()
            val respond: (SignAnswer) -> Unit = { answer = it; finish() }
            main { take(if (messages) Plea.Message(shown, accounts, payloads, respond) else Plea.Sign(shown, accounts, payloads, null, respond)) }
        }

        override fun onDeauthorizedEvent(event: DeauthorizedEvent) = event.complete()
    }

    companion object {
        const val ISSUER = "Spectra"
        private const val MAX_PAYLOADS = 10
        private const val NO_CONNECTION_MS = 3_000L
    }
}
