package pl.adixlink.spectra.core

import java.io.IOException

class Jito(private val http: Http) {
    val rpc = SolanaRpc("https://mainnet.block-engine.jito.wtf/api/v1/transactions?bundleOnly=true", http)

    suspend fun tip(urgent: Boolean): Long {
        val floor = try {
            http.get("https://bundles.jito.wtf/api/v1/bundles/tip_floor").list.firstOrNull()
        } catch (_: IOException) {
            null
        }
        val usual = floor[if (urgent) "landed_tips_95th_percentile" else "landed_tips_75th_percentile"].double?.let { (it * 1_000_000_000).toLong() }
        return if (urgent) (usual ?: 300_000).coerceIn(100_000, 2_000_000) else (usual ?: 20_000).coerceIn(10_000, 200_000)
    }

    companion object {
        const val GUARD = "jitodontfront111111111111111111111111111111"
        val TIP_ACCOUNTS = listOf(
            "96gYZGLnJYVFmbjzopPSU6QiEV5fGqZNyN9nmNhvrZU5",
            "HFqU5x63VTqvQss8hp11i4wVV8bD44PvwucfZ2bU7gRe",
            "Cw8CFyM9FkoMi7K7Crf6HNQqf4uEMzpKw6QNghXLvLkY",
            "ADaUMid9yfUytqMBgopwjb2DTLSokTSzL1zt6iGPaS49",
            "DfXygSm4jCyNCybVYYK6DwvWqjKee8pbDmJGcLWNDXjh",
            "ADuUkR4vqLUMWXxW9gh6D6L8pMSawimctcNZ5pGwDcEt",
            "DttWaMuVvTiduZRnguLF7jNxTgiMBZ1hyAumKUiL2KRL",
            "3AVi9Tg9Uo68tJfuvoKvqKNWKkC5wPdSSdeBnizKZ6jT",
        )
    }
}
