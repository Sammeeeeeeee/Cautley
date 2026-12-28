package app.cautley

import android.Manifest
import android.app.SearchManager
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.ContactsContract
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.util.Collections
import java.util.Locale

/** The search also finds what is no app, once few of them are left. */
class SearchTest : Rig() {
    private val usual = Forecast.ask
    private val asked = Collections.synchronizedList(mutableListOf<String>())

    @Before fun listen() { Forecast.ask = { asked += it; """["why is",["why is the sky blue","why is my eye twitching","why is the sea salty","why is it so cold"]]""" } }
    @After fun hush() { Forecast.ask = usual }

    /** Everybody there is, of whom Mum has a face. */
    private class People : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, where: String?, values: Array<String>?, order: String?) = MatrixCursor(columns).apply {
            listOf("Mum", "Camille Durand", "Cameron", "Campbell Plumbing", "Camden Library").forEachIndexed { i, it -> addRow(arrayOf<Any?>(i + 1L, "key$i", it, if (i == 0) "content://${ContactsContract.AUTHORITY}/face" else null)) }
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val face = File(context!!.cacheDir, "face.png")
            val all = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            Canvas(all).run {
                drawColor(0xFFF2B8A0.toInt())
                drawCircle(48f, 40f, 18f, Paint().apply { color = 0xFF6B3F2A.toInt() })
                drawCircle(48f, 100f, 36f, Paint().apply { color = Color.WHITE })
            }
            face.outputStream().use { all.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return ParcelFileDescriptor.open(face, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, where: String?, values: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, of: Array<String>?) = 0
    }

    override fun prepare() {
        shadowOf(app.getSystemService(LauncherApps::class.java)).setHasShortcutHostPermission(true)
        for ((of, id, label) in listOf(Triple("Messages", "mum", "Mum"), Triple("Phone", "call", "Mum mobile"), Triple("Maps", "home", "Go home"), Triple("Camera", "selfie", "Take a selfie")))
            shadowOf(app.getSystemService(LauncherApps::class.java)).addDynamicShortcut(
                ShortcutInfo.Builder(app.createPackageContext("app.${of.lowercase()}", 0), id).setShortLabel(label).setIntent(Intent("open.$id"))
                    .setActivity(ComponentName("app.${of.lowercase()}", "app.${of.lowercase()}.Main")).build(),
            )
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, org.robolectric.Robolectric.buildContentProvider(People::class.java).create(ContactsContract.AUTHORITY).get())
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        app.getSharedPreferences("home", 0).edit().putBoolean("smart", true).commit()
    }

    private fun opened() = generateSequence { shadowOf(app).nextStartedActivity }.toList()
    private var open = false
    private fun type(words: String) {
        if (!open) rule.onRoot().performTouchInput { swipeUp(height * .6f, height * .2f) }
        open = true
        settle()
        find("Search apps").performTextReplacement(words)
        repeat(4) { settle(); Thread.sleep(50) }
        rule.mainClock.advanceTimeBy(1000)
        repeat(4) { settle(); Thread.sleep(50) }
    }
    private fun there(name: String) = rule.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `apps come first, then who and what there is`() {
        start()
        type("cam")
        shot("smart_cam")
        val rows = listOf("Camera", "Camille Durand", "Cameron", "Campbell Plumbing").map { rule.onNodeWithText(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top }
        assertEquals(rows.sorted(), rows)
        assertTrue("no more than three of a kind", !there("Camden Library"))
        type("mum")
        shot("smart_mum")
        assertEquals(emptyList<String>(), asked)
        rule.onNodeWithText("Mum mobile").performClick()
        settle()
        assertEquals("open.call", opened().last().action)
        type("cami")
        find("Search apps").performImeAction()
        settle()
        opened().last().run { assertEquals(Intent.ACTION_VIEW to "content://com.android.contacts/contacts/lookup/key1/2", action to dataString) }
    }

    @Test
    fun `a sum is worked out and copied`() {
        start()
        type("12% of 80")
        shot("smart_sum")
        rule.onNodeWithText(number(9.6)).performClick()
        settle()
        assertEquals(number(9.6), "${app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text}")
        assertEquals(emptyList<String>(), asked)
        assertEquals(0, opened().size)
    }

    @Test
    fun `plans say when they are`() {
        start()
        type("den")
        shot("smart_plan")
        rule.onNodeWithText("Dentist").performClick()
        settle()
        assertEquals(Intent.ACTION_VIEW, opened().last().action)
    }

    @Test
    fun `the web is only asked for what is not on the phone`() {
        start()
        type("why is")
        shot("smart_web")
        assertEquals(listOf("https://duckduckgo.com/ac/?type=list&q=why%20is"), asked)
        assertTrue(!there("why is it so cold"))
        rule.onNodeWithText("why is the sky blue").performClick()
        settle()
        assertEquals("why is the sky blue", opened().last().getStringExtra(SearchManager.QUERY))
        for (nobody in listOf("07700 900123", "zz", "me@example.org")) type(nobody)
        assertEquals(1, asked.size)
    }

    @Test
    fun `hidden apps offer nothing, and switched off there are only apps`() {
        start()
        val apps = own<Apps>("apps")
        done { apps.hide(apps.named.first { it.name == "Phone" }, true) }
        type("mum")
        assertTrue(there("Mum") && !there("Mum mobile"))
        rule.runOnUiThread { choices.smart = false }
        type("why is")
        type("cami")
        assertTrue(!there("Camille Durand") && asked.isEmpty())
    }

    @Test
    fun `switched on, it asks for contacts and does without`() {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        app.getSharedPreferences("home", 0).edit().putBoolean("smart", false).commit()
        start()
        rule.runOnUiThread { choices.smart = false }
        rule.onRoot().performTouchInput { longClick(Offset(centerX, height * .15f)) }
        settle()
        val switch = rule.onNode(hasText("Smart search") and isToggleable())
        switch.performScrollTo().performClick()
        settle()
        switch.assertIsOn()
        shot("smart_settings")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        type("mum")
        assertTrue(!there("Mum") || rule.onAllNodesWithText("Mum").fetchSemanticsNodes().size == 1)
        assertTrue(there("Mum mobile"))
    }

    @Test
    fun `sums are taken for what they are`() {
        for ((typed, all) in listOf(
            "12*7" to 84.0, "3x4" to 12.0, "0.1+0.2" to .3, "2+3*4" to 14.0, "(2+3)*4" to 20.0, "2^3^2" to 512.0, "-2^2" to -4.0, "15% of 80" to 12.0, "20% off 50" to 40.0, "100+10%" to 110.0,
            "sqrt(16)+1" to 5.0, "√9" to 3.0, "2(3+4)" to 14.0, "1,200 / 4" to 300.0, "7 − 10" to -3.0, "12*7+" to 84.0, "(1+2" to 3.0, "2 pi" to null, "10 ÷ 4 =" to 2.5,
            "1/0" to null, "42" to null, "maps" to null, "020-7946-0018" to null, "28/12/2026" to null, "2026-12-28" to null, "1password" to null, "a+b" to null, "5 5" to null, "" to null, "3..4+1" to null,
        )) assertEquals(typed, all, sum(typed, Locale.UK))
        assertEquals(3.0, sum("1,5*2", Locale.GERMANY))
        assertEquals("1,234,567.5", number(1234567.5, where = Locale.UK))
        assertEquals("1234567.5", number(1234567.5, true, Locale.UK))
    }
}
