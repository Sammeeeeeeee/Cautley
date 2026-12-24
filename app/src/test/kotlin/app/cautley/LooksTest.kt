package app.cautley

import android.app.Activity
import android.content.Intent
import android.content.pm.ShortcutManager
import android.os.Bundle
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** Home screens to come back to, and other apps that ask for them. */
class LooksTest : Rig() {
    private val shortcuts get() = app.getSystemService(ShortcutManager::class.java).dynamicShortcuts
    private fun looks() {
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
        rule.onNode(hasText("Looks")).performScrollTo().performClick()
        settle()
    }
    private fun until(what: () -> Boolean) = rule.waitUntil(20_000) { settle(); what() }
    private fun ask(vararg said: Pair<String, String>) {
        app.sendBroadcast(Intent(Looks.CHANGE).setPackage(app.packageName).apply { for ((key, value) in said) putExtra(key, value) })
        settle()
    }

    @Test
    fun `a look comes back as it was, with a tap or from a routine`() {
        start()
        hang(Wall.Fuji)
        choices.face = Face.Dial
        choices.counts = false
        settle()
        val before = clock()
        shot("before")
        looks()
        // Here nothing is drawn until somebody looks.
        look()
        rule.onNode(hasText("Save this look")).performClick()
        until { app.cautley.looks.all.size == 1 && shortcuts.size == 1 }
        find("Name").performTextReplacement("Night")
        settle()
        shot("looks")
        tap("Back")
        until { shortcuts.single().shortLabel == "Night" }

        hang(Wall.Silk)
        choices.face = Face.Words
        choices.counts = true
        settle()
        shot("between")
        // What a routine does.
        val act = Robolectric.buildActivity(Act::class.java, shortcuts.single().intent!!).create().get()
        assertEquals(true, act.isFinishing)
        until { pictures.wall(false) == Wall.Fuji && choices.face == Face.Dial }
        assertEquals(false, choices.counts)

        choices.face = Face.Words
        restart()
        assertEquals(Face.Words, choices.face)
        looks()
        shot("again")
        tap("Night")
        until { rule.onAllNodes(hasText("Don’t save")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasText("Don’t save")).performClick()
        until { choices.face == Face.Dial }
        rule.mainClock.advanceTimeBy(2500)
        settle()
        shot("after")
        assertEquals(0, differ(before, clock()) / 100)
        val hung = pictures.day
        ask("look" to "Night")
        choices.others = true
        ask("look" to "night", "face" to "hour")
        until { choices.face == Face.Hour }
        assertSame(hung, pictures.day)

        looks()
        tap("Remove Night")
        until { shortcuts.isEmpty() }
    }

    @Test
    fun `other apps are only heard if the person lets them`() {
        start()
        hang(Wall.Dusk)
        ask("face" to "dial", "wallpaper" to "Moon")
        Thread.sleep(300)
        settle()
        assertEquals(Face.Stacked to Wall.Dusk, choices.face to pictures.wall(false))
        choices.others = true
        ask("face" to "dial", "shade" to "dark", "hue" to "-30", "events" to "off", "seconds" to "nonsense", "homeIcons" to "real", "wallpaper" to "nonsense")
        until { choices.face == Face.Dial }
        assertEquals(listOf(Shade.Dark, 330f, false, ONE, Wall.Dusk), listOf(choices.shade, choices.hue, choices.events, choices.homeIcons, pictures.wall(false)))
        ask("wallpaper" to "next")
        until { pictures.wall(false) == Wall.Bands }
        ask("wallpaper" to "Cape Hatteras")
        until { pictures.wall(false) == Wall.Hatteras && choices.behind }
    }

    @Test
    fun `Tasker is offered what there is, and hands it back`() {
        val offers = Robolectric.buildActivity(Offers::class.java).setup().get()
        Offers::class.java.getDeclaredMethod("choose", String::class.java, Pair::class.java).apply { isAccessible = true }.invoke(offers, "Next wallpaper", "wallpaper" to "next")
        val answer = shadowOf(offers).run { assertEquals(Activity.RESULT_OK, resultCode); resultIntent }
        assertEquals("Next wallpaper", answer.getStringExtra(Orders.BLURB))
        assertEquals(true, choices.others)
        assertNull(pictures.wall(false))
        app.sendBroadcast(Intent("com.twofortyfouram.locale.intent.action.FIRE_SETTING").setPackage(app.packageName).putExtra(Orders.BUNDLE, answer.getParcelableExtra(Orders.BUNDLE, Bundle::class.java)))
        until { pictures.wall(false) == Wall.entries[0] }
    }
}
