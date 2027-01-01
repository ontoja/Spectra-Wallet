package pl.adixlink.spectra.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.math.BigInteger
import java.security.SecureRandom

class LiveTest {
    private val http = UrlHttp()
    private val rpc = SolanaRpc("https://api.devnet.solana.com", http)

    private fun fresh() = Base58.encode(SolanaKeys.publicKey(ByteArray(32).also(SecureRandom()::nextBytes)))

    @Test
    fun readsSolanaThroughTheServerOrTheOpenNode() = runBlocking {
        assumeTrue(System.getenv("SPECTRA_LIVE") == "1")
        val main = SolanaRpc("https://spectra-api.adixlink.pl/solana/mainnet", http, "https://api.mainnet-beta.solana.com")
        repeat(3) { assertTrue(main.call("getEpochInfo")["absoluteSlot"].long!! > 300_000_000) }
        assertEquals(Holding.SOL_DECIMALS, WalletReader(main).holdings(fresh()).first().decimals)
    }

    @Test
    fun simulatesOnDevnet() = runBlocking {
        assumeTrue(System.getenv("SPECTRA_LIVE") == "1")
        val usdc = "4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU"
        val wallets = rpc.call("getSignaturesForAddress", text(usdc), options { put("limit", number(5)) }).list.mapNotNull { it["signature"].text }.mapNotNull {
            rpc.call("getTransaction", text(it), options {
                put("encoding", text("jsonParsed"))
                put("maxSupportedTransactionVersion", number(1))
            })["transaction"]["message"]["accountKeys"].list.firstOrNull()["pubkey"].text
        }.distinct()
        val transfers = Transfers(rpc)
        var sol = 0
        var token = 0
        for (wallet in wallets) {
            val holdings = WalletReader(rpc).holdings(wallet)
            val lamports = holdings.first().amount.toLong()
            println("wallet with ${Format.amount(holdings.first().amount, 9)} SOL and ${holdings.size - 1} tokens")
            if (lamports < 20_000_000) continue
            val rate = transfers.feeRate(wallet)
            val ready = transfers.plan(wallet, fresh(), holdings.first(), BigInteger.valueOf(1_000_000), lamports, rate)
            assertEquals(BigInteger.valueOf(1_000_000), (ready as PlanResult.Ready).plan.arrives)
            val payment = transfers.plan(wallet, fresh(), holdings.first(), BigInteger.valueOf(1_000_000), lamports, rate, fresh()) as PlanResult.Ready
            assertTrue(transfers.takesOnly(payment.plan))
            sol++
            holdings.firstOrNull { it.mint == usdc }?.let {
                val result = transfers.plan(wallet, fresh(), it, BigInteger.ONE, lamports, rate)
                val plan = (result as PlanResult.Ready).plan
                assertEquals(BigInteger.ONE, plan.arrives)
                val paid = transfers.plan(wallet, fresh(), it, BigInteger.ONE, lamports, rate, fresh()) as PlanResult.Ready
                assertTrue(transfers.takesOnly(paid.plan))
                println("token: fee ${plan.fee}, account ${plan.accountCost}")
                token++
            }
            if (token == 1) History(rpc, wallet, holdings.drop(1).take(3).flatMap { it.accounts }.map { it.address }).next(8).forEach { println("${it.kind} ${it.outgoing?.amount} ${it.incoming?.amount} ${it.other?.take(4)}") }
            if (token > 0) break
        }
        assertTrue(sol > 0)
        assertTrue(token > 0)
    }

    private suspend fun stakers(network: SolanaRpc): List<String> =
        network.call("getSignaturesForAddress", text(Programs.STAKE), options { put("limit", number(25)) }).list.filter { it["err"] == null }.mapNotNull { it["signature"].text }.take(12).mapNotNull {
            kotlinx.coroutines.delay(400)
            network.call("getTransaction", text(it), options {
                put("encoding", text("jsonParsed"))
                put("maxSupportedTransactionVersion", number(1))
            })["transaction"]["message"]["accountKeys"].list.firstOrNull()["pubkey"].text
        }.distinct()

