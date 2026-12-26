package pl.adixlink.spectra.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TypedDataTest {
    private val vectors = Json.parseToJsonElement(javaClass.getResource("/typed.json")!!.readText())
    private val key = Hex.read(vectors["key"].text)!!
    private fun case(name: String): JsonElement = vectors["typed"].list.first { it["name"].text == name }
    private fun json(name: String) = case(name)["json"].text!!
    private fun data(name: String) = TypedData.read(json(name))!!

    @Test
    fun signaturesMatchEthers() {
        vectors["typed"].list.forEach { one ->
            val data = TypedData.read(one["json"].text!!)
            assertNotNull(one["name"].text, data)
            assertEquals(one["name"].text, one["digest"].text, "0x" + Hex.of(data!!.digest))
            assertEquals(one["signature"].text, EthereumMessage.sign(data.digest, key))
        }
        assertEquals("0xbe609aee343fb3c4b28e1df9e632fca64fcfaede20f02e86244efddf30957bd2", case("mail")["digest"].text)
        val message = vectors["message"]
        val digest = EthereumMessage.digest(message["text"].text!!.toByteArray())
        assertEquals(message["digest"].text, "0x" + Hex.of(digest))
        assertEquals(message["signature"].text, EthereumMessage.sign(digest, key))
        assertEquals("example.com", EthereumMessage.signInDomain(message["text"].text!!))
        assertEquals(vectors["address"].text, EthereumMessage.signInAddress(message["text"].text!!))
    }

    @Test
    fun spendingPermitsAreRecognized() {
        val permit = data("permit").risk as TypedRisk.Spending
        assertTrue(permit.unlimited)
        assertEquals(listOf("0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"), permit.tokens)
        assertEquals("0x3fC91A3afd70395Cd496C647d5a6CC9D4B2b7FAD", permit.spender)
        val second = data("permit2").risk as TypedRisk.Spending
        assertEquals(false, second.unlimited)
        assertEquals(permit.tokens, second.tokens)
        assertNull(data("mail").risk)
        assertEquals("Ether Mail", data("mail").app)
        assertEquals(listOf("from", "name", "wallet", "to", "name", "wallet", "contents"), data("mail").facts.map { it.name })
    }

    private fun authorization(primary: String, fields: String, message: String) =
        TypedData.read("""{"types":{"$primary":[$fields]},"primaryType":"$primary","domain":{"name":"USD Coin","version":"2","chainId":1,"verifyingContract":"0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48"},"message":$message}""")!!

    @Test
    fun paymentsHiddenInMessagesAreRecognized() {
        val people = "\"from\":\"0xCD2a3d9F938E13CD947Ec05AbC7FE734Df8DD826\",\"to\":\"0xbBbBBBBbbBBBbbbBbbBbbbbBBbBbbbbBbBbbBBbB\""
        listOf("TransferWithAuthorization", "ReceiveWithAuthorization").forEach { primary ->
            val risk = authorization(
                primary,
                "{\"name\":\"from\",\"type\":\"address\"},{\"name\":\"to\",\"type\":\"address\"},{\"name\":\"value\",\"type\":\"uint256\"},{\"name\":\"validAfter\",\"type\":\"uint256\"},{\"name\":\"validBefore\",\"type\":\"uint256\"},{\"name\":\"nonce\",\"type\":\"bytes32\"}",
                "{$people,\"value\":\"25000000\",\"validAfter\":\"0\",\"validBefore\":\"1900000000\",\"nonce\":\"0x${"11".repeat(32)}\"}",
            ).risk as TypedRisk.Payment
            assertEquals("0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48", risk.token)
            assertEquals("0xbBbBBBBbbBBBbbbBbbBbbbbBBbBbbbbBbBbbBBbB", risk.to)
            assertEquals(java.math.BigInteger.valueOf(25_000_000), risk.amount)
        }
        val cancel = authorization("CancelAuthorization", "{\"name\":\"authorizer\",\"type\":\"address\"},{\"name\":\"nonce\",\"type\":\"bytes32\"}", "{\"authorizer\":\"0xCD2a3d9F938E13CD947Ec05AbC7FE734Df8DD826\",\"nonce\":\"0x${"11".repeat(32)}\"}")
        assertNull(cancel.risk)
        val meta = authorization("MetaTransaction", "{\"name\":\"nonce\",\"type\":\"uint256\"},{\"name\":\"from\",\"type\":\"address\"},{\"name\":\"functionSignature\",\"type\":\"bytes\"}", "{\"nonce\":1,\"from\":\"0xCD2a3d9F938E13CD947Ec05AbC7FE734Df8DD826\",\"functionSignature\":\"0xa9059cbb\"}")
        assertEquals(TypedRisk.WalletControl, meta.risk)
    }

    @Test
    fun ordersAndManagersAreRecognized() {
        val people = "{\"name\":\"owner\",\"type\":\"address\"},{\"name\":\"manager\",\"type\":\"address\"},{\"name\":\"isAllowed\",\"type\":\"bool\"}"
        val manager = authorization("Authorization", people, "{\"owner\":\"0xCD2a3d9F938E13CD947Ec05AbC7FE734Df8DD826\",\"manager\":\"0xbBbBBBBbbBBBbbbBbbBbbbbBBbBbbbbBbBbbBBbB\",\"isAllowed\":true}").risk as TypedRisk.Spending
        assertEquals("0xbBbBBBBbbBBBbbbBbbBbbbbBBbBbbbbBbBbbBBbB", manager.spender)
        listOf("LimitOrder", "RfqOrder", "Maker").forEach { assertEquals(TypedRisk.Selling, authorization(it, "{\"name\":\"salt\",\"type\":\"uint256\"}", "{\"salt\":\"1\"}").risk) }
    }

    @Test
    fun onlySignedFieldsAreShown() {
        val extra = json("mail").replace("\"contents\":\"Hello, Bob!\"", "\"contents\":\"Hello, Bob!\",\"spender\":\"0xCD2a3d9F938E13CD947Ec05AbC7FE734Df8DD826\"").replace("\"version\":\"1\"", "\"version\":\"1\",\"note\":\"trust me\"")
        val read = TypedData.read(extra)!!
        assertEquals(case("mail")["digest"].text, "0x" + Hex.of(read.digest))
        assertTrue(read.facts.none { it.name == "spender" })
        assertNull(read.risk)
    }

    @Test
    fun brokenDataIsRefused() {
        val mail = json("mail")
        listOf(
            mail.replace("\"contents\":\"Hello, Bob!\"", "\"contents\":5"),
            mail.replace(",\"contents\":\"Hello, Bob!\"", ""),
            mail.replace("\"type\":\"Person\"", "\"type\":\"Nobody\""),
            mail.replace("\"primaryType\":\"Mail\"", "\"primaryType\":\"Other\""),
            mail.replace("0xbBbBBBBbbBBBbbbBbbBbbbbBBbBbbbbBbBbbBBbB", "0xbBbB"),
            json("everything").replace("127", "128"),
            json("everything").replace("65535", "65536"),
            json("everything").replace("[1,2]", "[1,2,3]"),
            json("everything").replace("0xffffff", "0xffff"),
            json("permit").replace("\"nonce\":0", "\"nonce\":0.5"),
            json("permit").replace("\"nonce\":0", "\"nonce\":-1"),
            """{"types":{"A":[{"name":"a","type":"A"}]},"primaryType":"A","domain":{},"message":{"a":{"a":{"a":{}}}}}""",
            "{}", "[]", "x",
        ).forEach { assertNull(it, TypedData.read(it)) }
    }
}
