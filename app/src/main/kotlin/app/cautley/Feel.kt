package app.cautley

import android.content.Context
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.VibratorManager
import androidx.compose.runtime.staticCompositionLocalOf

val LocalFeel = staticCompositionLocalOf<Feel> { error("No one to feel it") }

/** What a finger feels. It follows the phone's own setting for touch. */
class Feel(context: Context) {
    private val motor = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val touch = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
    private val fine by lazy { motor.areAllPrimitivesSupported(Composition.PRIMITIVE_CLICK, Composition.PRIMITIVE_TICK, Composition.PRIMITIVE_LOW_TICK) }

    /** Past a letter, a place in the dock, a page. */
    fun step() = play(VibrationEffect.EFFECT_TICK) { addPrimitive(Composition.PRIMITIVE_LOW_TICK, .7f) }

    /** Something pressed. */
    fun press() = play(VibrationEffect.EFFECT_TICK) { addPrimitive(Composition.PRIMITIVE_TICK, .6f) }

    /** Something held comes loose, and bounces once. */
    fun lift() = play(VibrationEffect.EFFECT_HEAVY_CLICK) {
        addPrimitive(Composition.PRIMITIVE_CLICK, 1f)
        addPrimitive(Composition.PRIMITIVE_TICK, .45f, 70)
    }

    /** Something falls into its place, [after] so many milliseconds. */
    fun land(after: Int = 0) = play(VibrationEffect.EFFECT_CLICK) {
        addPrimitive(Composition.PRIMITIVE_CLICK, .6f, after)
        addPrimitive(Composition.PRIMITIVE_LOW_TICK, .5f, 50)
    }

    fun turn(on: Boolean) = play(if (on) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK) {
        addPrimitive(Composition.PRIMITIVE_TICK, if (on) .4f else .7f)
        addPrimitive(Composition.PRIMITIVE_CLICK, if (on) .7f else .3f, 40)
    }

    private fun play(plain: Int, beats: Composition.() -> Unit) {
        motor.vibrate(if (fine) VibrationEffect.startComposition().apply(beats).compose() else VibrationEffect.createPredefined(plain), touch)
    }
}