    private suspend fun tryStaking(name: String, network: SolanaRpc, stakes: Stakes, validators: Validators, first: String?) {
        var staked = false
        var moved = 0
        for (wallet in listOfNotNull(first) + stakers(network)) {
            kotlinx.coroutines.delay(1_500)
            val lamports = network.value("getBalance", text(wallet), options()).long ?: 0
            val positions = try {
                stakes.positions(wallet)
            } catch (failure: java.io.IOException) {
                println("$name ${wallet.take(4)} positions failed: ${failure.message}")
                continue
            }
            println("$name ${wallet.take(4)} has ${Format.amount(BigInteger.valueOf(lamports), 9)} SOL and ${positions.accounts.map { "${it.state} ${Format.amount(BigInteger.valueOf(it.lamports), 9)} at ${it.vote?.let { vote -> validators.all[vote]?.label }}" }}")
            if (!staked && lamports > 2_100_000_000) {
                val plan = stakes.delegate(wallet, validators.suggested.first(), 2_000_000_000)
                println("$name delegate to ${plan.validator?.label}: fee ${plan.fee}, deposit ${plan.deposit}, left ${plan.solLeft}, account ${plan.account}, size ${plan.compiled.size}")
                assertEquals(lamports - 2_000_000_000 - plan.deposit - plan.fee, plan.solLeft)
                try {
                    stakes.delegate(wallet, validators.suggested.first(), 1_000)
                    throw AssertionError("A tiny stake was accepted")
                } catch (refused: StakeRefused) {
                    println("$name tiny stake: ${refused.refusal}")
                }
                staked = true
            }
            for (account in positions.accounts.take(2)) {
                kotlinx.coroutines.delay(1_000)
                val result = try {
                    val plan = if (account.state == StakeState.Inactive || account.state == StakeState.Idle) stakes.withdraw(wallet, account.address) else stakes.deactivate(wallet, account.address)
                    moved++
                    "${plan.move} ${plan.amount} fee ${plan.fee} left ${plan.solLeft}"
                } catch (refused: StakeRefused) {
                    refused.refusal.toString()
                }
                println("$name ${account.state} -> $result")
            }
            if (staked && moved >= 2) break
        }
        assertTrue(staked)
        assertTrue(moved > 0)
    }

    @Test
    fun simulatesStaking() = runBlocking {
        assumeTrue(System.getenv("SPECTRA_LIVE") == "1")
        val mainnet = SolanaRpc(System.getenv("SPECTRA_MAINNET") ?: "https://api.mainnet-beta.solana.com", http)
        val whale = System.getenv("SPECTRA_WALLET") ?: "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM"
        for ((name, network, stakes) in listOf(Triple("devnet", rpc, Stakes(rpc, null)), Triple("mainnet", mainnet, Stakes(mainnet)))) {
            val epoch = stakes.epoch()
            println("$name epoch ${epoch.number}, ${epoch.left / 60_000} of ${epoch.length / 60_000} minutes left, ${"%.1f".format(epoch.perYear)} a year")
            val plain = stakes.validators()
            val validators = plain.named(stakes.names())
            println("$name ${validators.all.size} validators, ${validators.all.values.count { it.name != null }} named, minimum ${stakes.minimum()}")
            validators.suggested.take(8).forEach { println("  ${it.label}, ${it.fee}% fee, ${it.stake / 1_000_000_000} SOL, ${validators.yearly(it)?.let { rate -> Format.percent(rate * 100) }}") }
            assertTrue(validators.suggested.isNotEmpty())
            assertTrue(validators.suggested.all { it.online })
            val pool = stakes.pool()
            if (pool != null) {
                println("$name pool: 1 SOL = ${Format.exact(pool.tokens(1_000_000_000), 9)} JitoSOL, yearly ${pool.yearly(epoch)?.let { Format.percent(it * 100) }}, open ${pool.open}")
                val before = WalletReader(network).holdings(whale).first().amount.toLong()
                val plan = stakes.deposit(whale, 1_000_000_000)
                println("$name deposit: arrives ${Format.exact(plan.arrives, 9)}, fee ${plan.fee}, deposit ${plan.deposit}, left ${plan.solLeft}, size ${plan.compiled.size}")
                assertEquals(before - 1_000_000_000 - plan.deposit - plan.fee, plan.solLeft)
                assertEquals(1.0, plan.arrives.toDouble() / pool.tokens(1_000_000_000).toDouble(), 0.0005)
            }
            tryStaking(name, network, stakes, validators, whale.takeIf { pool != null })
        }
    }

