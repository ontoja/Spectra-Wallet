package pl.adixlink.spectra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SitesTest {
    @Test
    fun turnsTypedTextIntoAnAddressOrASearch() {
        assertEquals("https://jup.ag", Sites.target(" jup.ag "))
        assertEquals("https://app.kamino.finance/lend?x=1", Sites.target("app.kamino.finance/lend?x=1"))
        assertEquals("https://raydium.io/swap", Sites.target("https://raydium.io/swap"))
        assertEquals("http://example.org", Sites.target("http://example.org"))
        assertEquals("https://duckduckgo.com/?q=solana+wallet", Sites.target("solana wallet"))
        assertEquals("https://duckduckgo.com/?q=javascript%3Aalert%281%29", Sites.target("javascript:alert(1)"))
        assertEquals("https://duckduckgo.com/?q=file%3A%2F%2F%2Fdata", Sites.target("file:///data"))
        assertEquals("https://duckduckgo.com/?q=1.5", Sites.target("1.5"))
        assertNull(Sites.target("   "))
    }

    @Test
    fun readsTheOriginOfSecurePagesOnly() {
        assertEquals("https://jup.ag", Sites.origin("https://Jup.ag/swap/SOL-USDC"))
        assertEquals("https://example.org:8443", Sites.origin("https://example.org:8443/x"))
        assertEquals("https://example.org", Sites.origin("https://example.org:443"))
        assertNull(Sites.origin("http://jup.ag"))
        assertNull(Sites.origin("https://user@jup.ag"))
        assertNull(Sites.origin("data:text/html,hi"))
        assertNull(Sites.origin(null))
        assertEquals("jup.ag", Sites.host("https://www.jup.ag"))
        assertEquals("jup.ag", Sites.shown("https://www.jup.ag/swap"))
        assertEquals("evil.example", Sites.shown("https://jup.ag@evil.example/a|b"))
        assertEquals("evil_site.example", Sites.shown("https://evil_site.example/jup.ag"))
    }
}
