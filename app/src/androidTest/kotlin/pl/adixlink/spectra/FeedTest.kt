package pl.adixlink.spectra

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.core.LitecoinClient
import pl.adixlink.spectra.core.Prices
import pl.adixlink.spectra.core.SolanaRpc
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class FeedTest {
    private val mine = "ltc1qw508d6qejxtdg4y5r3zarvary0c5xw7kgmn4n9"
    private val friend = "ltc1qfriend"
    private var funded = 50_000_000L
    private var broken = true
    private var asked = 0

    private val network = object : Http {
        override suspend fun get(url: String): JsonElement = when {
            url.endsWith("/txs") -> {
                asked++
                if (broken) throw IOException("dropped")
                Json.parseToJsonElement("""[{"txid":"${"ab".repeat(32)}","vin":[{"prevout":{"scriptpubkey_address":"$friend","value":60000000}}],"vout":[{"scriptpubkey_address":"$mine","value":$funded}],"fee":200,"status":{"confirmed":true,"block_time":1700000000}}]""")
            }
            "/address/" in url -> Json.parseToJsonElement("""{"address":"$mine","chain_stats":{"funded_txo_sum":$funded,"spent_txo_sum":0},"mempool_stats":{}}""")
            else -> throw IOException("offline")
        }

        override suspend fun post(url: String, body: String): JsonElement = throw IOException("offline")
    }

    @Test
    fun activityCatchesUpAfterTheNetworkDrops() = runBlocking {
        withContext(Dispatchers.Main) {
            val feed = Feed(SolanaRpc("https://rpc.example", network), Prices(network), "HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk", CoroutineScope(Dispatchers.Main + Job()), mine, LitecoinClient(network, false))
            suspend fun round(done: () -> Boolean) {
                feed.refreshNow()
                withTimeout(10_000) { while (!done()) delay(20) }
            }
            broken = false
            round { feed.litecoinEntries != null }
            assertEquals(50_000_000L, feed.litecoinEntries!!.single().change)
            funded = 70_000_000L
            broken = true
            round { feed.litecoinOffline }
            assertEquals(50_000_000L, feed.litecoinEntries!!.single().change)
            broken = false
            round { feed.litecoinEntries!!.single().change == 70_000_000L }
            val before = asked
            round { !feed.litecoinOffline }
            delay(300)
            assertEquals(before, asked)
            assertNull(feed.entries)
            feed.close()
        }
    }
}
