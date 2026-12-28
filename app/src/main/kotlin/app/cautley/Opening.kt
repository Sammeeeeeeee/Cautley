package app.cautley

import android.app.ActivityOptions
import android.graphics.RectF
import android.os.Bundle
import android.os.Message
import android.content.ComponentName
import android.content.Intent
import android.os.UserHandle
import android.view.View
import android.window.SplashScreen
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp

/** An app on its way from its icon to the whole screen. */
class Opening(val art: Art?, val from: Rect)

/**
 * Android keeps its own icon-to-app animation for the launcher the phone came with, and skips any that others make up.
 * It does let an app grow out of a rectangle. This one has the screen's proportions, so nothing is squashed on the way.
 */
fun View.opening(from: Rect): Bundle {
    val wide = from.width
    val tall = wide * height / width.coerceAtLeast(1)
    val at = from.center - Offset(wide, tall) / 2f
    return ActivityOptions.makeScaleUpAnimation(this, at.x.toInt(), at.y.toInt(), wide.toInt(), tall.toInt())
        .setSplashScreenStyle(SplashScreen.SPLASH_SCREEN_STYLE_ICON)
        .toBundle()
}

@Composable
fun Grow(opening: () -> Opening?, grown: () -> Float, corner: Float, stage: Stage, palette: Palette) = Canvas(Modifier.fillMaxSize()) {
    val from = opening()?.from ?: return@Canvas
    val art = opening()?.art ?: return@Canvas
    val t = grown()
    if (t <= 0f) return@Canvas
    val at = lerp(from, Rect(Offset.Zero, size), t.coerceIn(0f, 1f))
    val icon = lerp(from.width, 112 * stage.dp, smooth(0f, .9f, t))
    art.open(this, at, CornerRadius(lerp(from.width * .31f, corner, t)), icon, t, palette)
}

/**
 * When a swipe closes an app, Android asks some launchers where its icon is, and shrinks the app into it.
 * The names are those of GestureNavContract in Android's own launcher.
 */
fun answer(intent: Intent, where: (ComponentName, UserHandle) -> Rect?) = runCatching {
    val asked = intent.getBundleExtra("gesture_nav_contract_v1") ?: return@runCatching
    intent.removeExtra("gesture_nav_contract_v1")
    val app = asked.getParcelable(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java) ?: return@runCatching
    val user = asked.getParcelable(Intent.EXTRA_USER, UserHandle::class.java) ?: return@runCatching
    val call = asked.getParcelable("android.intent.extra.REMOTE_CALLBACK", Message::class.java) ?: return@runCatching
    val at = where(app, user) ?: return@runCatching
    val reply = Message.obtain().apply {
        copyFrom(call)
        data = Bundle().apply { putParcelable("gesture_nav_contract_icon_position", RectF(at.left, at.top, at.right, at.bottom)) }
    }
    call.replyTo?.send(reply)
}
