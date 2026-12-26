package pl.adixlink.spectra

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Abi
import pl.adixlink.spectra.core.Address
import pl.adixlink.spectra.core.EthereumAddress
import pl.adixlink.spectra.core.EthereumAsset
import pl.adixlink.spectra.core.EthereumEffects
import pl.adixlink.spectra.core.Hex
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.core.Keccak
import pl.adixlink.spectra.core.Permit
import pl.adixlink.spectra.core.Recoverable
import pl.adixlink.spectra.core.Rlp
import pl.adixlink.spectra.core.RlpItem
import pl.adixlink.spectra.core.Secp256k1
import pl.adixlink.spectra.ui.SpectraApp
import java.io.File
import java.math.BigInteger

@RunWith(AndroidJUnit4::class)
class EthereumFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val friend = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
    private val steth = EthereumAsset.Steth.contract(true)!!
    private val queue = "0xfe56573178f1bcdf53f01a6e9977670dcbbd9186"
    private val gwei = BigInteger.TEN.pow(9)
    private val ether = BigInteger.TEN.pow(18)
    private val domain = Permit.domain("Liquid staked Ether 2.0", "2", 560048, steth)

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
        val transfer = if (chosen.isEmpty()) "null" else """{${option(chosen)},"to":"$friend","amount_atomic":"10218531000000000","reference":null}"""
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

    private val chain = object : Http {
        @Volatile var mine = ""
        @Volatile var eth = ether * BigInteger.valueOf(3)
        @Volatile var liquid = BigInteger.ZERO
        @Volatile var asked = BigInteger.ZERO
        @Volatile var finalized = false
        @Volatile var nonce = 0
        val sent = mutableListOf<List<ByteArray>>()

        private fun word(value: BigInteger) = Hex.of(Abi.word(value))
        private fun pad(address: String) = "0x" + address.removePrefix("0x").lowercase().padStart(64, '0')
        private fun log(contract: String, topic: String, from: String, to: String, amount: BigInteger) = """{"address":"$contract","topics":["$topic","${pad(from)}","${pad(to)}"],"data":"0x${word(amount)}"}"""
        private fun piece(from: String, to: String) = """{"address":"$queue","topics":["${EthereumEffects.TRANSFER}","${pad(from)}","${pad(to)}","0x${word(BigInteger.valueOf(77))}"],"data":"0x"}"""
        private fun starts(data: String, signature: String) = data.startsWith("0x" + Hex.of(Abi.call(signature)))

        private fun effects(to: String, value: BigInteger, data: String): List<String> = when {
            starts(data, "submit(address)") -> listOf(log(EthereumEffects.ETH, EthereumEffects.TRANSFER, mine, steth, value), log(steth, EthereumEffects.TRANSFER, EthereumAddress.ZERO, mine, value - BigInteger.ONE))
            starts(data, "approve(address,uint256)") -> listOf(log(steth, EthereumEffects.APPROVAL, mine, queue, BigInteger(data.takeLast(64), 16)))
            data.length > 10 && to == queue && "requestWithdrawals" in name(data) ->
                listOf(log(steth, EthereumEffects.APPROVAL, mine, queue, BigInteger.ZERO), log(steth, EthereumEffects.TRANSFER, mine, queue, BigInteger(data.takeLast(64), 16)), piece(EthereumAddress.ZERO, mine))
            starts(data, "claimWithdrawal(uint256)") -> listOf(log(EthereumEffects.ETH, EthereumEffects.TRANSFER, queue, mine, asked), piece(mine, EthereumAddress.ZERO))
            else -> listOf(log(EthereumEffects.ETH, EthereumEffects.TRANSFER, mine, to, value))
        }

        private fun name(data: String) = when {
            starts(data, "requestWithdrawals(uint256[],address)") -> "requestWithdrawals"
            starts(data, "requestWithdrawalsWithPermit(uint256[],address,(uint256,uint256,uint8,bytes32,bytes32))") -> "requestWithdrawalsWithPermit"
            else -> ""
        }

        private fun simulate(body: JsonElement): String {
            val calls = body.jsonObject["blockStateCalls"]!!.jsonArray[0].jsonObject["calls"]!!.jsonArray.joinToString(",") { call ->
                fun field(key: String) = call.jsonObject[key]!!.jsonPrimitive.content
                val logs = effects(field("to").lowercase(), Hex.number(field("value"))!!, field("data"))
                """{"status":"0x1","gasUsed":"${if (field("data") == "0x") "0x5208" else "0x186a0"}","logs":[${logs.joinToString(",")}]}"""
            }
            return """[{"calls":[$calls]}]"""
        }

        private fun read(to: String, data: String): String = "\"0x" + when {
            starts(data, "balanceOf(address)") -> word(if (to == steth) liquid else BigInteger.ZERO)
            starts(data, "getCurrentStakeLimit()") -> word(ether * BigInteger.valueOf(1000))
            starts(data, "DOMAIN_SEPARATOR()") -> Hex.of(domain)
            starts(data, "getWithdrawalRequests(address)") -> word(BigInteger.valueOf(32)) + if (asked.signum() == 0) word(BigInteger.ZERO) else word(BigInteger.ONE) + word(BigInteger.valueOf(77))
            starts(data, "getWithdrawalStatus(uint256[])") -> listOf(BigInteger.valueOf(32), BigInteger.ONE, asked, asked, BigInteger(mine.drop(2), 16), BigInteger.valueOf(1_700_000_000), if (finalized) BigInteger.ONE else BigInteger.ZERO, BigInteger.ZERO).joinToString("") { word(it) }
            else -> word(BigInteger.ZERO)
        } + "\""

        private fun broadcast(hex: String): String {
            val raw = Hex.read(hex)!!
            val items = (Rlp.read(raw.copyOfRange(1, raw.size)) as RlpItem.Items).list
            val fields = items.map { (it as? RlpItem.Bytes)?.value ?: ByteArray(0) }
            val digest = Keccak.hash(byteArrayOf(2) + Rlp.list(items.take(9).map { if (it is RlpItem.Bytes) Rlp.bytes(it.value) else Rlp.list(emptyList()) }))
            val signer = Secp256k1.recover(digest, Recoverable(BigInteger(1, fields[10]), BigInteger(1, fields[11]), fields[9].isNotEmpty()))!!
            assertEquals(mine.lowercase(), EthereumAddress.of(signer).lowercase())
            assertEquals(nonce, BigInteger(1, fields[1]).toInt())
            sent += fields
            nonce++
            val value = BigInteger(1, fields[6])
            val data = "0x" + Hex.of(fields[7])
            when {
                starts(data, "submit(address)") -> {
                    eth -= value
                    liquid += value - BigInteger.ONE
                }
                name(data) == "requestWithdrawalsWithPermit" -> {
                    asked = BigInteger(data.takeLast(64), 16)
                    liquid -= asked
                }
                starts(data, "claimWithdrawal(uint256)") -> {
                    eth += asked
                    asked = BigInteger.ZERO
                }
                else -> eth -= value
            }
            return "\"0x${Hex.of(Keccak.hash(raw))}\""
        }

        override suspend fun get(url: String): JsonElement = Json.parseToJsonElement(
            when {
                "api/pay/" in url -> store()
                "etherscan" in url -> if ("action=txlist&" in url) """{"status":"1","result":[{"hash":"0xaa","timeStamp":"1700000000","from":"${friend.lowercase()}","to":"${mine.lowercase()}","value":"3000000000000000000","isError":"0"}]}""" else """{"status":"0","result":[]}"""
                "tokens/v2" in url -> """[{"id":"${Holding.SOL_MINT}","name":"Wrapped SOL","symbol":"SOL","usdPrice":50,"isVerified":true}]"""
                "ticker/24hr" in url && "ETH" in url -> """{"lastPrice":"1500.00","priceChangePercent":"2.5"}"""
                "simple/price" in url -> """{"staked-ether":{"usd":1499,"usd_24h_change":2.4}}"""
                "klines" in url -> "[]"
                "coingecko" in url -> """{"prices":[[1,1400],[2,1450]]}"""
                else -> "null"
            },
        )

        override suspend fun post(url: String, body: String): JsonElement {
            if ("api/pay/" in url) {
                chosen = body.substringAfter("asset_id\":\"").substringBefore('"')
                return Json.parseToJsonElement(store())
            }
            val request = Json.parseToJsonElement(body).jsonObject
            val params = request["params"]!!.jsonArray
            val result = when (request["method"]!!.jsonPrimitive.content) {
                "getBalance" -> """{"value":2000000000}"""
                "getTokenAccountsByOwner" -> """{"value":[]}"""
                "getSignaturesForAddress", "getProgramAccounts" -> "[]"
                "eth_getBalance" -> {
                    mine = (params[0] as JsonPrimitive).content
                    "\"${Hex.quantity(eth)}\""
                }
                "eth_getTransactionCount" -> "\"0x${nonce.toString(16)}\""
                "eth_getCode" -> "\"0x\""
                "eth_feeHistory" -> """{"baseFeePerGas":["${Hex.quantity(gwei)}"],"reward":[["0xf4240","0x5f5e100","${Hex.quantity(gwei)}"]]}"""
                "eth_getBlockByNumber" -> """{"timestamp":"0x65000000"}"""
                "eth_simulateV1" -> simulate(params[0])
                "eth_call" -> params[0].jsonObject.let { read(it["to"]!!.jsonPrimitive.content.lowercase(), it["data"]!!.jsonPrimitive.content) }
                "eth_sendRawTransaction" -> broadcast(params[0].jsonPrimitive.content)
                "eth_getTransactionReceipt" -> """{"status":"0x1"}"""
                else -> "null"
            }
            return Json.parseToJsonElement("""{"result":$result}""")
        }
    }

    private fun count(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().size
    private fun waitFor(text: String) = rule.waitUntil(20_000) { count(text) == 1 }
    private fun waitPart(text: String) = rule.waitUntil(20_000) { rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    private fun shown(description: String) = rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size == 1
    private fun press(description: String) {
        rule.waitUntil(20_000) { shown(description) }
        rule.onNodeWithContentDescription(description).performClick()
    }

    private fun tap(text: String) {
        waitFor(text)
        rule.onNodeWithText(text).performClick()
    }

    private fun hold(text: String, done: String) {
        waitFor(text)
        rule.onNodeWithText(text).performTouchInput { down(center) }
        waitFor(done)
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
            model = AppModel(rule.activity.applicationContext as Application, chain, historyServer = "https://api.test")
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
        waitFor("3 ETH")
        return model
    }

    @Test
    fun paysAStoreWithEtherAndRemembersIt() {
        val model = openWallet()
        openPayment(model)
        waitFor("0.010218531 ETH")
        waitFor("Checked on Ethereum. A payment can’t be undone.")
        shot("e1")
        rule.waitUntil(20_000) { model.paying?.ready == true }
        rule.runOnUiThread { model.confirmPayment(null, held = true) }
        waitFor("Payment sent")
        val send = chain.sent.single()
        assertEquals(friend, EthereumAddress.checksum(Hex.of(send[5])))
        assertEquals(BigInteger("10218531000000000"), BigInteger(1, send[6]))
        assertEquals(gwei, BigInteger(1, send[2]))
        waitFor("View on Etherscan")
        assertEquals("ethereum:eth", rule.activity.getSharedPreferences("settings", 0).getString("payCoin", null))
        rule.runOnUiThread { model.leavePayment() }
    }

    @Test
    fun receivesSendsAndStakesEther() {
        val model = openWallet()
        waitFor("$4,600.00")
        val mine = model.session?.ethereum.orEmpty()

        tap("Receive")
        press("Receive on Ethereum")
        waitPart("Hoodi test network")
        if (model.glassy) waitFor(Address.short(mine)) else {
            press("Show the whole address")
            waitFor(mine)
        }
        press("Back")
        press(if (model.glassy) "Close" else "Back")

        tap("Send")
        if (model.glassy) {
            rule.waitUntil(20_000) { shown("Search your coins") }
            tap("Ethereum")
        } else {
            waitFor("Search")
            press("Show Ethereum")
            rule.waitUntil(5_000) { count("SOL") == 0 }
            tap("ETH")
        }
        rule.waitUntil(20_000) { shown("Ethereum address") }
        rule.onNodeWithContentDescription("Ethereum address").performTextInput(friend.replace("EfF", "eFF"))
        waitPart("has a typo")
        press("Clear")
        rule.onNodeWithContentDescription("Ethereum address").performTextInput(friend.lowercase())
        if (model.glassy) tap("Continue") else press("Continue to ${Address.short(friend)}")
        waitFor("Enter an amount")
        rule.runOnUiThread { "150".forEach { model.ethereumSending?.press(it) } }
        waitFor("0.1 ETH")
        tap("Review")
        waitFor("Hold to send")
        waitFor(if (model.glassy) "$150" else "$150.00")
        if (!model.glassy) {
            tap("Recipient")
            waitFor(friend)
        }
        rule.onNodeWithContentDescription("Speed, Normal").performScrollTo().performClick()
        press("Fast speed")
        if (!model.glassy) tap("Done")
        rule.waitUntil(20_000) { shown("Speed, Fast") && model.ethereumSending?.checking == false }
        assertTrue(chain.sent.isEmpty())
        rule.waitUntil(5_000) { !shown("Fast speed") }
        hold("Hold to send", if (model.glassy) "$150 sent" else "Sent")
        val send = chain.sent.single()
        assertEquals(friend, EthereumAddress.checksum(Hex.of(send[5])))
        assertEquals(ether / BigInteger.TEN, BigInteger(1, send[6]))
        assertEquals(gwei, BigInteger(1, send[2]))
        waitFor(if (model.glassy) "Details" else "View on Etherscan")
        tap(if (model.glassy) "Done" else "Back to wallet")
        waitFor("2.9 ETH")

        rule.runOnUiThread { model.openAsset(Holding.ETH) }
        tap("Stake")
        waitFor("Stake with Lido")
        rule.waitUntil(20_000) { model.etherEarning?.ready == true }
        rule.runOnUiThread { model.etherEarning?.press('1') }
        tap("Review stake")
        waitFor("+0.99999999 stETH")
        hold("Hold to stake", "Staked")
        assertEquals(steth, "0x" + Hex.of(chain.sent[1][5]))
        assertEquals(ether, BigInteger(1, chain.sent[1][6]))
        tap("Done")
        rule.waitUntil(20_000) { model.feed?.holding(steth) != null }
        rule.runOnUiThread { model.openAsset(steth) }
        tap("Unstake")
        waitFor("Unstake from Lido")
        rule.runOnUiThread { model.etherEarning?.useMax() }
        tap("Review unstake")
        hold("Hold to unstake", "Unstake started")
        val words = Abi.numbers(chain.sent[2][7].copyOfRange(4, chain.sent[2][7].size))
        val digest = Permit.digest(domain, mine, queue, ether - BigInteger.ONE, BigInteger.ZERO, words[3].toLong())
        val signer = Secp256k1.recover(digest, Recoverable(words[5], words[6], words[4].toInt() == 28))!!
        assertEquals(mine, EthereumAddress.of(signer))
        assertEquals(ether - BigInteger.ONE, words.last())
        tap("Done")
        waitFor("Unstaking, ready when Lido’s queue gets to it")

        chain.finalized = true
        rule.waitUntil(45_000) { count("Ready to withdraw") == 1 }
        rule.onNodeWithText("Ready to withdraw").performScrollTo()
        tap("Ready to withdraw")
        waitFor("Review withdrawal")
        hold("Hold to withdraw", "Withdrawn")
        assertEquals(4, chain.sent.size)
        tap("Done")
        rule.waitUntil(20_000) { count("Coming back from Lido") == 0 }

        rule.runOnUiThread { model.openTab(Screen.Wallet) }
        waitPart("2.8999")
        rule.runOnUiThread { model.openAsset(Holding.ETH) }
        rule.waitUntil(20_000) { shown("View on Etherscan") || count("View on Etherscan") == 1 }
        rule.onRoot().performTouchInput { swipeUp(startY = centerY, endY = top) }
        waitFor("Received ETH")
    }
}
