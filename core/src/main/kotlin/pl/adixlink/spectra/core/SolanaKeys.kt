package pl.adixlink.spectra.core

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object SolanaKeys {
    private const val HARDENED = 0x80000000.toInt()

    fun privateKey(seed: ByteArray, account: Int = 0): ByteArray {
        require(account >= 0)
        var node = hmac("ed25519 seed".toByteArray(), seed)
        for (step in intArrayOf(44, 501, account, 0)) {
            val data = ByteBuffer.allocate(37).put(0).put(node, 0, 32).putInt(step or HARDENED).array()
            val next = hmac(node.copyOfRange(32, 64), data)
            node.fill(0)
            data.fill(0)
            node = next
        }
        return node.copyOf(32).also { node.fill(0) }
    }

    fun publicKey(privateKey: ByteArray): ByteArray = Ed25519PrivateKeyParameters(privateKey, 0).generatePublicKey().encoded

    fun address(seed: ByteArray, account: Int = 0): String {
        val key = privateKey(seed, account)
        return Base58.encode(publicKey(key)).also { key.fill(0) }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(key, "HmacSHA512")) }.doFinal(data)
}
