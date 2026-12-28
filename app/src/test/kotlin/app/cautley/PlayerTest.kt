package app.cautley

import android.app.NotificationManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** The player has a row for what only the app that plays can do. */
@Config(shadows = [PlayerTest.Controls::class])
class PlayerTest : Rig() {
    @Implements(MediaController.TransportControls::class)
    class Controls {
        @Implementation
        fun sendCustomAction(action: PlaybackState.CustomAction, more: Bundle?) { sent += action.action }
    }

    private lateinit var player: MediaController

    override fun prepare() {
        sent.clear()
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationListenerAccessGranted(ComponentName(app, Notices::class.java), true)
        player = MediaSession(app, "a").controller
        shadowOf(player).run {
            setPackageName(app.packageName)
            setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Running Up That Hill").putString(MediaMetadata.METADATA_KEY_ARTIST, "Kate Bush").putLong(MediaMetadata.METADATA_KEY_DURATION, 300_000)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }).build())
            setPlaybackState(plays("Shuffle", "Like"))
        }
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(player)
    }

    private fun plays(vararg does: String) = PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 90_000, 1f)
        .apply { for (it in does) addCustomAction(it.lowercase(), it, R.drawable.ic_c) }.build()

    private fun rise() = rule.onNodeWithText("Running Up That Hill").fetchSemanticsNode().boundsInRoot.center.y
    private fun column(says: String) = find(says).fetchSemanticsNode().boundsInRoot.center.x
    private fun rest() {
        rule.mainClock.advanceTimeBy(1500)
        settle()
    }

    @Test
    fun `what the app offers has a row of its own, which comes and goes`() {
        start()
        rest()
        shot("player")
        val high = rise()
        tap("Like")
        assertEquals(listOf("like"), sent)

        shadowOf(player).executeOnPlaybackStateChanged(plays("Shuffle", "Unlike"))
        settle()
        find("Like").assertDoesNotExist()
        find("Unlike").assertExists()

        shadowOf(player).executeOnPlaybackStateChanged(plays())
        rest()
        shot("plain")
        find("Shuffle").assertDoesNotExist()
        assertTrue(rise() > high + 40 * 3)
    }

    @Test
    fun `the cover of the same song is only made once`() {
        start()
        rest()
        val music = own<Music>("music")
        val cover = music.cover
        fun again() {
            rule.activityRule.scenario.run { moveToState(Lifecycle.State.CREATED); moveToState(Lifecycle.State.RESUMED) }
            repeat(3) { rest(); Thread.sleep(50) }
        }
        again()
        assertNotNull(cover)
        assertSame(cover, music.cover)
        shadowOf(player).setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Cloudbusting")
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)).build())
        again()
        assertNotSame(cover, music.cover)
    }

    @Test
    fun `no more come than there is room for`() {
        start()
        shadowOf(player).executeOnPlaybackStateChanged(plays("A", "B", "C", "D"))
        rest()
        shot("many")
        find("C").assertExists()
        find("D").assertDoesNotExist()
    }

    /** Also while a finger pushes it all down, which makes the glass narrower. */
    @Test
    fun `every button stands above an icon of the dock`() {
        start()
        rest()
        fun check() {
            assertEquals(column("Browser"), column("Shuffle"), 1.5f)
            assertEquals(column("Widgets"), column("Next"), 1.5f)
            assertEquals(column("Pause") - column("Like"), 2 * (column("Like") - column("Shuffle")), 3f)
            val red = look().run { IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }.indices.filter { getPixel(it % width, it / width) == Color.RED }.map { it % width } }
            assertEquals("the cover", column("Shuffle"), (red.min() + red.max()) / 2f, 3f)
        }
        check()
        val wide = column("Next")
        rule.onRoot().performTouchInput {
            down(Offset(centerX, height * .3f))
            repeat(12) { moveBy(Offset(0f, 21f)) }
        }
        settle()
        shot("pushed")
        check()
        assertTrue(column("Next") < wide - 20)
        rule.onRoot().performTouchInput { up() }
        rest()
        assertEquals(wide, column("Next"), 1.5f)
    }

    private companion object { val sent = mutableListOf<String>() }
}
