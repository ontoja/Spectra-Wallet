package pl.adixlink.spectra.ui

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import pl.adixlink.spectra.AppModel
import pl.adixlink.spectra.Dapp
import pl.adixlink.spectra.Guarded
import pl.adixlink.spectra.LockAfter
import pl.adixlink.spectra.PinUse
import pl.adixlink.spectra.Screen

private val Screen.private: Boolean
    get() = this is Screen.ChoosePin || this is Screen.ConfirmPin || this in listOf(Screen.NewPhrase, Screen.CheckPhrase, Screen.Import, Screen.Unlock, Screen.ExtraWord, Screen.ShowPhrase)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SpectraApp(model: AppModel, splashed: Boolean = true) {
    val window = LocalActivity.current?.window
    val haptics = LocalHapticFeedback.current
    val saved = rememberSaveableStateHolder()
    val sky = remember { Sky() }
    val places = updateTransition(Place(model.screen, model.depth), "screens")
    val secret = places.currentState.screen.private || places.targetState.screen.private
    DisposableEffect(secret) {
        if (secret) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {}
    }
    LaunchedEffect(places.targetState) {
        if (places.targetState.screen == Screen.Unlock) saved.removeState(Screen.Wallet.toString())
        if (places.targetState.screen in listOf(Screen.Wallet, Screen.Pay, Screen.Login) && places.currentState.screen == Screen.Unlock) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
    }
    BackHandler(model.canGoBack, model::back)
    var menu by remember { mutableStateOf(false) }
    val floating = Glassy.on && (menu || model.tuning || model.swapTuning || model.cashMenu != null)
    val veil by animateFloatAsState(if (floating) 1f else 0f, tween(250), label = "veil")
    Box(Modifier.fillMaxSize().background(Tone.Ground)) {
        Box(if (floating || veil > 0f) Modifier.fillMaxSize().blurred { veil } else Modifier.fillMaxSize()) {
            SkyLayer(sky, places.targetState.screen, places.currentState.screen, !splashed)
            Glow(places.targetState.screen, model.nameStopped)
            Drift(places.targetState.screen)
            Snowfall(places.targetState.screen)
            SharedTransitionLayout(Modifier.fillMaxSize()) {
                places.AnimatedContent(Modifier.fillMaxSize(), { travel() using null }, contentKey = { it.screen }) { place ->
                    val shown = place.screen
                    val from = remember { places.currentState.screen }
                    val stage = remember(this) { Stage(shown, from, this@SharedTransitionLayout, this) }
                    CompositionLocalProvider(LocalStage provides stage, LocalSky provides sky, LocalNicks provides model.book) {
                        Box(if (transition.targetState == EnterExitState.Visible) Modifier.fillMaxSize() else Modifier.fillMaxSize().deaf()) {
                            if (shown == Screen.Wallet) saved.SaveableStateProvider(shown.toString()) { WalletScreen(model) } else Shown(model, shown, splashed)
                        }
                    }
                }
            }
        }
        Dock(model, places.currentState.screen == Screen.Unlock || places.currentState.screen == Screen.Ready, menu) { menu = it }
        SpeedSheet(model)
        SwapSettingsSheet(model)
        CashMenus(model)
        ApprovalSheet(model.asking)
    }
}

