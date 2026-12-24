package app.cautley

import android.app.NotificationManager
import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import org.junit.Assert.assertEquals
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
            setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Running Up That Hill").putString(MediaMetadata.METADATA_KEY_ARTIST, "Kate Bush").putLong(MediaMetadata.METADATA_KEY_DURATION, 300_000).build())
            setPlaybackState(plays("Shuffle", "Like"))
        }
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(player)
    }

    private fun plays(vararg does: String) = PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 90_000, 1f)
        .apply { for (it in does) addCustomAction(it.lowercase(), it, R.drawable.ic_c) }.build()

    private fun rise() = find("Pause").fetchSemanticsNode().boundsInRoot.center.y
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
    fun `no more come than there is room for, and none if they are not wanted`() {
        start()
        shadowOf(player).executeOnPlaybackStateChanged(plays("A", "B", "C", "D", "E", "F"))
        rest()
        shot("many")
        find("E").assertExists()
        find("F").assertDoesNotExist()
        choices.extras = false
        rest()
        find("A").assertDoesNotExist()
        find("Next").assertExists()
    }

    private companion object { val sent = mutableListOf<String>() }
}
