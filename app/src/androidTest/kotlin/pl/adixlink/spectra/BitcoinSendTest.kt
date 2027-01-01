package pl.adixlink.spectra

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.Bech32
import pl.adixlink.spectra.core.BitcoinSpot
import pl.adixlink.spectra.core.Chain
import pl.adixlink.spectra.core.Hashes
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.ui.SpectraApp

@RunWith(AndroidJUnit4::class)
class BitcoinSendTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private class Sent(val id: String, val inputs: List<Pair<String, Int>>, val outputs: List<Pair<String, Long>>, val witnesses: List<List<String>>)

    private val friend = Bech32.segwit("tb", 0, ByteArray(20) { 7 })
    private val friendScript = "0014" + "07".repeat(20)
    private val coin = "ab".repeat(32)
    private val value = 1_000_000L
    @Volatile private var mine = ""
    @Volatile private var script = ""
    @Volatile private var sent: Sent? = null
    @Volatile private var busy = true

    private val payment = "pay_Pb2EPP17fpJLlrHLFncqJlWW"
    private val page = "http://localhost:3000/pay/$payment"
    @Volatile private var chosen = ""
    @Volatile private var status = "pending"

    private fun option(id: String) = when (id) {
        "solana:usdc" -> """"asset_id":"$id","chain":"solana:EtWTRABZaYq6iMfeYKouRu166VU2xqa1","token":"4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU","decimals":6"""
        "solana:sol" -> """"asset_id":"$id","chain":"solana:EtWTRABZaYq6iMfeYKouRu166VU2xqa1","token":null,"decimals":9"""
        "bitcoin:btc" -> """"asset_id":"$id","chain":"bip122:00000008819873e925422c1ff0f99f7c","token":null,"decimals":8"""
        "litecoin:ltc" -> """"asset_id":"$id","chain":"bip122:4966625a4b2851d9fdee139e56211a0d","token":null,"decimals":8"""
        else -> """"asset_id":"$id","chain":"eip155:560048","token":null,"decimals":18"""
    }

    private fun store(): String {
        val transfer = if (chosen.isEmpty()) "null" else """{${option(chosen)},"to":"$friend","amount_atomic":"33171","reference":null}"""
        val options = listOf("solana:usdc" to "14.98", "solana:sol" to "5", "bitcoin:btc" to "0.00033171", "litecoin:ltc" to "0.357", "ethereum:eth" to "0.010218531").joinToString(",") { (id, estimate) -> """{${option(id)},"estimate":"$estimate"}""" }
        return """{"object":"pay_request","version":1,"id":"$payment","mode":"test","status":"$status","merchant":{"name":"Umbra Games","logo_path":null},"amount":"14.00","currency":"EUR","description":"Umbra, the full game",
            "expires_at":"2026-12-17T20:24:54.800Z","server_time":"2026-12-17T20:10:17.036Z","can_pay":${status == "pending"},"can_choose":${status == "pending"},"options":[$options],"transfer":$transfer,"transactions":[]}"""
    }

    private fun openPayment(model: AppModel) {
        rule.runOnUiThread {
            model.lock()
            model.openPayment(page)
        }
        waitFor("Your payment opens next.")
        "281946".forEach { digit -> rule.onNodeWithText("$digit").performClick() }
    }

    private fun shot(name: String) {
        Thread.sleep(700)
        val picture = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(rule.activity.getExternalFilesDir(null), "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun parse(hex: String): Sent {
        val raw = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        var at = 6
        fun text(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
        fun take(count: Int) = raw.copyOfRange(at, at + count).also { at += count }
        fun byte() = take(1)[0].toInt() and 0xff
        fun number(bytes: ByteArray) = bytes.foldRight(0L) { byte, all -> (all shl 8) or (byte.toLong() and 0xff) }
        val inputs = List(byte()) {
            val id = text(take(32).reversedArray())
            val index = number(take(4)).toInt()
            take(byte() + 4)
            id to index
        }
        val outputs = List(byte()) {
            val units = number(take(8))
            text(take(byte())) to units
        }
        val base = raw.copyOfRange(0, 4) + raw.copyOfRange(6, at) + raw.copyOfRange(raw.size - 4, raw.size)
        val witnesses = inputs.map { List(byte()) { text(take(byte())) } }
        return Sent(text(Hashes.double(base).reversedArray()), inputs, outputs, witnesses)
    }

    private fun json(tx: Sent): String {
        val inputs = tx.inputs.mapIndexed { i, (id, index) -> """{"txid":"$id","vout":$index,"sequence":4294967293,"witness":[${tx.witnesses[i].joinToString(",") { "\"$it\"" }}],"prevout":{"scriptpubkey_address":"$mine","scriptpubkey":"$script","value":$value}}""" }
        val outputs = tx.outputs.map { (out, units) -> """{"scriptpubkey_address":"${if (out == friendScript) friend else mine}","scriptpubkey":"$out","value":$units}""" }
        return """{"txid":"${tx.id}","version":2,"locktime":0,"vin":[${inputs.joinToString(",")}],"vout":[${outputs.joinToString(",")}],"fee":${value - tx.outputs.sumOf { it.second }},"status":{"confirmed":false}}"""
    }

    private fun bitcoin(url: String): String {
        val address = url.substringAfter("/address/").substringBefore('/')
        val now = sent
        val back = now?.outputs?.firstOrNull { it.first != friendScript }?.second ?: 0
        return when {
            "/fees/recommended" in url && !busy -> """{"fastestFee":1,"halfHourFee":1,"hourFee":1,"minimumFee":1}"""
            "/fees/recommended" in url -> """{"fastestFee":10,"halfHourFee":3,"hourFee":2,"minimumFee":1}"""
            "/tx/" in url -> json(now ?: throw IOException("unknown"))
            address != mine -> if (url.endsWith("/txs") || url.endsWith("/utxo")) "[]" else """{"address":"$address","chain_stats":{},"mempool_stats":{}}"""
            url.endsWith("/utxo") -> if (now == null) """[{"txid":"$coin","vout":1,"value":$value,"status":{"confirmed":true}}]""" else """[{"txid":"${now.id}","vout":1,"value":$back,"status":{"confirmed":false}}]"""
            url.endsWith("/txs") -> listOfNotNull(
                now?.let(::json),
                """{"txid":"$coin","vin":[{"sequence":4294967293,"prevout":{"scriptpubkey_address":"$friend","value":${value + 200}}}],"vout":[{"scriptpubkey_address":"$mine","value":$value}],"fee":200,"status":{"confirmed":true,"block_time":1700000000}}""",
            ).joinToString(",", "[", "]")
            else -> """{"address":"$mine","chain_stats":{"funded_txo_sum":$value,"spent_txo_sum":0,"tx_count":1},"mempool_stats":{"funded_txo_sum":$back,"spent_txo_sum":${if (now == null) 0 else value},"tx_count":${if (now == null) 0 else 1}}}"""
        }
    }

    private val network = object : Http {
        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            when {
                "api/pay/" in url -> store()
                "mempool.space" in url -> bitcoin(url)
                "tokens/v2" in url -> """[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","usdPrice":50,"isVerified":true}]"""
                "ticker/24hr" in url -> """{"lastPrice":"100000.00","priceChangePercent":"2.5"}"""
                "bitcore.io" in url || "klines" in url -> "[]"
                else -> """{"prices":[]}"""
            },
        )

        override suspend fun post(url: String, body: String): JsonElement {
            if ("eth_" in body) throw IOException("offline")
            if ("api/pay/" in url) {
                chosen = body.substringAfter("asset_id\":\"").substringBefore('"')
                return Json.parseToJsonElement(store())
            }
            val answer = when (Regex("\"method\":\"(\\w+)\"").find(body)?.groupValues?.get(1)) {
                "getBalance" -> """{"value":0}"""
                "getTokenAccountsByOwner" -> """{"value":[]}"""
                "getSignaturesForAddress", "getProgramAccounts" -> "[]"
                else -> "null"
            }
            return Json.parseToJsonElement("""{"result":$answer}""")
        }

        override suspend fun postText(url: String, body: String): String = parse(body).also { sent = it }.id
    }

    private fun waitFor(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }

    private fun shown(description: String) = rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size == 1

    private fun tap(text: String) {
        waitFor(text)
        rule.onNodeWithText(text).performClick()
    }

    private fun hold(text: String, until: String) {
        rule.onNodeWithText(text).performTouchInput { down(center) }
        waitFor(until)
        rule.onRoot().performTouchInput { up() }
    }

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings", "payments").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    private fun openWallet(): AppModel {
        lateinit var model: AppModel
        rule.runOnUiThread {
            model = AppModel(rule.activity.applicationContext as Application, network)
            model.startNew()
            model.finishNoise()
            model.phraseWritten("")
            val account = model.draft!!.bitcoin(true)
            mine = account.first
            script = account.script(BitcoinSpot.First).joinToString("") { "%02x".format(it) }
            model.phraseChecked()
            model.pinChosen(PinUse.New, "281946")
        }
        rule.setContent { SpectraApp(model) }
        rule.waitUntil(20_000) { model.screen in listOf(Screen.OfferFingerprint, Screen.Ready, Screen.Wallet) }
        rule.runOnUiThread { if (model.screen == Screen.OfferFingerprint) model.skipFingerprint() }
        rule.runOnUiThread { model.openWallet() }
        waitFor("0.01 BTC")
        return model
    }

    @Test
    fun paysAStoreWithBitcoin() {
        val model = openWallet()
        openPayment(model)
        waitFor("0.00033171 BTC")
        waitFor("0.0000141 BTC ($1.41)")
        rule.waitUntil(20_000) { model.paying?.tiles?.map { it.coin.symbol } == listOf("BTC", "USDC", "SOL", "ETH", "LTC") }
        shot("b1")
        tap("Umbra Games")
        waitFor("Worth $33.17")
        waitFor("You have 0.01 BTC")
        shot("b4")
        tap("Umbra Games")
        rule.waitUntil(20_000) { model.paying?.ready == true }
        rule.onNodeWithTag("slide", useUnmergedTree = true).performTouchInput {
            down(center)
            repeat(3) { moveBy(Offset(width.toFloat(), 0f)) }
        }
        shot("b5")
        rule.onNodeWithTag("slide", useUnmergedTree = true).performTouchInput {
            repeat(9) { moveBy(Offset(width.toFloat(), 0f)) }
            up()
        }
        waitFor("Payment sent")
        assertEquals(friendScript to 33_171L, sent!!.outputs[0])
        assertEquals(script, sent!!.outputs[1].first)
        assertEquals(value - 33_171 - 1_410, sent!!.outputs[1].second)
        waitFor("View on Mempool")
        shot("b2")
        val kept = rule.activity.getSharedPreferences("payments", android.content.Context.MODE_PRIVATE).all
        assertEquals(1, kept.size)
        assertTrue(kept.values.single() as Long > System.currentTimeMillis() + 20 * 60_000)
        rule.runOnUiThread { model.openPayment(page) }
        waitFor("You already sent this payment. The store will see it soon.")
        rule.runOnUiThread { model.leavePayment() }
    }

    @Test
    fun followsTheStoreUntilItConfirms() {
        val model = openWallet()
        openPayment(model)
        waitFor("0.00033171 BTC")
        rule.waitUntil(20_000) { model.paying?.ready == true }
        rule.runOnUiThread { model.confirmPayment(null, held = true) }
        waitFor("Payment sent")
        status = "detected"
        waitFor("Umbra Games sees your 0.00033171 BTC and is waiting for Bitcoin to confirm it. This takes about 20 minutes, and you can leave now.")
        status = "paid"
        waitFor("Umbra Games got 0.00033171 BTC.")
        waitFor("Paid")
    }

    @Test
    fun saysWhenEverySpeedCostsTheSame() {
        val model = openWallet()
        listOf(true, false).forEach { rush ->
            busy = rush
            rule.runOnUiThread { model.openSend(model.feed!!.bitcoin!!) }
            rule.waitUntil(20_000) { model.coinSending?.loaded == true }
            rule.runOnUiThread { model.openSpeed() }
            rule.waitUntil(20_000) { shown("Fast speed") }
            assertEquals("busy $rush", if (rush) 0 else 1, rule.onAllNodes(hasText("Bitcoin isn’t busy, so every speed costs the same right now.", substring = true)).fetchSemanticsNodes().size)
            rule.runOnUiThread {
                model.closeSpeed()
                model.back()
            }
            rule.waitUntil(20_000) { !shown("Fast speed") && model.screen == Screen.Wallet }
        }
    }

    @Test
    fun receivesSendsAndSpeedsUpBitcoin() {
        val model = openWallet()
        assertTrue(mine, mine.startsWith("tb1q"))

        rule.runOnUiThread { model.openReceive(Chain.Bitcoin) }
        waitFor("Bitcoin’s Signet test network. Send only test BTC here.")
        waitFor(if (model.glassy) Address.short(mine) else "${mine.take(6)}...${mine.takeLast(6)}")
        rule.runOnUiThread { model.toggleFreshBitcoin() }
        val next = model.session!!.bitcoin!!.address(BitcoinSpot(false, 1))
        waitFor(if (model.glassy) Address.short(next) else "${next.take(6)}...${next.takeLast(6)}")
        rule.runOnUiThread { model.toggleFreshBitcoin() }
        waitFor(if (model.glassy) Address.short(mine) else "${mine.take(6)}...${mine.takeLast(6)}")
        rule.onNodeWithContentDescription("Back").performClick()

        rule.runOnUiThread { model.openSend(model.feed!!.bitcoin!!) }
        rule.waitUntil(20_000) { shown("Bitcoin address") }
        rule.onNodeWithContentDescription("Bitcoin address").performTextInput(Bech32.segwit("tltc", 0, ByteArray(20) { 7 }))
        waitFor("This is a Litecoin address. Bitcoin sent here would be lost.")
        rule.onNodeWithContentDescription("Clear").performClick()
        rule.onNodeWithContentDescription("Bitcoin address").performTextInput(friend)
        if (model.glassy) tap("Continue") else {
            rule.waitUntil(20_000) { shown("Continue to ${Address.short(friend)}") }
            rule.onNodeWithContentDescription("Continue to ${Address.short(friend)}").performClick()
        }
        waitFor("Enter an amount")
        rule.runOnUiThread { listOf('2', '0', '0').forEach { model.coinSending?.press(it) } }
        waitFor("0.002 BTC")
        tap("Review")
        waitFor("Hold to send")
        waitFor(if (model.glassy) "$200" else "$200.00")
        shot("b6")
        hold("Hold to send", if (model.glassy) "$200 is on its way" else "Sent")
        shot("b7")
        val first = sent!!
        assertEquals(friendScript to 200_000L, first.outputs[0])
        assertEquals(script, first.outputs[1].first)
        assertEquals(model.coinSending?.txid, first.id)
        assertEquals(423L, value - first.outputs.sumOf { it.second })
        waitFor(if (model.glassy) "Details" else "View on Mempool")
        tap(if (model.glassy) "Done" else "Back to wallet")

        rule.runOnUiThread { model.openAsset(Holding.BTC) }
        rule.waitUntil(20_000) { model.feed?.bitcoinEntries?.firstOrNull()?.replaceable == true }
        rule.onAllNodes(hasScrollAction()).fetchSemanticsNodes().indices.last.let { rule.onAllNodes(hasScrollAction())[it].performScrollToNode(hasText("Speed up")) }
        tap("Speed up")
        waitFor("Hold to speed up")
        waitFor("0.00000423 BTC")
        waitFor("+0.00000987 BTC")
        assertEquals(first.id, sent?.id)
        hold("Hold to speed up", "Sped up")
        val second = sent!!
        assertNotEquals(first.id, second.id)
        assertEquals(first.inputs, second.inputs)
        assertEquals(friendScript to 200_000L, second.outputs[0])
        assertEquals(1_410L, value - second.outputs.sumOf { it.second })
        tap(if (model.glassy) "Done" else "Back to wallet")
        rule.waitUntil(20_000) { model.feed?.bitcoinEntries?.count { it.change < 0 } == 1 && model.feed?.bitcoinEntries?.first()?.txid == second.id }
    }
}