@Composable
private fun Shown(model: AppModel, shown: Screen, splashed: Boolean) {
    when (shown) {
        Screen.Welcome -> WelcomeScreen(model, splashed)
        Screen.Intro -> IntroScreen(model)
        Screen.Ready -> ReadyScreen(model)
        Screen.CameraNoise -> CameraNoiseScreen(model)
        Screen.NewPhrase -> NewPhraseScreen(model)
        Screen.CheckPhrase -> CheckPhraseScreen(model)
        Screen.Import -> ImportScreen(model)
        is Screen.ChoosePin -> ChoosePinScreen(model, shown.use)
        Screen.OfferFingerprint -> OfferFingerprintScreen(model)
        Screen.Unlock -> UnlockScreen(model)
        Screen.Wallet -> WalletScreen(model)
        is Screen.Asset -> AssetScreen(model, shown.id)
        Screen.Receive -> ReceivePickScreen(model)
        is Screen.ReceiveOn -> ReceiveScreen(model, shown.chain)
        Screen.PickAsset -> PickAssetScreen(model)
        Screen.Send -> SendScreen(model)
        Screen.SendAmount -> SendAmountScreen(model)
        Screen.ReviewSend -> ReviewSendScreen(model)
        Screen.SendResult -> SendResultScreen(model)
        Screen.CoinSend -> CoinSendScreen(model)
        Screen.CoinAmount -> CoinAmountScreen(model)
        Screen.CoinReview -> CoinReviewScreen(model)
        Screen.CoinResult -> CoinResultScreen(model)
        Screen.SpeedUp -> SpeedUpScreen(model)
        Screen.SpeedUpResult -> SpeedUpResultScreen(model)
        Screen.EthereumSend -> EthereumSendScreen(model)
        Screen.EthereumAmount -> EthereumAmountScreen(model)
        Screen.EthereumReview -> EthereumReviewScreen(model)
        Screen.EthereumResult -> EthereumResultScreen(model)
        Screen.EtherStakeAmount -> EtherStakeAmountScreen(model)
        Screen.EtherStakeReview -> EtherStakeReviewScreen(model)
        Screen.EtherStakeResult -> EtherStakeResultScreen(model)
        Screen.Swap -> SwapScreen(model)
        is Screen.PickToken -> PickTokenScreen(model, shown.paying)
        is Screen.Token -> TokenScreen(model)
        Screen.ReviewSwap -> ReviewSwapScreen(model)
        Screen.SwapResult -> SwapResultScreen(model)
        Screen.Cash -> CashScreen(model)
        Screen.CashPick -> CashPickScreen(model)
        Screen.CashAmount -> CashAmountScreen(model)
        Screen.CashResult -> CashResultScreen(model)
        Screen.CashEarn -> CashEarnScreen(model)
        Screen.Scan -> ScanScreen(model)
        Screen.Pay -> PayScreen(model)
        Screen.PayResult -> PayResultScreen(model)
        Screen.Login -> LoginScreen(model)
        Screen.StakeAmount -> StakeAmountScreen(model)
        Screen.PickValidator -> PickValidatorScreen(model)
        is Screen.Stake -> StakeScreen(model, shown.address)
        Screen.ReviewStake -> ReviewStakeScreen(model)
        Screen.StakeResult -> StakeResultScreen(model)
        Screen.Security -> SecurityScreen(model)
        Screen.Apps -> AppsScreen(model)
        Screen.Explore -> ExploreScreen(model)
        Screen.Browser -> BrowserScreen(model)
        Screen.Activity -> ActivityScreen(model)
        Screen.Search -> SearchScreen(model)
        is Screen.ConfirmPin -> ConfirmPinScreen(model, shown.next)
        Screen.ExtraWord -> ExtraWordScreen(model)
        Screen.ShowPhrase -> ShowPhraseScreen(model)
        is Screen.Nick -> NickScreen(model, shown.first)
        Screen.Computers -> ComputersScreen(model)
        is Screen.OneComputer -> OneComputerScreen(model, shown.id)
        Screen.Pair -> PairScreen(model)
    }
}

@Composable
private fun UnlockScreen(model: AppModel) = Page {
    val activity = LocalActivity.current
    LifecycleResumeEffect(Unit) {
        if (activity != null && model.fingerprintOn) model.unlockWithFingerprint(activity)
        onPauseOrDispose {}
    }
    PinEntry(
        mark = true,
        title = "Enter your PIN",
        note = if (model.paymentWaiting) "Your payment opens next." else if (model.loginWaiting) "Your sign-in opens next." else "0 of 6 digits",
        error = model.error,
        busy = model.busy,
        blockedUntil = model.blockedUntil,
        corner = if (model.fingerprintOn && activity != null) {
            { Box(Modifier.size(68.dp).press { model.unlockWithFingerprint(activity) }, Alignment.Center) { Glyph(Icons.Fingerprint, 28.dp, label = "Unlock with fingerprint") } }
        } else null,
        onFull = model::unlock,
    )
}

