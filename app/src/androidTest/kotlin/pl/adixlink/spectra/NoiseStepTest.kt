package pl.adixlink.spectra

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.core.Http
import pl.adixlink.spectra.ui.SpectraApp
import java.io.File
import java.io.IOException
import java.util.Random
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class NoiseStepTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val network = object : Http {
        override suspend fun get(url: String): JsonElement = throw IOException()
        override suspend fun post(url: String, body: String): JsonElement = throw IOException()
    }

    private class Desk(private val still: Boolean = false) : GrainSource {
        @Volatile var light = 9f
        @Volatile var on = false

        override fun start(onGrain: (Grain) -> Unit, onFail: () -> Unit) {
            on = true
            thread {
                val dice = Random(4)
                while (on) {
                    onGrain(Grain(ShortArray(CameraGrain.SIDE * CameraGrain.SIDE) { if (still) 64 else (64 + dice.nextGaussian() * 6).toInt().toShort() }, light))
                    Thread.sleep(33)
                }
            }
        }

        override fun stop() {
            on = false
        }
    }

    private lateinit var model: AppModel

    @Before
    fun allow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.CAMERA)
    }

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    private fun open(desk: Desk) {
        rule.runOnUiThread { model = AppModel(rule.activity.applicationContext as Application, network, grains = { desk }) }
        rule.setContent { SpectraApp(model) }
        waitFor("Create a wallet")
        rule.onNodeWithText("Create a wallet").performClick()
        waitFor("Read the noise")
    }

    private fun waitFor(text: String) = rule.waitUntil(40_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun pause(millis: Long) {
        val until = SystemClock.elapsedRealtime() + millis
        rule.waitUntil(millis + 5_000) { SystemClock.elapsedRealtime() >= until }
    }

    private fun shot(name: String) {
        val picture = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(rule.activity.getExternalFilesDir(null), "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun coveredCameraIsMixedIntoTheWords() {
        val desk = Desk()
        open(desk)
        pause(2_600)
        shot("noise-1-offer")
        rule.onNodeWithText("Read the noise").performClick()
        rule.waitUntil(5_000) { desk.on }
        pause(2_600)
        assertEquals(NoiseStage.Lay, model.noising!!.stage)
        shot("noise-2-lay")
        desk.light = 0.2f
        rule.waitUntil(10_000) { model.noising!!.part > 0.2f }
        shot("noise-3-gather")
        desk.light = 9f
        rule.waitUntil(5_000) { model.noising!!.stage == NoiseStage.Lay }
        val kept = model.noising!!.part
        desk.light = 0.2f
        rule.waitUntil(20_000) { model.noising!!.part > 0.75f }
        assertTrue(kept > 0.2f)
        shot("noise-4-late")
        rule.waitUntil(20_000) { model.noising!!.stage == NoiseStage.Done }
        pause(450)
        shot("noise-5-settle")
        waitFor("Get my words")
        pause(2_600)
        shot("noise-6-done")
        assertFalse(desk.on)
        rule.onNodeWithText("Get my words").performClick()
        waitFor("Your camera’s noise is mixed in.")
        assertTrue(model.noisy)
        val twelve = model.draft!!.words()
        rule.onNodeWithText("24 words").performClick()
        rule.waitUntil(5_000) { model.draft!!.words().size == 24 }
        rule.onNodeWithText("12 words").performClick()
        rule.waitUntil(5_000) { model.draft!!.words().size == 12 }
        assertFalse(twelve == model.draft!!.words())
        assertTrue(model.noisy)
        rule.runOnUiThread { model.back() }
        waitFor("Create a wallet")
        assertFalse(model.noisy)
        assertEquals(null, model.draft)
    }

    @Test
    fun cameraGivesFramesAndLetsGo() {
        val source = CameraGrain(rule.activity)
        val grains = CopyOnWriteArrayList<Grain>()
        val failed = AtomicInteger()
        repeat(2) {
            grains.clear()
            source.start({ grain -> grains += grain }, { failed.incrementAndGet() })
            rule.waitUntil(20_000) { grains.size > 5 || failed.get() > 0 }
            source.stop()
            assertEquals(0, failed.get())
        }
        Log.i("NoiseStepTest", "light ${grains.last().light}, values ${grains.last().samples.min()}..${grains.last().samples.max()}")
        assertTrue(grains.last().samples.toSet().size > 1)
        Thread.sleep(500)
        val count = grains.size
        Thread.sleep(700)
        assertEquals(count, grains.size)
    }

    @Test
    fun skippingWhileReadingLeavesNoNoise() {
        val desk = Desk().apply { light = 0.2f }
        open(desk)
        rule.onNodeWithText("Read the noise").performClick()
        rule.waitUntil(10_000) { model.noising!!.part > 0.1f }
        rule.onNodeWithText("Skip").performClick()
        waitFor("Hold to show the words")
        assertFalse(desk.on)
        assertFalse(model.noisy)
        assertEquals(12, model.draft!!.words().size)
    }

    @Test
    fun stillPictureIsRefused() {
        open(Desk(still = true).apply { light = 0.2f })
        rule.onNodeWithText("Read the noise").performClick()
        waitFor("Continue without it")
        pause(900)
        shot("noise-7-failed")
        rule.onNodeWithText("Continue without it").performClick()
        waitFor("Hold to show the words")
        assertFalse(model.noisy)
    }
}
