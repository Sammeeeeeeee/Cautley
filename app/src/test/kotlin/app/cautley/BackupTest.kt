package app.cautley

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Process
import android.text.format.DateUtils
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** All of it goes into one file, and comes back out of it. */
@Config(shadows = [RouteTest.Phone::class])
class BackupTest : Rig() {
    private val file = Uri.parse("content://files/backup")
    private val weather = ComponentName("app.maps", "app.maps.Weather")
    private val widgets: Widgets get() = own("widgets")
    private val shadow get() = shadowOf(app.getSystemService(AppWidgetManager::class.java))

    override fun prepare() {
        placed = intArrayOf(0)
        shadow.addInstalledProvider(AppWidgetProviderInfo().apply {
            provider = weather
            widgetCategory = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
            // Android fills this in and keeps it to itself.
            ReflectionHelpers.setField(this, "providerInfo", ActivityInfo().apply { applicationInfo = ApplicationInfo().apply { uid = Process.myUid() } })
        })
    }

    private fun settings() {
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
    }
    private fun press(text: String) {
        rule.onNode(hasText(text)).performClick()
        settle()
    }
    private fun until(what: () -> Boolean) = rule.waitUntil(20_000) { settle(); what() }
    private fun says(text: String) = rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /** Picks [file] in the app that keeps files, which comes up over the launcher. */
    private fun pick(action: String) {
        val asked = shadowOf(rule.activity).nextStartedActivityForResult
        assertEquals(action, asked.intent.action)
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        settle()
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(file)) }
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        settle()
    }
    /** Lets the launcher have the widget, which Android asks about. */
    private fun allow() {
        settle()
        val asked = shadowOf(rule.activity).nextStartedActivityForResult.intent
        assertEquals(AppWidgetManager.ACTION_APPWIDGET_BIND, asked.action)
        shadow.bindAppWidgetId(asked.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1), asked.getParcelableExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, ComponentName::class.java))
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked, Activity.RESULT_OK, null) }
        settle()
    }
    private fun restore(what: ByteArray) {
        shadowOf(app.contentResolver).registerInputStreamSupplier(file) { ByteArrayInputStream(what) }
        settings()
        press("Backup")
        press("Restore from a file")
        pick(Intent.ACTION_OPEN_DOCUMENT)
    }

    @Test
    fun `all of it comes back, on this phone or another`() {
        start()
        hang(Wall.Fuji)
        choices.face = Face.Dial
        choices.elsewhere = listOf(CLAUDE)
        choices.hidden = setOf("app.camera/app.camera.Main")
        rule.runOnUiThread { widgets.add(widgets.available().single()) }
        allow()
        widgets.edit(choices.widgets.keys.single())
        widgets.pull(180f)
        widgets.edit(null)
        settings()
        press("Looks")
        look()
        press("Save this look")
        until { app.cautley.looks.all.size == 1 }
        val saved = app.cautley.looks.all.single()
        val image = saved.image.readBytes()
        tap("Back")

        val out = ByteArrayOutputStream()
        shadowOf(app.contentResolver).registerOutputStream(file, out)
        press("Backup")
        shot("backup")
        look()
        press("Save backup")
        pick(Intent.ACTION_CREATE_DOCUMENT)
        until { says("Backup saved") }
        // They are where they left off.
        rule.onNode(hasText("Restore from a file")).assertIsDisplayed()
        val copy = app.cautley.copies.all.single()
        assertTrue(copy.image.length() > 0)
        assertEquals(file, copy.place)
        shot("backed up")
        tap("Back")
        val first = settingsAre()

        // Another phone, more or less.
        press("Looks")
        tap("Remove ${saved.name}")
        until { !saved.folder.exists() }
        repeat(2) {
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            settle()
        }
        hang(Wall.Silk)
        choices.face = Face.Words
        choices.elsewhere = emptyList()
        choices.hidden = emptySet()
        widgets.remove(choices.widgets.keys.single())
        settle()

        restore(out.toByteArray())
        until { !says("Restore from a file") }
        allow()
        assertEquals(first, settingsAre())
        assertEquals(Wall.Fuji, pictures.wall(false))
        assertEquals(180, choices.widgets.values.single())
        assertEquals(weather, widgets.info(choices.widgets.keys.single())?.provider)
        assertEquals(saved.name, app.cautley.looks.all.single().name)
        assertArrayEquals(image, app.cautley.looks.all.single().image.readBytes())
        assertFalse("Settings has made way", says("Restore from a file"))

        shot("restored")
        // It is there to tap, and what is here already is not added twice.
        assertEquals(copy.time, app.cautley.copies.all.single().time)
        choices.face = Face.Words
        settings()
        press("Backup")
        rule.onNode(hasContentDescription("Remove", substring = true)).assertIsDisplayed()
        val date = DateUtils.formatDateTime(app, copy.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
        tap(date)
        shot("ask")
        assertEquals("only asks", Face.Words, choices.face)
        press("Restore")
        until { !says("Restore from a file") }
        assertEquals(1, choices.widgets.size)
        assertEquals(1, app.cautley.looks.all.size)
        assertEquals(Face.Dial, choices.face)
        restart()
        assertEquals(Face.Dial to 1, choices.face to app.cautley.looks.all.size)
        assertEquals(copy.time, Copies(app).all.single().time)
        settings()
        press("Backup")
        tap("Remove $date")
        assertTrue(app.cautley.copies.all.isEmpty() && Copies(app).all.isEmpty())
    }
    private fun settingsAre() = (choices.keys - "widgets").sorted().associateWith { choices[it] }

    @Test
    fun `what is no backup changes nothing`() {
        start()
        hang(Wall.Fuji)
        choices.face = Face.Dial
        restore("Just some words".toByteArray())
        until { says("This backup can’t be opened") }
        shot("no backup")
        assertTrue(app.cautley.copies.all.isEmpty())

        // A backup that was cut short, and one that wants to be somewhere else.
        val whole = ByteArrayOutputStream().also { kotlinx.coroutines.runBlocking { app.cautley.looks.pack(it, "") } }.toByteArray()
        choices.face = Face.Words
        assertTrue(runCatching { kotlinx.coroutines.runBlocking { app.cautley.looks.unpack(ByteArrayInputStream(whole.copyOf(whole.size / 2))) } }.isFailure)
        val sly = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                for (name in listOf("../sly", "looks/../../sly", "looks/1/../../../sly", "/sly")) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(1)
                    zip.closeEntry()
                }
            }
        }.toByteArray()
        assertEquals("../sly", ZipInputStream(ByteArrayInputStream(sly)).nextEntry?.name)
        assertTrue(runCatching { kotlinx.coroutines.runBlocking { app.cautley.looks.unpack(ByteArrayInputStream(sly)) } }.isFailure)
        assertTrue(app.dataDir.parentFile!!.walk().none { it.name == "sly" })
        assertEquals(Face.Words to Wall.Fuji, choices.face to pictures.wall(false))
        assertFalse(File(app.noBackupFilesDir, "unpacked").exists())
    }
}