@Composable
private fun ConfirmPinScreen(model: AppModel, next: Guarded) = Page {
    TopBar(
        when (next) {
            Guarded.ShowPhrase -> "Recovery phrase"
            Guarded.ChangePin -> "Change PIN"
            Guarded.DuressOn, Guarded.DuressOff -> "Duress PIN"
            Guarded.Pay -> "Payment"
            Guarded.Login -> "Sign in"
        },
        model::back,
    )
    PinEntry(
        title = "Enter your PIN",
        note = when (next) {
            Guarded.ShowPhrase -> "Make sure nobody can see your screen."
            Guarded.ChangePin -> "First the one you use now."
            Guarded.DuressOn -> "First the one you use now."
            Guarded.DuressOff -> "This turns the duress PIN off."
            Guarded.Pay -> "To pay ${model.paying?.store ?: "the store"}."
            Guarded.Login -> "To sign in to ${model.loggingIn?.link?.host ?: "the page"}."
        },
        error = model.error,
        busy = model.busy,
        blockedUntil = model.blockedUntil,
        onFull = { model.confirm(it, next) },
    )
}

private fun easyToGuess(pin: String): Boolean {
    val steps = pin.zipWithNext { a, b -> b - a }.toSet()
    return steps.size == 1 && steps.first() in -1..1
}

@Composable
private fun ChoosePinScreen(model: AppModel, use: PinUse) = Page {
    var first by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(model.error) { if (model.error != null) first = null }
    TopBar(if (use == PinUse.Duress) "Duress PIN" else "PIN", model::back)
    PinEntry(
        title = when {
            first != null -> "Enter it again"
            use == PinUse.Duress -> "Choose a duress PIN"
            use == PinUse.Change -> "Choose a new PIN"
            else -> "Choose a PIN"
        },
        note = when {
            first != null -> "So there are no typos."
            use == PinUse.Duress -> "Enter it when someone forces you to unlock. It opens the small wallet."
            else -> "You need it every time you open Spectra."
        },
        error = problem ?: model.error,
        busy = model.busy,
        attempt = attempt,
        crown = if (use != PinUse.New) null else {
            { digits ->
                val before = if (first == null) 0f else 1f
                SkySlot(Phase.at(if (model.busy) 1f else 0.64f + (before + digits / 6f) * 0.18f), Modifier.weight(1f, fill = false).size(176.dp), most = 46.dp)
            }
        },
    ) { pin ->
        val before = first
        problem = null
        model.clearError()
        when {
            before == null && easyToGuess(pin) -> problem = "Too easy to guess. Choose another one."
            before == null -> first = pin
            before != pin -> {
                first = null
                problem = "The PINs didn’t match. Start again."
            }
            else -> return@PinEntry model.pinChosen(use, pin)
        }
        attempt++
    }
}

@Composable
private fun AppsScreen(model: AppModel) = Page {
    TopBar("Connected apps", model::back)
    val apps = model.apps
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(12)
        when {
            apps == null -> Box(Modifier.fillMaxWidth().padding(top = 40.dp), Alignment.Center) { Pulse() }
            apps.isEmpty() -> Label("No apps are connected. When you connect Spectra to an app, it shows up here.", Modifier.padding(horizontal = 4.dp, vertical = 12.dp), color = Tone.Mute)
            else -> apps.forEach { app ->
                Row(Modifier.fillMaxWidth().panel(RowShape).padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    DappMark(Dapp(app.name, app.host, null, null), null, 44)
                    Column(Modifier.weight(1f)) {
                        Label(app.name, style = Type.Strong)
                        Label(if (app.inBrowser) "In Spectra’s browser" else app.host ?: "App on this phone", style = Type.Small)
                    }
                    Chip("Disconnect", true) { model.disconnect(app) }
                }
                Gap(10)
            }
        }
        Gap(8)
        Label("Disconnecting an app makes it ask again before it can see your wallet.", Modifier.padding(horizontal = 4.dp), Type.Small)
    }
}

