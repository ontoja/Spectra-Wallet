package pl.adixlink.spectra

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import pl.adixlink.spectra.core.DeviceKey
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

const val KEYSTORE = "AndroidKeyStore"

fun deviceKeystore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

class KeystoreKey(private val alias: String) : DeviceKey {
    val exists: Boolean get() = deviceKeystore().containsAlias(alias)

    fun create() {
        try {
            generate(strongBox = true)
        } catch (_: StrongBoxUnavailableException) {
            generate(strongBox = false)
        }
    }

    fun delete() = deviceKeystore().deleteEntry(alias)

    override fun mac(data: ByteArray): ByteArray {
        val key = checkNotNull(deviceKeystore().getKey(alias, null) as? SecretKey)
        return Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(data)
    }

    private fun generate(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN).setIsStrongBoxBacked(strongBox).build()
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE).apply { init(spec) }.generateKey()
    }
}