    @Test
    fun readsCandles() = runBlocking {
        assumeTrue(System.getenv("SPECTRA_LIVE") == "1")
        val prices = Prices(http)
        val coins = listOf(Holding.SOL_MINT, "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263")
        val listed = prices.tokens(coins)
        for (coin in coins) for (range in Range.entries) {
            val price = checkNotNull(listed[coin]?.price)
            val now = System.currentTimeMillis()
            val source = prices.candles(coin, range, price)
            val candles = checkNotNull(Candles.build(source, range, now))
            println("${listed[coin]?.symbol} ${range.label}: ${source.size} prices, ${candles.list.size} of ${candles.slots} candles, ${Format.usd(candles.low)} to ${Format.usd(candles.high)}, last ${Format.usd(candles.list.last().close)}, live ${Format.usd(price)}")
            assertEquals(1.0, candles.list.last().close / price, 0.05)
            if (coin != Holding.SOL_MINT) kotlinx.coroutines.delay(4_000)
        }
    }

    @Test
    fun readsPrices() = runBlocking {
        assumeTrue(System.getenv("SPECTRA_LIVE") == "1")
        val bonk = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
        val prices = Prices(http)
        val tokens = prices.tokens(listOf(Holding.SOL_MINT, bonk, "4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU"))
        tokens.forEach { (mint, info) -> println("${Address.short(mint)} ${info.name} ${info.symbol} ${info.price?.let(Format::usd)} ${info.change?.let(Format::percent)} verified=${info.verified}") }
        assertEquals(2, tokens.size)
        for (range in Range.entries) {
            val chart = Chart.build(listOf(ChartPart(1.0, checkNotNull(tokens[Holding.SOL_MINT]?.price), prices.history(null, range))), 0.0, range, System.currentTimeMillis())
            println("${range.label} from ${Format.usd(chart.start)} ${Format.percent(chart.read().percent)}")
            assertTrue(chart.start > 0)
        }
        assertTrue(prices.history(bonk, Range.Day).size > 50)
    }

    @Test
    fun simulatesSwapsOnMainnet() = runBlocking {
        assumeTrue(System.getenv("SPECTRA_LIVE") == "1")
        val mainnet = SolanaRpc("https://api.mainnet-beta.solana.com", http)
        val swaps = Swaps(mainnet, http)
        val whale = System.getenv("SPECTRA_WALLET") ?: "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM"
        val popular = listOf(
            "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB", "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN",
            "J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn", "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263",
        )
        val prices = Prices(http)
        val listings = prices.listings(popular + Holding.SOL_MINT)
        popular.forEach { assertTrue(it, checkNotNull(listings[it]).coin.trusted) }
        val recent = http.get("https://api.jup.ag/tokens/v2/toptraded/1h?limit=100").list.filter { !it["isVerified"].bool }.mapNotNull { it["id"].text }.take(6)
        val sol = Holding.sol(BigInteger.valueOf(1_000_000_000_000), listings[Holding.SOL_MINT]?.coin?.info)
        val risks = RiskReader(mainnet)
        for (listing in popular.take(1).mapNotNull { listings[it] } + prices.listings(recent).values) {
            val rules = checkNotNull(risks.rules(checkNotNull(listing.coin.mint)))
            val risk = RiskReader.judge(listing, rules, System.currentTimeMillis())
            kotlinx.coroutines.delay(2_500)
            val result = try {
                val quote = swaps.quote(whale, sol, listing.coin, BigInteger.valueOf(100_000_000))
                val plan = swaps.plan(whale, quote)
                "gets ${Format.amount(plan.arrives, listing.coin.decimals)} quoted ${Format.amount(quote.arrives, listing.coin.decimals)} min ${Format.amount(quote.minimum, listing.coin.decimals)} fee ${plan.fee} tip ${plan.tip} setup ${plan.setupCost} size ${plan.compiled.size}"
            } catch (refused: SwapRefused) {
                refused.refusal.toString()
            }
            println("${listing.coin.symbol} ${risk.level} ${risk.findings.filter { it.severity != RiskLevel.None }.map { "${it.sign} ${it.number ?: ""}" }} -> $result")
        }
        val held = WalletReader(mainnet).holdings(whale).filter { it.mint in popular }
        for (holding in held.take(2)) {
            kotlinx.coroutines.delay(2_500)
            val ata = holding.accounts.firstOrNull { it.address == Address.tokenAccount(whale, checkNotNull(holding.mint), holding.program) } ?: continue
            val quote = swaps.quote(whale, holding, sol, ata.amount / BigInteger.valueOf(1000))
            val plan = try {
                swaps.plan(whale, quote)
            } catch (refused: SwapRefused) {
                println("sell ${holding.mint?.take(4)} ${refused.refusal}")
                continue
            }
            println("sell ${holding.mint?.take(4)} gets ${Format.amount(plan.arrives, 9)} SOL quoted ${Format.amount(quote.arrives, 9)} setup ${plan.setupCost}")
        }
    }

