package app.cautley

import android.app.SearchManager
import android.content.Intent
import android.content.IntentFilter
import android.provider.MediaStore
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** Where what is typed can go when it is no app. */
class ElsewhereTest : Rig() {
    override fun prepare() {
        val words = { IntentFilter(Intent.ACTION_SEND).apply { addDataType("text/plain") } }
        val web = { IntentFilter(Intent.ACTION_WEB_SEARCH) }
        val page = { IntentFilter(Intent.ACTION_VIEW).apply { addDataScheme("https") } }
        install("Claude", 0xFFD97757.toInt(), CLAUDE, words())
        install("ChatGPT", 0xFF111111.toInt(), "com.openai.chatgpt", words())
        install("Chrome", 0xFF4285F4.toInt(), "com.android.chrome", web())
        install("Plain", 0xFF00AA88.toInt(), "org.plain", page())
        install("Spotify", 0xFF1DB954.toInt(), "com.spotify.music", IntentFilter(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH))
        install("Obsidian", 0xFF7C3AED.toInt(), "md.obsidian", IntentFilter(Intent.ACTION_VIEW).apply { addDataScheme("obsidian") })
        // Known, but this one does not take words. And one that does, but nobody knows what for.
        install("Perplexity", 0xFF20808D.toInt(), "ai.perplexity.app.android")
        install("Notes", 0xFFAA8800.toInt(), "org.notes", words())
    }

    private fun sent() = generateSequence { shadowOf(app).nextStartedActivity }.last()
    private fun type(words: String) {
        rule.onRoot().performTouchInput { swipeUp(height * .6f, height * .2f) }
        settle()
        find("Search apps").performTextInput(words)
        settle()
    }
    private fun ways() = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Search with", substring = true)).fetchSemanticsNodes().size
    private fun row(name: String) = rule.onNode(hasText(name) and isToggleable())

    @Test
    fun `the usual browser and Claude come first`() {
        start()
        type("why is the sky blue")
        shot("elsewhere")
        assertEquals(2, ways())
        tap("Search with Claude")
        sent().run {
            assertEquals(listOf(Intent.ACTION_SEND, CLAUDE, "why is the sky blue"), listOf(action, `package`, getStringExtra(Intent.EXTRA_TEXT)))
        }
        tap("Search with Default browser")
        assertEquals("why is the sky blue", sent().getStringExtra(SearchManager.QUERY))
    }

    @Test
    fun `an app is nothing to search for`() {
        start()
        type("maps")
        assertEquals(0, ways())
    }

    @Test
    fun `three can be chosen, of those that answer`() {
        start()
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
        shot("settings")
        rule.onNode(hasText("Search")).performScrollTo().performClick()
        settle()
        for (none in listOf("Perplexity", "Notes", "Phone")) row(none).assertDoesNotExist()
        row("Chrome").performClick()
        settle()
        shot("search")
        assertEquals(listOf(USUAL, CLAUDE, "com.android.chrome"), choices.elsewhere)
        row("ChatGPT").assertIsNotEnabled()
        row("Default browser").performClick()
        settle()
        row("Plain").performClick()
        settle()
        assertEquals(listOf(CLAUDE, "com.android.chrome", "org.plain"), choices.elsewhere)
        repeat(2) {
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            settle()
        }
        type("why is the sky blue")
        shot("three")
        tap("Search with Chrome")
        sent().run { assertEquals(listOf(Intent.ACTION_WEB_SEARCH, "com.android.chrome"), listOf(action, `package`)) }
        tap("Search with Plain")
        sent().run { assertEquals("org.plain" to "https://www.google.com/search?q=why%20is%20the%20sky%20blue", `package` to dataString) }
    }

    @Test
    fun `music and notes are searched where they are`() {
        start()
        rule.runOnUiThread { choices.elsewhere = listOf("com.spotify.music", "md.obsidian") }
        type("rock & roll")
        shot("places")
        tap("Search with Spotify")
        sent().run {
            assertEquals(listOf(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH, "com.spotify.music", "rock & roll"), listOf(action, `package`, getStringExtra(SearchManager.QUERY)))
            assertEquals("vnd.android.cursor.item/*", getStringExtra(MediaStore.EXTRA_MEDIA_FOCUS))
        }
        tap("Search with Obsidian")
        sent().run { assertEquals("md.obsidian" to "obsidian://search?query=rock%20%26%20roll", `package` to dataString) }
    }
}
