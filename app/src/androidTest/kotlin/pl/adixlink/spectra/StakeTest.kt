package pl.adixlink.spectra

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.core.Pool
import pl.adixlink.spectra.core.Programs
import pl.adixlink.spectra.ui.SpectraApp
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class StakeTest {
    private enum class Move { Deposit, Delegate, Deactivate, Withdraw }
    private class Staked(val lamports: Long, val data: ByteArray)

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val basalt = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    private val quiet = "GkwFnmMDvn3HGMpJpWBg8tgJxr3NxNvg3AXxvXVPbRGJ"
    private val earning = "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk"
    private val resting = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
    private val rent = 844_600L
    private val fee = 5_140L
    private val sent = AtomicInteger()

    private val network = object : Http {
        @Volatile var owner = ""
        @Volatile var lamports = 12_000_000_000L
        @Volatile var move = Move.Deposit
        @Volatile var lie = false
        @Volatile var made: Pair<String, Staked>? = null
        @Volatile var touched = ""
        val stakes = ConcurrentHashMap<String, Staked>()
        val pool: ByteArray by lazy { Base64.getDecoder().decode(InstrumentationRegistry.getInstrumentation().context.assets.open("jito-pool.txt").bufferedReader().readText().trim()) }

        fun state(program: String, lamports: Long, data: ByteArray) = """{"owner":"$program","lamports":$lamports,"data":["${Base64.getEncoder().encodeToString(data)}","base64"]}"""

        fun buffer(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

        fun stake(vote: String, delegated: Long, starts: Long, ends: Long = -1): ByteArray = buffer(200).apply {
            putInt(2).putLong(rent).put(Address.bytes(owner)).put(Address.bytes(owner))
            position(124)
            put(Address.bytes(vote)).putLong(delegated).putLong(starts).putLong(ends)
        }.array()

        fun vote(address: String, node: String, fee: Int, stake: Long) =
            """{"votePubkey":"$address","nodePubkey":"$node","commission":$fee,"activatedStake":$stake,"epochCredits":[[8,${stake * 2},$stake],[9,${stake * 3},${stake * 2}],[10,${stake * 3 + 1},${stake * 3}]]}"""

        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            if ("tokens/v2" in url) """[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","decimals":9,"usdPrice":50,"isVerified":true}]""" else """{"prices":[[1,40],[2,45]]}""",
        )

        override suspend fun post(url: String, body: String): JsonElement {
            if ("\"method\":\"eth_" in body) throw IOException()
            val request = Json.parseToJsonElement(body).jsonObject
            val params = request.getValue("params").jsonArray
            fun list(element: JsonElement) = element.jsonArray.map { it.jsonPrimitive.content }
            val answer = when (val method = request.getValue("method").jsonPrimitive.content) {
                "getBalance" -> {
                    if (owner.isEmpty()) {
                        owner = params[0].jsonPrimitive.content
                        stakes[earning] = Staked(3_000_000_000, stake(basalt, 3_000_000_000 - rent, 650))
                        stakes[resting] = Staked(1_500_000_000, stake(basalt, 1_500_000_000 - rent, 650, 690))
                    }
                    """{"value":$lamports}"""
                }
                "getTokenAccountsByOwner" -> """{"value":[]}"""
                "getSignaturesForAddress", "getRecentPrioritizationFees" -> "[]"
                "getInflationReward" -> list(params[0]).joinToString(",", "[", "]") { if (it == earning) """{"amount":1230000}""" else "null" }
                "getEpochInfo" -> """{"epoch":700,"slotIndex":108000,"slotsInEpoch":432000}"""
                "getRecentPerformanceSamples" -> """[{"numSlots":250,"samplePeriodSecs":60}]"""
                "getStakeMinimumDelegation" -> """{"value":1000000000}"""
                "getMinimumBalanceForRentExemption" -> "$rent"
                "getInflationRate" -> """{"validator":0.04}"""
                "getSupply" -> """{"value":{"total":2000000}}"""
                "getVoteAccounts" -> """{"current":[${listOf(
                    vote(Programs.JUPITER, Programs.COMPUTE_BUDGET, 0, 400_000), vote(basalt, Programs.LOOKUP_TABLE, 0, 150_000), vote(Holding.SOL_MINT, Programs.TOKEN, 0, 140_000),
                    vote(quiet, Programs.TOKEN_2022, 5, 160_000), vote(Programs.ASSOCIATED_TOKEN, Programs.SYSTEM, 0, 150_000),
                ).joinToString(",")}],"delinquent":[]}"""
                "getProgramAccounts" -> if (params[0].jsonPrimitive.content == Programs.CONFIG) {
                    """[{"account":{"data":{"parsed":{"type":"validatorInfo","info":{"keys":[{"pubkey":"V","signer":false},{"pubkey":"${Programs.LOOKUP_TABLE}","signer":true}],"configData":{"name":"Basalt"}}}}}}]"""
                } else stakes.entries.joinToString(",", "[", "]") { """{"pubkey":"${it.key}","account":${state(Programs.STAKE, it.value.lamports, it.value.data)}}""" }
                "getMultipleAccounts" -> """{"value":[${list(params[0]).joinToString(",") { address ->
                    when {
                        address == owner -> state(Programs.SYSTEM, lamports, ByteArray(0))
                        address == Pool.JITO -> state(Programs.STAKE_POOL, 2_000_000_000, pool)
                        else -> stakes[address]?.let { state(Programs.STAKE, it.lamports, it.data) } ?: "null"
                    }
                }}]}"""
                "simulateTransaction" -> {
                    val watched = list(params[1].jsonObject.getValue("accounts").jsonObject.getValue("addresses"))
                    val target = Address.tokenAccount(owner, Pool.JITOSOL, Programs.TOKEN)
                    touched = watched.firstOrNull(stakes::containsKey).orEmpty()
                    val left = when (move) {
                        Move.Deposit -> lamports - 1_000_000_000 - rent - fee
                        Move.Delegate -> lamports - 5_000_000_000 - rent - fee
                        Move.Deactivate -> lamports - fee
                        Move.Withdraw -> lamports + (stakes[touched]?.lamports ?: 0) - fee
                    }
                    """{"value":{"err":null,"unitsConsumed":10000,"accounts":[${watched.joinToString(",") { address ->
                        when {
                            address == owner -> state(Programs.SYSTEM, left, ByteArray(0))
                            move == Move.Deposit && address == target -> state(Programs.TOKEN, rent, buffer(165).put(Address.bytes(Pool.JITOSOL)).put(Address.bytes(owner)).putLong(759_019_544).put(108, 1).array())
                            move == Move.Delegate && address != Pool.JITO && !stakes.containsKey(address) -> Staked(5_000_000_000 + rent, stake(if (lie) basalt else quiet, 5_000_000_000, 700)).let {
                                made = address to it
                                state(Programs.STAKE, it.lamports, it.data)
                            }
                            move == Move.Deactivate && address == touched -> stakes.getValue(address).let { state(Programs.STAKE, it.lamports, it.data.copyOf().also { data -> ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putLong(172, 700) }) }
                            else -> "null"
                        }
                    }}]}}"""
                }
                "getLatestBlockhash" -> """{"value":{"blockhash":"$basalt","lastValidBlockHeight":100}}"""
                "sendTransaction" -> {
                    sent.incrementAndGet()
                    when (move) {
                        Move.Deposit -> lamports -= 1_000_000_000 + rent + fee
                        Move.Delegate -> {
                            lamports -= 5_000_000_000 + rent + fee
                            made?.let { stakes[it.first] = it.second }
                        }
                        Move.Deactivate -> {
                            lamports -= fee
                            stakes.computeIfPresent(touched) { _, old -> Staked(old.lamports, old.data.copyOf().also { data -> ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putLong(172, 700) }) }
                        }
                        Move.Withdraw -> stakes.remove(touched)?.let { lamports += it.lamports - fee }
                    }
                    "\"x\""
                }
                "getSignatureStatuses" -> """{"value":[{"confirmationStatus":"confirmed","err":null}]}"""
                else -> error(method)
            }
            return Json.parseToJsonElement("""{"result":$answer}""")
        }
    }

    private fun waitFor(text: String) = try {
        rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }
    } catch (timeout: ComposeTimeoutException) {
        val seen = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString() }
        throw AssertionError("No \"$text\" in $seen", timeout)
    }

    private fun tap(text: String, scroll: Boolean = false) {
        waitFor(text)
        rule.onNodeWithText(text).apply { if (scroll) performScrollTo() }.performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun hold(button: String, done: String) {
        waitFor(button)
        rule.onNodeWithText(button).performTouchInput { down(center) }
        waitFor(done)
        rule.onRoot().performTouchInput { up() }
    }

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    @Test
    fun stakesUnstakesAndWithdraws() {
        lateinit var model: AppModel
        rule.runOnUiThread {
            model = AppModel(rule.activity.applicationContext as Application, network, testNetwork = false)
            model.startNew()
            model.finishNoise()
            model.phraseWritten("")
            model.phraseChecked()
            model.pinChosen(PinUse.New, "281946")
        }
        rule.setContent { SpectraApp(model) }
        rule.waitUntil(20_000) { model.screen in listOf(Screen.OfferFingerprint, Screen.Ready, Screen.Wallet) }
        rule.runOnUiThread { if (model.screen == Screen.OfferFingerprint) model.skipFingerprint() }
        rule.runOnUiThread { model.openWallet() }
        waitFor("12 SOL")

        assertEquals(0, rule.onAllNodesWithText("Earn").fetchSemanticsNodes().size + rule.onAllNodesWithText("Staking").fetchSemanticsNodes().size)
        tap("Search tokens")
        rule.waitUntil(20_000) { rule.onAllNodesWithContentDescription("Search tokens").fetchSemanticsNodes().size == 1 }
        rule.onNodeWithContentDescription("Search tokens").performTextInput("Jito sol")
        tap("Jito Staked SOL")
        waitFor("1 JitoSOL")
        assertEquals(0, rule.onAllNodesWithText("Unstake").fetchSemanticsNodes().size + rule.onAllNodesWithText("Buy").fetchSemanticsNodes().size)
        tap("Stake")
        waitFor("Stake for JitoSOL")
        waitFor("Jito")
        assertEquals(0, rule.onAllNodesWithText("Change").fetchSemanticsNodes().size)
        waitFor("Spectra leaves 0.015 SOL in your wallet for fees.")
        tap("1")
        waitFor("1 SOL")
        tap("Review stake")
        waitFor("Stake for JitoSOL")
        waitFor("+0.759019544 JitoSOL")
        assertEquals(0, sent.get())
        hold("Hold to stake", "Staked")
        waitFor("0.759 JitoSOL is in your wallet and earning.")
        assertEquals(1, sent.get())
        tap("Done")
        waitFor("1 JitoSOL")
        assertEquals(Screen.Asset(Pool.JITOSOL), model.screen)

        rule.runOnUiThread { model.openTab(Screen.Wallet) }
        rule.waitUntil(5_000) { model.screen == Screen.Wallet }
        tap("Solana")
        waitFor("Your stakes")
        waitFor("Ready to withdraw")
        tap("Stake")
        waitFor("Stake SOL")
        tap("Change")
        waitFor("Paste a vote account address")
        tap(Address.short(quiet))
        waitFor("Validator, keeps 5% of rewards")
        network.move = Move.Delegate
        network.lie = true
        tap("5")
        waitFor("5 SOL")
        tap("Review stake")
        waitFor("Spectra stopped this. The simulation showed something other than what you asked for.")
        network.lie = false
        tap("Review stake")
        waitFor("Stake with ${Address.short(quiet)}")
        waitFor("In about 22 hours")
        assertEquals(1, sent.get())
        hold("Hold to stake", "Staked")
        waitFor("5 SOL starts earning when the next epoch begins, in about 22 hours.")
        tap("Done")
        waitFor("Starts earning in about 22 hours")

        network.move = Move.Deactivate
        tap("3 SOL", scroll = true)
        waitFor("Your stake")
        waitFor("+0.00123 SOL")
        tap("Unstake")
        waitFor("Review unstake")
        hold("Hold to unstake", "Unstake started")
        tap("Done")
        waitFor("Unstaking, ready in about 22 hours")

        network.move = Move.Withdraw
        tap("Ready to withdraw", scroll = true)
        waitFor("Your stake")
        tap("Withdraw")
        waitFor("Review withdrawal")
        waitFor("+1.5 SOL")
        hold("Hold to withdraw", "Withdrawn")
        waitFor("1.5 SOL is back in your wallet.")
        tap("Done")
        waitFor("Your stakes")
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Ready to withdraw").fetchSemanticsNodes().isEmpty() }
        assertEquals(4, sent.get())
    }

    @Test
    fun theComputerStakesAndReleases() {
        val desk = Desk("main")
        lateinit var model: AppModel
        rule.runOnUiThread {
            model = AppModel(rule.activity.applicationContext as Application, network, testNetwork = false, relay = desk)
            model.startNew()
            model.finishNoise()
            model.phraseWritten("")
            model.phraseChecked()
            model.pinChosen(PinUse.New, "281946")
        }
        rule.setContent { SpectraApp(model) }
        rule.waitUntil(20_000) { model.screen in listOf(Screen.OfferFingerprint, Screen.Ready, Screen.Wallet) }
        rule.runOnUiThread { if (model.screen == Screen.OfferFingerprint) model.skipFingerprint() }
        rule.runOnUiThread { model.openWallet() }
        waitFor("12 SOL")
        fun home() {
            rule.runOnUiThread { while (model.canGoBack) model.back() }
            rule.waitUntil(20_000) { model.atRoot }
        }
        fun approved(id: String, button: String) {
            waitFor(button)
            rule.onNodeWithText(button).performTouchInput { down(center) }
            rule.waitUntil(20_000) { desk.answers.any { it["id"]?.jsonPrimitive?.content == id } }
            assertEquals("true", desk.answer(id)["sent"]?.jsonPrimitive?.content)
            rule.onRoot().performTouchInput { up() }
            home()
        }
        fun stakes() = desk.wallet?.get("staking")?.jsonObject?.get("solana")?.jsonObject?.get("stakes")?.jsonArray?.map { it.jsonObject }.orEmpty()
        fun id(action: String): String {
            rule.waitUntil(20_000) { stakes().any { it.getValue("action").jsonPrimitive.content == action } }
            return stakes().first { it.getValue("action").jsonPrimitive.content == action }.getValue("id").jsonPrimitive.content
        }
        rule.runOnUiThread { model.openSettings(); model.openComputers() }
        rule.onAllNodesWithText("Scan the code").onLast().performClick()
        rule.runOnUiThread { assertNull(model.scanned(desk.code)) }
        tap("Connect")
        waitFor("Connected")
        tap("Done")
        home()

        val ready = id("withdraw")
        network.move = Move.Withdraw
        desk.ask("w", "release", origin = null) { put("chain", "solana"); put("stake", ready) }
        approved("w", "Hold to withdraw")

        network.move = Move.Deactivate
        desk.ask("u", "release", origin = null) { put("chain", "solana"); put("stake", id("unstake")) }
        approved("u", "Hold to unstake")

        network.move = Move.Deposit
        desk.ask("s", "stake", origin = null) { put("chain", "solana"); put("way", "liquid"); put("amount", "1000000000") }
        approved("s", "Hold to stake")
        assertEquals(3, sent.get())

        desk.ask("n", "release", origin = null) { put("chain", "solana"); put("stake", "nothing") }
        assertEquals("Spectra can’t find this stake anymore.", desk.answer("n").getValue("error").jsonObject.getValue("message").jsonPrimitive.content)
    }
}