    @Test
    fun simulatesOnEthereum() = runBlocking {
        assumeTrue(System.getenv("SPECTRA_LIVE") == "1")
        val client = EthereumClient(http, test = false)
        val seed = Mnemonic.seed(Mnemonic.toWords(ByteArray(16).also(SecureRandom()::nextBytes)), "")
        val key = EthereumKeys.privateKey(seed)
        val me = EthereumKeys.address(seed)
        val fees = client.fees()
        println("base ${fees.base} slow ${fees.slow} normal ${fees.normal} fast ${fees.fast} wei")
        val rich = "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045"
        val held = client.balances(rich)
        println(held.map { (asset, units) -> "${Format.amount(units, asset.decimals)} ${asset.symbol}" })
        val ether = BigInteger.TEN.pow(18)
        val send = client.send(rich, me, EthereumAsset.Eth, ether / BigInteger.TEN, false, fees, fees.normal)
        val all = client.send(rich, me, EthereumAsset.Eth, ether, true, fees, fees.normal)
        assertEquals(held.getValue(EthereumAsset.Eth), all.amount + all.feeAtMost)
        println("send fee ${Format.exact(send.fee, 18)} ETH, at most ${Format.exact(send.feeAtMost, 18)} ETH")
        held.filter { it.key != EthereumAsset.Eth && it.value > BigInteger.TEN.pow(4) }.keys.forEach { asset ->
            val plan = client.send(rich, me, asset, BigInteger.TEN.pow(4), false, fees, fees.normal)
            println("${asset.symbol} gas ${plan.tx.gas}")
        }
        val stake = client.stake(rich, ether, fees, fees.normal)
        println("stake gas ${stake.tx.gas}, arrives ${Format.exact(stake.arrives, 18)} stETH")

        val permit = WithdrawalPermit(ether / BigInteger.TWO, BigInteger.ZERO)
        val steth = EthereumAsset.Steth.contract(false)!!
        val queue = "0x889edc2edab5f40e902b864ad4d7ade8e412f9b1"
        val data = client.permitted(me, permit, key)
        val body = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"traceTransfers":true,"blockStateCalls":[{"stateOverrides":{"$me":{"balance":"0x56bc75e2d63100000"}},"calls":[
            {"from":"$me","to":"$steth","value":"0xde0b6b3a7640000","data":"0x${Hex.of(Abi.call("submit(address)", Abi.address(EthereumAddress.ZERO)))}"},
            {"from":"$me","to":"$queue","data":"0x${Hex.of(data)}"}]}]}""",
        )
        val calls = SolanaRpc("https://ethereum-rpc.publicnode.com", http).call("eth_simulateV1", body, text("latest")).list.first()["calls"].list
        calls.forEach { println("status ${it["status"].text} gas ${Hex.number(it["gasUsed"].text)} ${it["error"]["message"].text.orEmpty()}") }
        assertTrue(calls.all { it["status"].text == "0x1" })
        val lido = LidoStats(http)
        println("Lido yearly ${lido.yearly()}, wait ${lido.wait()?.div(86_400_000.0)} days")
        println("Hoodi ${EthereumClient(http, test = true).balances(me)}")
        val prices = Prices(http)
        println("ETH ${prices.ether()}, ${prices.ethereumTokens()}")
    }

    @Test
    fun simulatesLikeARealBlock() = runBlocking {
        assumeTrue(System.getenv("SPECTRA_LIVE") == "1")
        val rich = "0xd8da6bf26964af9d7eed9e03e53415d37aa96045"
        val weth = "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"
        val sent = BigInteger.TEN.pow(15)
        for (server in listOf("https://ethereum-rpc.publicnode.com", "https://eth.drpc.org")) {
            val rpc = EthereumRpc(listOf(server), http)
            val block = EthereumBlock(BigInteger.valueOf(90_000_000), BigInteger.valueOf(1_000_000), BigInteger.valueOf(400_000_000), 100_000)
            val effects = rpc.simulate(rich, listOf(EthereumCall(weth, sent, Abi.call("deposit()"))), block).single()
            println("$server worked ${effects.worked}, gas ${effects.gas}, ${effects.changes}")
            assertTrue(effects.worked)
            assertEquals(sent.negate(), effects.changes[EthereumEffects.ETH])
        }
    }

    @Test
    fun readsLitecoinTestnet() = runBlocking {
        assumeTrue(System.getenv("SPECTRA_LIVE") == "1")
        val client = LitecoinClient(http, true)
        val busy = "tltc1q298amqxhrl9vhtnx7zmslgy2k7vm04k370qlqw"
        val fees = client.fees()
        val balance = client.balance(busy)
        val coins = client.coins(busy)
        val history = client.history(busy)
        println("rates ${fees.slow} ${fees.normal} ${fees.fast}, ${balance.confirmed} + ${balance.pending}, ${coins.size} coins")
        history.take(4).forEach { println("${it.txid.take(8)} ${it.change} fee ${it.fee} at ${it.time} ${it.other?.take(10)}") }
        assertEquals(balance.total, coins.sumOf { it.value })
        assertTrue(balance.total > 0)
        assertTrue(history.isNotEmpty())
        assertEquals(0L, client.balance(LitecoinKeys.address(ByteArray(64).also(SecureRandom()::nextBytes), true)).total)
    }

    @Test
    fun everyFreshLitecoinServerSaysTheSame() = runBlocking {
        assumeTrue(System.getenv("SPECTRA_LIVE") == "1")
        val busy = "ltc1qkmt9ufp5zcv05yj9f84978dczq0pevudhysx7p"
        val now = System.currentTimeMillis() / 1000
        val sources = listOf(LitecoinSpace(http), Blockbook(http, "litecoin.atomicwallet.io"), Blockbook(http, "blockbook.ltc.zelcore.io"))
        val fresh = sources.filter { source -> (now - source.tip()).also { println("${source::class.simpleName} is $it s behind") } < 7200 }
        assertTrue(fresh.isNotEmpty())
        val client = LitecoinClient(http, false)
        val balance = client.balance(busy)
        assertEquals(setOf(balance.total), fresh.map { it.balance(busy).total }.toSet())
        assertEquals(balance.total, client.coins(busy).sumOf { it.value })
        val history = client.history(busy)
        history.take(3).forEach { println("${it.txid.take(8)} ${it.change} fee ${it.fee} at ${it.time} ${it.other?.take(10)}") }
        assertTrue(history.size > 5)
        assertTrue(client.fees().fast in 1..500)
    }

    @Test
    fun readsBitcoin() = runBlocking {
        assumeTrue(System.getenv("SPECTRA_LIVE") == "1")
        val seed = Mnemonic.seed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "), "")
        for (test in listOf(true, false)) {
            val client = BitcoinClient(http, test)
            val fees = client.fees()
            val wallet = BitcoinWallet(BitcoinAccount.of(BitcoinAccount.node(seed, test), test), client)
            val start = System.currentTimeMillis()
            wallet.refresh()
            val searched = System.currentTimeMillis() - start
            val coins = wallet.coins()
            val history = wallet.history()
            println("test $test rates ${fees.slow} ${fees.normal} ${fees.fast}, ${wallet.balance.confirmed} + ${wallet.balance.pending}, ${coins.size} coins, ${history.size} entries, search $searched ms, next ${wallet.receiving(true)}")
            history.take(4).forEach { println("${it.txid.take(8)} ${it.change} fee ${it.fee} at ${it.time} ${it.other?.take(10)}") }
            assertEquals(wallet.balance.total, coins.sumOf { it.value })
            assertTrue(history.isNotEmpty())
        }
    }
}
