package pl.adixlink.spectra

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.AtomicFile
import pl.adixlink.spectra.core.AttemptStore
import pl.adixlink.spectra.core.Attempts
import pl.adixlink.spectra.core.BootClock
import pl.adixlink.spectra.core.VaultStore
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class FileStore(context: Context, name: String) : VaultStore {
    private val file = AtomicFile(File(context.noBackupFilesDir, name))

    val exists: Boolean get() = file.baseFile.exists()

    override fun read(): ByteArray? = if (exists) file.readFully() else null

    override fun write(bytes: ByteArray) {
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    fun delete() = file.delete()
}

class PreferenceAttempts(context: Context) : AttemptStore {
    private val preferences = context.getSharedPreferences("attempts", Context.MODE_PRIVATE)

    override var attempts: Attempts
        get() = Attempts(preferences.getInt("failures", 0), preferences.getLong("at", 0), preferences.getInt("boot", 0))
        set(value) {
            if (!preferences.edit().putInt("failures", value.failures).putLong("at", value.at).putInt("boot", value.boot).commit()) throw IOException("No space left")
        }
}

class DeviceClock(private val context: Context) : BootClock {
    override val elapsed: Long get() = SystemClock.elapsedRealtime()
    override val bootCount: Int get() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
}

class SentPayments(context: Context) {
    private val preferences = context.getSharedPreferences("payments", Context.MODE_PRIVATE)

    fun sent(owner: String, link: String): Boolean = preferences.getLong(mark(owner, link), 0) > System.currentTimeMillis()

    fun keep(owner: String, link: String, millis: Long) {
        val now = System.currentTimeMillis()
        val edit = preferences.edit()
        preferences.all.filterValues { it is Long && it < now }.keys.forEach(edit::remove)
        edit.putLong(mark(owner, link), now + millis).commit()
    }

    fun drop(owner: String, link: String) = preferences.edit().remove(mark(owner, link)).apply()

    private fun mark(owner: String, link: String) = MessageDigest.getInstance("SHA-256").digest("$owner $link".toByteArray()).joinToString("") { "%02x".format(it) }
}
