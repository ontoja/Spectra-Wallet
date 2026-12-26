package pl.adixlink.spectra

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import pl.adixlink.spectra.core.Secret
import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

sealed interface FingerprintResult {
    class Opened(val secret: Secret) : FingerprintResult
    data object Cancelled : FingerprintResult
    data object PinInstead : FingerprintResult
    data object Changed : FingerprintResult
}

class Fingerprint(private val context: Context) {
    private val store = FileStore(context, "fingerprint")

    val available: Boolean
        get() = context.getSystemService(BiometricManager::class.java).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    val enabled: Boolean get() = store.exists

    fun disable() {
        store.delete()
        deviceKeystore().deleteEntry(ALIAS)
    }

    fun enable(activity: Activity, secret: Secret, done: (Boolean) -> Unit) {
        disable()
        val cipher = try {
            cipher().apply { init(Cipher.ENCRYPT_MODE, newKey()) }
        } catch (_: GeneralSecurityException) {
            return done(false)
        }
        ask(activity, "Turn on fingerprint", "Cancel", cipher, { done(false) }) { confirmed ->
            if (confirmed == null) return@ask done(false)
            val plain = secret.encode()
            val saved = try {
                store.write(confirmed.iv + confirmed.doFinal(plain))
                true
            } catch (_: GeneralSecurityException) {
                false
            } catch (_: IOException) {
                false
            }
            plain.fill(0)
            done(saved)
        }
    }

    fun open(activity: Activity, title: String = "Unlock Spectra", done: (FingerprintResult) -> Unit) {
        val bytes = store.read() ?: return done(FingerprintResult.Changed)
        val cipher = try {
            val key = deviceKeystore().getKey(ALIAS, null) as? SecretKey ?: throw KeyPermanentlyInvalidatedException()
            cipher().apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, IV)) }
        } catch (_: GeneralSecurityException) {
            disable()
            return done(FingerprintResult.Changed)
        }
        ask(activity, title, "Use PIN", cipher, { done(FingerprintResult.PinInstead) }) { confirmed ->
            if (confirmed == null) return@ask done(FingerprintResult.Cancelled)
            val plain = try {
                confirmed.doFinal(bytes, IV, bytes.size - IV)
            } catch (_: GeneralSecurityException) {
                disable()
                return@ask done(FingerprintResult.Changed)
            }
            done(FingerprintResult.Opened(Secret.decode(plain)))
            plain.fill(0)
        }
    }

    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")

    private fun newKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            .setInvalidatedByBiometricEnrollment(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }

    private fun ask(activity: Activity, title: String, cancel: String, cipher: Cipher, instead: () -> Unit, done: (Cipher?) -> Unit) {
        val executor = activity.mainExecutor
        BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setAllowedAuthenticators(BIOMETRIC_STRONG)
            .setConfirmationRequired(false)
            .setNegativeButton(cancel, executor) { _, _ -> instead() }
            .build()
            .authenticate(
                BiometricPrompt.CryptoObject(cipher),
                CancellationSignal(),
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = done(result.cryptoObject?.cipher)
                    override fun onAuthenticationError(code: Int, message: CharSequence) = if (code in GAVE_UP) done(null) else instead()
                },
            )
    }

    private companion object {
        const val ALIAS = "spectra.fingerprint"
        const val IV = 12
        val GAVE_UP = setOf(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT)
    }
}
