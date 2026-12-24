package app.cautley

import android.annotation.SuppressLint
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.LifecycleStartEffect

/** Samsung's Privacy display, which can only be read from the front. Samsung says nothing about these calls, so any of them may go. */
@SuppressLint("PrivateApi")
object Blinds {
    /** Samsung's software is much the same on every phone, but only some have the screen for it. */
    val there by lazy {
        runCatching {
            val features = Class.forName("com.samsung.android.feature.SemFloatingFeature")
            val screen = features.getMethod("getString", String::class.java).invoke(features.getMethod("getInstance").invoke(null), "SEC_FLOATING_FEATURE_LCD_CONFIG_PRIVACY_DISPLAY") as String
            val _ = listOf(draw, place, lift)
            screen.trim().toInt() > 0
        }.getOrDefault(false)
    }

    private val side = Int::class.javaPrimitiveType
    private val draw by lazy { View::class.java.getMethod("semSetPrivacyDisplayView", Float::class.javaPrimitiveType) }
    private val place by lazy { View::class.java.getMethod("semSetPrivacyDisplayViewPosition", side, side, side, side) }
    private val lift by lazy { View::class.java.getMethod("semDisablePrivacyDisplayView") }

    /** One page may come before the other has gone. */
    private var wanted = 0

    fun down(view: View, size: IntSize) {
        wanted++
        shut(view, size)
    }

    fun up(view: View) {
        if (--wanted == 0) open(view)
    }

    private fun shut(view: View, size: IntSize) {
        runCatching {
            draw.invoke(view, 0f)
            place.invoke(view, 0, 0, size.width, size.height)
            view.invalidate()
        }.onFailure { open(view) }
    }

    private fun open(view: View) {
        runCatching { lift.invoke(view) }
        view.invalidate()
    }
}

/** Nobody beside the phone can read the launcher for as long as this is on it. */
@Composable
fun Blinds(wanted: Boolean) {
    if (!wanted || !Blinds.there) return
    val view = LocalView.current
    val size = LocalWindowInfo.current.containerSize
    LifecycleStartEffect(view, size) {
        Blinds.down(view, size)
        onStopOrDispose { Blinds.up(view) }
    }
}

/** A phone, with blinds that come in from its sides. */
fun DrawScope.blinds(colour: Color, t: Float) {
    val r = 8 * density
    val pen = 1.9f * density
    drawRoundRect(colour, center - Offset(r * .68f, r), Size(r * 1.36f, r * 2), CornerRadius(r * .4f), Stroke(pen))
    val far = r * .68f * (1 + .75f * (1 - t))
    for (way in listOf(-1, 1)) drawLine(colour, center + Offset(way * far, -r * .5f), center + Offset(way * far, r * .5f), pen * lerp(1f, 1.9f, t), StrokeCap.Round)
}