@Composable
private fun SecurityScreen(model: AppModel) = Page {
    val activity = LocalActivity.current
    val secret = model.session?.secret ?: return@Page
    TopBar("Settings", model::back)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Gap(12)
        Row(Modifier.fillMaxWidth().snowcap(CardRound, 9).panel(CardShape).padding(18.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            AddressMark(model.session?.address.orEmpty(), 48)
            Column(Modifier.weight(1f)) {
                Label(model.book?.nick ?: "Your wallet", style = Type.Strong)
                Label(model.session?.address.orEmpty(), style = Type.Small)
            }
        }
        model.book?.let { book ->
            LaunchedEffect(book) { book.refresh() }
            Gap(10)
            Card {
                SettingRow(
                    if (book.nick == null) "Pick a nick" else "Change your nick",
                    if (book.nick == null) "Friends type it instead of your address" else "Friends send to ${book.nick}",
                    Modifier.press(onClick = model::openNick),
                ) { Glyph(Icons.Forward) }
            }
        }
        Gap(18)
        Label("Appearance", Modifier.padding(start = 4.dp), Type.Section)
        Gap(8)
        Card {
            Gap(12)
            Label("Look", style = Type.Strong)
            Gap(10)
            Segments(listOf(true to "v2", false to "Classic"), model.glassy, back = Tone.Raised, onPick = model::chooseLook)
            Gap(8)
            SettingRow("Christmas theme", if (model.festive) "Snow, lights and gold across Spectra" else "Off") {
                Toggle(model.festive, "Christmas theme", onClick = model::toggleFestive)
            }
        }
        Gap(18)
        Label("Security", Modifier.padding(start = 4.dp), Type.Section)
        Gap(8)
        Card {
            SettingRow("Duress PIN", if (secret.duress) "Opens the small wallet and hides the main one" else "A second PIN for when someone forces you to unlock") {
                Toggle(secret.duress, "Duress PIN") { model.ask(if (secret.duress) Guarded.DuressOff else Guarded.DuressOn) }
            }
            val usable = model.fingerprintAvailable && activity != null
            SettingRow(
                "Fingerprint",
                when {
                    !usable -> "Add a fingerprint in Android settings first"
                    !model.fingerprintOn -> "Off, you unlock with a PIN"
                    secret.duress -> "Opens the small wallet only"
                    else -> "Opens your wallet"
                },
            ) {
                Toggle(model.fingerprintOn, "Fingerprint", usable) {
                    if (model.fingerprintOn) model.turnFingerprintOff() else activity?.let { model.turnFingerprintOn(it, leave = false) }
                }
            }
        }
        Gap(10)
        Card {
            Gap(12)
            Label("Lock after you leave the app", style = Type.Strong)
            Gap(10)
            Segments(LockAfter.entries.map { it to it.label }, model.lockAfter, back = Tone.Raised, onPick = model::chooseLockAfter)
            Gap(12)
        }
        Gap(10)
        Card {
            SettingRow("New Bitcoin address each time", if (model.freshBitcoin) "Receive shows a new address after every deposit. Your earlier ones keep working." else "Off, you keep one Bitcoin address") {
                Toggle(model.freshBitcoin, "New Bitcoin address each time", onClick = model::toggleFreshBitcoin)
            }
        }
        Gap(10)
        Card {
            SettingRow("Connected apps", "Apps that can see your address and ask you to sign", Modifier.press(onClick = model::openApps)) { Glyph(Icons.Forward) }
            if (model.linkable) SettingRow("Computers", model.computers?.list.orEmpty().let { list -> if (list.isEmpty()) "Use this wallet in Safari on your Mac" else list.joinToString(", ") { it.name } }, Modifier.press(onClick = model::openComputers)) { Glyph(Icons.Forward) }
        }
        Gap(10)
        Card {
            SettingRow("Recovery phrase", "Your words, in case you need to copy them again", Modifier.press { model.ask(Guarded.ShowPhrase) }) { Glyph(Icons.Forward) }
            SettingRow("Change PIN", null, Modifier.press { model.ask(Guarded.ChangePin) }) { Glyph(Icons.Forward) }
        }
        Gap(10)
        Card {
            SettingRow("Opening scene", "Play the introduction again", Modifier.press(onClick = model::openIntro)) { Glyph(Icons.Forward) }
        }
        Gap(16)
    }
    Pill("Lock now", model::lock, primary = false)
}
