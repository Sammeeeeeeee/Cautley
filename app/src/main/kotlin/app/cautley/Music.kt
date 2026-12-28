package app.cautley

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.ImageDecoder
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import androidx.core.graphics.scale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

data class Track(val title: String, val artist: String, val length: Long, val from: String)

/** Something only the app that plays can do, such as a heart or half a minute back. */
class Extra(val name: String, val from: String, val sign: Int, val act: () -> Unit)

/** Whatever is playing on the phone, whichever app plays it. Listens only while the home screen shows. */
class Music(private val context: Context, private val scope: CoroutineScope) {
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val ears = ComponentName(context, Notices::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    private var player: MediaController? = null
    private var state by mutableStateOf<PlaybackState?>(null)
    private var drawing: Job? = null
    /** The song that [cover] came with. */
    private var drawn: Track? = null

    var allowed by mutableStateOf(false)
        private set
    var track by mutableStateOf<Track?>(null)
        private set
    var cover by mutableStateOf<ImageBitmap?>(null)
        private set
    val playing get() = state?.state in PLAYING
    /** Whether [track] can be controlled, or is only what was playing last. */
    var live by mutableStateOf(false)
        private set
    /** No more than there is room for beside play and next. Android itself shows no more buttons than that either, and apps put what matters first. */
    val extras by derivedStateOf {
        state?.customActions.orEmpty().take(TOP - 1).mapNotNull { action ->
            player?.let { Extra("${action.name}", it.packageName, action.icon) { it.transportControls.sendCustomAction(action, action.extras) } }
        }
    }
    var headphones by mutableStateOf(false)
        private set
    /** Counted each time headphones are put on. */
    var plugged by mutableIntStateOf(0)
        private set

    private val changes = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(now: PlaybackState?) { state = now }
        override fun onMetadataChanged(now: MediaMetadata?) = show(now, true)
        override fun onSessionDestroyed() = choose()
    }
    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { choose(it.orEmpty()) }

    fun watch(): () -> Unit {
        val outputs = object : AudioDeviceCallback() {
            private var first = true
            override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) {
                // The first call only says what was there already.
                if (added.any(::worn)) {
                    headphones = true
                    if (!first) plugged++
                }
                first = false
            }
            override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) {
                headphones = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any(::worn)
            }
        }
        audio.registerAudioDeviceCallback(outputs, null)
        return { audio.unregisterAudioDeviceCallback(outputs) }
    }

    private fun worn(device: AudioDeviceInfo) = device.isSink && device.type in WORN

    fun start() {
        allowed = context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ears)
        if (!allowed) return
        runCatching { manager.addOnActiveSessionsChangedListener(sessions, ears) }
        choose()
    }

    fun stop() {
        manager.removeOnActiveSessionsChangedListener(sessions)
        player?.unregisterCallback(changes)
        player = null
    }

    private fun choose(all: List<MediaController> = runCatching { manager.getActiveSessions(ears) }.getOrDefault(emptyList())) {
        val best = all.firstOrNull { it.playbackState?.state in PLAYING } ?: all.firstOrNull { it.metadata != null }
        if (best?.sessionToken != player?.sessionToken || best == null) {
            player?.unregisterCallback(changes)
            player = best
            best?.registerCallback(changes)
        }
        state = best?.playbackState
        live = best != null
        show(best?.metadata, false)
    }

    /** If nothing has [changed], as mostly when the home screen comes back, its picture is there already. */
    private fun show(song: MediaMetadata?, changed: Boolean) {
        val before = track
        track = song?.let {
            Track(
                it.getString(MediaMetadata.METADATA_KEY_TITLE) ?: it.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty(),
                it.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: it.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty(),
                it.getLong(MediaMetadata.METADATA_KEY_DURATION),
                player?.packageName.orEmpty(),
            )
        }?.also { prefs.edit { putString("track", listOf(it.title, it.artist, it.from).joinToString("\n")) } } ?: last()
        if (!changed && track == drawn && drawing?.isActive != true) return
        drawing?.cancel()
        val now = track
        drawing = scope.launch {
            val image = withContext(Dispatchers.IO) { song?.let(::picture) }
            // The words of a new song often come before its picture: keep the old one until then.
            if (image != null || track?.title != before?.title || track?.from != before?.from) cover = image
            drawn = now.takeIf { image != null }
        }
    }

    /** What was playing last. Play starts it again. */
    private fun last() = prefs.getString("track", null)?.split('\n')?.takeIf { it.size == 3 }?.let { Track(it[0], it[1], 0, it[2]) }

    private fun picture(song: MediaMetadata): ImageBitmap? = runCatching {
        val image = song.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: song.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: song.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: (song.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI) ?: song.getString(MediaMetadata.METADATA_KEY_ART_URI))
                ?.let { ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(it))) }
            ?: return null
        val side = 360f / max(1, minOf(image.width, image.height))
        (if (side < 1) image.scale((image.width * side).roundToInt(), (image.height * side).roundToInt()) else image).asImageBitmap()
    }.getOrNull()

    /** How far through the song, right now. */
    fun progress(): Float {
        val at = state ?: return 0f
        val length = track?.length ?: 0
        if (length <= 0) return 0f
        val since = if (at.state == PlaybackState.STATE_PLAYING) (SystemClock.elapsedRealtime() - at.lastPositionUpdateTime) * at.playbackSpeed else 0f
        return ((at.position + since) / length).coerceIn(0f, 1f)
    }

    fun toggle() {
        val controls = player?.transportControls
        when {
            controls == null -> audio.run {
                dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
            }
            playing -> controls.pause()
            else -> controls.play()
        }
    }

    fun next() { player?.transportControls?.skipToNext() }

    private companion object {
        val WORN = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID,
        )
        val PLAYING = setOf(
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
        )
    }
}
