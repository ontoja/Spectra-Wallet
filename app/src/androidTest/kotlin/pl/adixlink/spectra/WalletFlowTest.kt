package pl.adixlink.spectra

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pl.adixlink.spectra.ui.Glassy
import pl.adixlink.spectra.core.Mnemonic
import pl.adixlink.spectra.core.SolanaKeys

@RunWith(AndroidJUnit4::class)
class WalletFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun texts(): List<String> {
        fun walk(node: SemanticsNode): List<String> =
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::walk)
        return walk(rule.onNode(isRoot(), useUnmergedTree = true).fetchSemanticsNode())
    }

    private fun waitFor(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }

    private fun tap(text: String) {
        waitFor(text)
        rule.onNodeWithText(text).performClick()
    }

    private fun shown(description: String) = rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size == 1

    private fun settings() {
        rule.waitUntil(20_000) { shown("Settings") }
        rule.onNodeWithContentDescription("Settings").performClick()
    }

    private fun pin(digits: String) = digits.forEach { rule.onNodeWithText("$it").performClick() }

    private fun enter() {
        fun ready() = texts().any { it == "Welcome back" || it.startsWith("Your wallet") }
        rule.waitUntil(20_000) { "Not now" in texts() || "Skip" in texts() || ready() || shown("Settings") }
        if ("Not now" in texts()) tap("Not now")
        rule.waitUntil(20_000) { "Skip" in texts() || ready() || shown("Settings") }
        if ("Skip" in texts()) tap("Skip")
        rule.waitUntil(20_000) { ready() || shown("Settings") }
        if (!shown("Settings")) rule.onRoot().performTouchInput { click(center) }
        rule.waitUntil(20_000) { shown("Settings") }
    }

    private fun address(): String {
        tap("Receive")
        rule.waitUntil(20_000) { shown("Receive on Solana") && shown("Receive on Litecoin") }
        rule.onNodeWithContentDescription("Receive on Solana").performClick()
        waitFor("Copy address")
        tap("Copy address")
        rule.waitForIdle()
        var copied = ""
        rule.runOnUiThread { copied = rule.activity.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text.toString() }
        return copied.also {
            rule.onNodeWithContentDescription("Back").performClick()
            rule.waitUntil(20_000) { shown("Receive on Solana") }
            rule.onNodeWithContentDescription(if (Glassy.on) "Close" else "Back").performClick()
            rule.waitUntil(20_000) { shown("Settings") }
        }
    }

    private fun lockAndOpen(digits: String) {
        if ("Lock now" !in texts()) settings()
        tap("Lock now")
        waitFor("Enter your PIN")
        waitFor("0 of 6 digits")
        pin(digits)
    }

    @After
    fun clean() {
        rule.activity.noBackupFilesDir.listFiles()?.forEach { it.delete() }
        listOf("attempts", "settings").forEach { rule.activity.deleteSharedPreferences(it) }
    }

    @Test
    fun createLockAndUseDuressPin() {
        tap("Create a wallet")
        tap("Skip")
        waitFor("Hold to show the words")
        rule.onNodeWithText("Hold to show the words").performTouchInput { down(center) }
        waitFor("I wrote them down")
        rule.onRoot().performTouchInput { up() }
        waitFor("I wrote them down")
        val shown = texts()
        val words = (1..12).map { number -> shown[shown.indexOf("$number") + 1] }
        tap("I wrote them down")
        repeat(3) { step ->
            waitFor("Question ${step + 1} of 3")
            val position = texts().first { it.startsWith("Which word") }.filter { it.isDigit() }.toInt()
            rule.onNodeWithText(words[position - 1]).performClick()
        }
        waitFor("Choose a PIN")
        pin("123456")
        waitFor("Too easy to guess. Choose another one.")
        pin("281946")
        waitFor("Enter it again")
        pin("281946")
        enter()

        val first = address()
        assertEquals(SolanaKeys.address(Mnemonic.seed(words, "")), first)

        lockAndOpen("111222")
        waitFor("Wrong PIN")
        pin("281946")
        assertEquals(first, address())

        settings()
        rule.onNodeWithContentDescription("Duress PIN").performClick()
        waitFor("First the one you use now.")
        pin("281946")
        waitFor("Add a 13th word")
        rule.onNodeWithContentDescription("Your own word or sentence").performTextInput("Blue Horse 7")
        rule.onNodeWithContentDescription("Type it again").performScrollTo().performTextInput("Blue Horse 7")
        tap("I wrote it down")
        waitFor("Choose a duress PIN")
        pin("730518")
        waitFor("Enter it again")
        pin("730518")
        waitFor("Opens the small wallet and hides the main one")

        lockAndOpen("730518")
        assertEquals(first, address())
        settings()
        waitFor("A second PIN for when someone forces you to unlock")
        rule.onNodeWithContentDescription("Back").performClick()

        lockAndOpen("281946")
        val main = address()
        assertNotEquals(first, main)
        assertEquals(SolanaKeys.address(Mnemonic.seed(words, "Blue Horse 7")), main)
    }

    @Test
    fun restoreWithHintsAndATypo() {
        val words = "legal winner thank year wave sausage worth useful legal winner thank yellow".split(' ')
        val field = "Type or paste your words"
        tap("I have a recovery phrase")
        rule.waitUntil(20_000) { shown(field) }
        rule.onNodeWithContentDescription(field).performTextInput("leg")
        waitFor("legend")
        tap("legal")
        waitFor("1 of 12 words")
        rule.onNodeWithContentDescription(field).performTextInput("winn ")
        waitFor("winner")
        rule.onNodeWithContentDescription(field).performTextInput("thakn ")
        waitFor("Word 3 isn’t on the list. Tap it to fix it.")
        tap("thakn")
        rule.onNodeWithContentDescription(field).performTextReplacement("thank ")
        waitFor("3 of 12 words")
        rule.onNodeWithContentDescription(field).performTextInput(words.drop(3).joinToString(" "))
        waitFor("12 words, phrase is correct")
        tap("Continue")
        waitFor("Choose a PIN")
        pin("281946")
        waitFor("Enter it again")
        pin("281946")
        enter()
        assertEquals(SolanaKeys.address(Mnemonic.seed(words, "")), address())
        settings()
        rule.onNodeWithText("Opening scene").performScrollTo().performClick()
        waitFor("Only you hold the keys")
        tap("Back to settings")
        waitFor("Lock now")
    }
}
