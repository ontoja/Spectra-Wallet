package pl.adixlink.spectra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import pl.adixlink.spectra.core.Holding
import pl.adixlink.spectra.core.Prices
import pl.adixlink.spectra.core.Risk
import pl.adixlink.spectra.core.RiskReader
import java.io.IOException

class TokenLookup(val mint: String) {
    var coin by mutableStateOf<Holding?>(null)
        private set
    var risk by mutableStateOf<Risk?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    suspend fun load(prices: Prices, reader: RiskReader) {
        problem = null
        try {
            val rules = reader.rules(mint)
            val listing = if (rules == null) null else prices.listings(listOf(mint))[mint]
            when {
                rules == null -> problem = "This address isn’t a Solana token. Check it and paste it again."
                listing == null -> problem = "Jupiter doesn’t know this token yet, so there is nowhere to buy it."
                listing.coin.decimals != rules.decimals -> problem = "Jupiter’s data about this token doesn’t match Solana. Don’t buy it."
                else -> {
                    risk = RiskReader.judge(listing, rules, System.currentTimeMillis())
                    coin = listing.coin
                }
            }
        } catch (_: IOException) {
            problem = "Can’t check this token right now. Try again in a moment."
        }
    }
}
