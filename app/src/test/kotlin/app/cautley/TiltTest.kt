package app.cautley

import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.PowerManager
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSensor
import java.util.concurrent.TimeUnit

class TiltTest : Rig() {
    private val sensors by lazy { shadowOf(app.getSystemService(SensorManager::class.java)) }
    private val gyroscope by lazy { ShadowSensor.newInstance(Sensor.TYPE_GYROSCOPE) }
    private var time = 1_000_000_000L

    override fun prepare() { sensors.addSensor(gyroscope) }

    /** Turns the phone this fast about its tall side, for so many frames. */
    private fun turn(fast: Float, frames: Int) = repeat(frames) {
        rule.runOnUiThread {
            time += 16_000_000
            sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder().setSensor(gyroscope).setTimestamp(time).setValues(floatArrayOf(0f, fast, 0f)).build())
        }
        rule.mainClock.advanceTimeBy(16)
        ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
    }

    private fun now() = look().run { IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) } }

    /** All of it above the dock. */
    private fun IntArray.photo() = copyOf(size * 4 / 5)

    private fun begin(on: Boolean = true) {
        start()
        choices.behind = true
        choices.tilt = on
        hang(Wall.Hatteras)
        rule.waitUntil(20_000) { settle(); pictures.of(false)?.run { front != null && (!on || bent.near != null) } == true }
        settle()
        rule.mainClock.autoAdvance = false
    }

    @Test
    fun `the photo has depth while the phone is tilted, and then lies still again`() {
        begin()
        val flat = now()
        shot("tilt-none")
        turn(1.5f, 25)
        shot("tilt-left")
        val left = now()
        assertTrue(differ(flat, left) > 5000)
        turn(-1.5f, 50)
        shot("tilt-right")
        assertTrue(differ(left, now()) > 5000)
        turn(0f, 900)
        assertEquals(0, differ(flat, now()))
    }

    @Test
    fun `after dark the light of the clock goes with it`() {
        choices.sun = true
        choices.hourly = false
        begin()
        // Half past one at night.
        rule.runOnUiThread { own<Visit>("visit").now = NOON + (15 * 60 + 7) * 60_000 }
        repeat(20) { Thread.sleep(40); turn(0f, 8) }
        val flat = now()
        println("tilting")
        turn(1.5f, 25)
        println("tilted")
        shot("tilt-night")
        assertTrue(differ(flat, now()) > 5000)
        turn(0f, 900)
        assertEquals(0, differ(flat, now()))
    }

    @Test
    fun `it only listens while there is something to see`() {
        begin(on = false)
        val flat = now()
        fun hears() = sensors.listeners.isNotEmpty()
        fun pass() = turn(0f, 40)
        pass()
        assertFalse(hears())
        choices.tilt = true
        rule.waitUntil(20_000) { pass(); hears() }
        rule.runOnUiThread { own<Visit>("visit").covered = true }
        pass()
        assertFalse(hears())
        rule.runOnUiThread { own<Visit>("visit").covered = false }
        pass()
        assertTrue(hears())
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        power.setIsPowerSaveMode(true)
        turn(1.5f, 25)
        assertTrue(differ(flat, now()) > 5000)
        rule.runOnUiThread { Thrift.look(app) }
        turn(1.5f, 2)
        assertFalse(hears())
        // The dock has a plainer glass then.
        assertEquals(0, differ(flat.photo(), now().photo()))
        power.setIsPowerSaveMode(false)
        rule.runOnUiThread { Thrift.look(app) }
        pass()
        assertTrue(hears())
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        pass()
        assertFalse(hears())
    }

    @Test
    fun `it goes back smoothly when something covers it, and at once when nothing may move`() = runBlocking {
        val frames = BroadcastFrameClock()
        val tilt = Tilt()
        var at = 0L
        suspend fun pass(many: Int) = repeat(many) { yield(); at += 16_000_000; frames.sendFrame(at); yield() }
        suspend fun lean() = launch(frames) { tilt.follow() }.run {
            repeat(20) { tilt.turn(0f, 1.5f, .016f); pass(1) }
            cancelAndJoin()
        }
        lean()
        val far = tilt.at.x
        assertTrue(far < -.5f)
        val rest = launch(frames) { tilt.rest() }
        pass(4)
        assertTrue(tilt.at.x in far * .9f..far * .3f)
        pass(60)
        assertEquals(Offset.Zero, tilt.at)
        assertTrue(rest.isCompleted)
        lean()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        Thrift.look(app)
        withContext(frames) { tilt.rest() }
        assertEquals(Offset.Zero, tilt.at)
    }

    @Test
    fun `a hand that is only almost still moves nothing`() {
        val tilt = Tilt()
        repeat(500) { tilt.turn(.03f, -.03f, .02f) }
        assertEquals(Offset.Zero, tilt.at)
    }

    @Test
    fun `while the phone saves its battery its switch and that of the light are grey, and say why`() {
        start()
        choices.sun = true
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        fun save(on: Boolean) = power.setIsPowerSaveMode(on).also { rule.runOnUiThread { Thrift.look(app) } }
        save(true)
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
        for (name in listOf("Dynamic Lighting", "Depth Tilt")) {
            rule.onNode(hasText(name)).performScrollTo().performClick()
            settle()
            if (name == "Depth Tilt") shot("saving-switches")
            rule.onNode(hasText("Disabled by power saving")).assertExists()
        }
        assertTrue(choices.sun)
        assertFalse(choices.tilt)
        save(false)
        settle()
        for (name in listOf("Dynamic Lighting", "Depth Tilt")) rule.onNode(hasText(name)).performScrollTo().performClick()
        settle()
        assertFalse(choices.sun)
        assertTrue(choices.tilt)
    }

    @Test
    fun `it is switched on in Settings`() {
        start()
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
        assertFalse(choices.tilt)
        rule.onNode(hasText("Depth Tilt")).performScrollTo().performClick()
        settle()
        shot("tilt-switch")
        assertTrue(choices.tilt)
    }
}
