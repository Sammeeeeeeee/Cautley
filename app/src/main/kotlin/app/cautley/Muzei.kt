package app.cautley

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.service.wallpaper.WallpaperService
import androidx.core.net.toUri
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import java.nio.ByteBuffer

/** Muzei hangs one work of art after another as the phone's wallpaper, and shows it to whoever asks. */
object Muzei {
    const val APP = "net.nurik.roman.muzei"
    const val STORE = "market://details?id=$APP"
    private val ART = "content://com.google.android.apps.muzei/artwork".toUri()

    class Work(val id: Long, title: String, by: String) {
        val says = listOf(title, by).filter(String::isNotBlank).joinToString()
    }

    /** Whether it is the phone's wallpaper now. Only then does it hang anything new. */
    fun hangs(context: Context) = context.getSystemService(WallpaperManager::class.java).wallpaperInfo?.packageName == APP

    /** What hangs now. It comes first. */
    fun work(context: Context): Work? = runCatching {
        context.contentResolver.query(ART, arrayOf("_id", "title", "byline"), null, null, null)?.use {
            if (it.moveToFirst()) Work(it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty()) else null
        }
    }.getOrNull()

    fun picture(context: Context, width: Int, height: Int): Bitmap? = runCatching {
        context.contentResolver.openInputStream(ART)?.use { middle(ImageDecoder.createSource(ByteBuffer.wrap(it.readBytes())), width, height) }
    }.getOrNull()

    /** Says so each time something else hangs. */
    fun turns(context: Context) = callbackFlow {
        val eye = object : ContentObserver(null) {
            override fun onChange(self: Boolean) { trySend(Unit) }
        }
        runCatching { context.contentResolver.registerContentObserver(ART, true, eye) }
        awaitClose { context.contentResolver.unregisterContentObserver(eye) }
    }.conflate()

    /** Where Android asks whether it should be the phone's wallpaper. */
    fun offer(context: Context): Intent? =
        context.packageManager.queryIntentServices(Intent(WallpaperService.SERVICE_INTERFACE).setPackage(APP), 0).firstOrNull()?.serviceInfo?.let {
            Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(it.packageName, it.name))
        }
}
