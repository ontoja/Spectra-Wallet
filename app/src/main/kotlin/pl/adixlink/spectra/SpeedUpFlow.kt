package pl.adixlink.spectra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.adixlink.spectra.core.BitcoinNetwork
import pl.adixlink.spectra.core.BitcoinSent
import pl.adixlink.spectra.core.BitcoinTx
import pl.adixlink.spectra.core.HttpFailure
import pl.adixlink.spectra.core.LitecoinPlan
import pl.adixlink.spectra.core.LitecoinRefused
import java.io.IOException

class SpeedUpFlow(private val network: BitcoinNetwork, private val original: String, scope: CoroutineScope) {
    var sent by mutableStateOf<BitcoinSent?>(null)
        private set
    var plan by mutableStateOf<LitecoinPlan?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var stage by mutableStateOf<SendStage?>(null)
        private set
    private var txid by mutableStateOf<String?>(null)
    val site = network.site

    init {
        scope.launch {
            try {
                val found = withContext(Dispatchers.Default) { network.wallet.sent(original) }
                when {
                    found == null -> problem = "Spectra can’t speed this one up, because it couldn’t prove that this wallet signed it."
                    found.confirmed -> problem = CONFIRMED
                    else -> {
                        val made = BitcoinTx.faster(found, network.coins(), network.fees().fast, network.change)
                        if (made.fee > MAX_FEE || made.fee <= found.fee || made.outputs[0] !== found.pay) problem = "The network fee looks too high right now. Try again later." else {
                            sent = found
                            plan = made
                        }
                    }
                }
            } catch (_: LitecoinRefused) {
                problem = "There’s no confirmed BTC left in your wallet to pay a higher fee. The payment will still go through, it just takes longer."
            } catch (_: IOException) {
                problem = "Can’t reach Bitcoin right now. Try again in a moment."
            }
        }
    }

    fun start(): Boolean {
        if (plan == null || stage != null) return false
        stage = SendStage.Sending
        return true
    }

    suspend fun submit(key: ByteArray) {
        val ready = plan ?: return
        stage = try {
            val signed = withContext(Dispatchers.Default) { network.sign(ready, key) }
            if (signed == null) SendStage.NotSent("Spectra stopped this because the signed transaction didn’t match what you reviewed. Your first payment is still on its way.") else {
                txid = signed.txid
                network.broadcast(signed)
                SendStage.Sent
            }
        } catch (failure: HttpFailure) {
            if (failure.status in 400..499) SendStage.NotSent("The Bitcoin network didn’t take the higher fee, most likely because your first payment just confirmed. You pay only its fee.") else SendStage.Unclear
        } catch (_: IOException) {
            SendStage.Unclear
        }
    }

    fun explorer(): String? = txid?.let(network::explorer)

    private companion object {
        const val CONFIRMED = "This payment has already confirmed, so there is nothing to speed up."
        const val MAX_FEE = 1_000_000L
    }
}
