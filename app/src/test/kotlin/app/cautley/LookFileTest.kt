package app.cautley

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.os.Process
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.launch
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A look holds everything there is to choose, and goes into a file of its own. */
@Config(shadows = [RouteTest.Phone::class])
class LookFileTest : Rig() {
    private val file = Uri.parse("content://files/look")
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
    /** Long enough for a message to go. */
    private fun pass() {
        rule.mainClock.advanceTimeBy(8000)
        settle()
    }
    private fun looks() {
        settings()
        press("Looks")
    }
    private fun add(what: ByteArray) {
        shadowOf(app.contentResolver).registerInputStreamSupplier(file) { ByteArrayInputStream(what) }
        press("Add from a file")
        pick(Intent.ACTION_OPEN_DOCUMENT)
    }
    private fun change() {
        hang(Wall.Silk)
        choices.face = Face.Words
        choices.elsewhere = emptyList()
        choices.hidden = setOf(MAPS)
        choices.others = true
        settle()
    }
    private fun settingsAre() = (choices.keys - setOf("widgets", "hidden", "others")).sorted().associateWith { choices[it] }

    @Test
    fun `a look brings everything back, on this phone or from a file on another`() {
        start()
        hang(Wall.Fuji)
        choices.face = Face.Dial
        choices.elsewhere = listOf(CLAUDE)
        choices.hidden = setOf(CAMERA)
        rule.runOnUiThread { widgets.add(widgets.available().single()) }
        allow()
        val id = choices.widgets.keys.single()
        widgets.edit(id)
        widgets.pull(180f)
        widgets.edit(null)
        placed = intArrayOf(id)
        looks()
        look()
        press("Save this look")
        until { app.cautley.looks.all.size == 1 }
        find("Name").performTextReplacement("Night")
        settle()
        shot("one look")
        val saved = app.cautley.looks.all.single()
        val image = saved.image!!.readBytes()
        val out = ByteArrayOutputStream()
        shadowOf(app.contentResolver).registerOutputStream(file, out)
        tap("Save Night to a file")
        until { says("Include") }
        shot("hidden apps")
        press("Include")
        pick(Intent.ACTION_CREATE_DOCUMENT)
        until { says("File saved") }
        // They are where they left off.
        rule.onNode(hasText("Add from a file")).assertIsDisplayed()
        shot("look saved")
        repeat(2) { back() }
        val first = settingsAre()

        // On this phone Android has nothing to ask.
        rule.runOnUiThread { widgets.remove(id) }
        change()
        assertTrue(choices.widgets.isEmpty())
        looks()
        tap("Night")
        until { says("Discard") }
        press("Discard")
        until { !says("Add from a file") }
        assertEquals(first, settingsAre())
        assertEquals(Wall.Fuji, pictures.wall(false))
        assertEquals(mapOf(id to 180), choices.widgets)
        assertNull(shadowOf(rule.activity).nextStartedActivityForResult)
        assertEquals("what is hidden here stays as it is", setOf(MAPS), choices.hidden)
        assertTrue("routines still work", choices.others)

        // Another phone, more or less.
        looks()
        tap("Remove Night")
        assertTrue(app.cautley.looks.all.isEmpty())
        shot("look removed")
        press("Undo")
        pass()
        assertEquals("a slip is no loss", listOf(saved), app.cautley.looks.all)
        assertArrayEquals(image, saved.image!!.readBytes())
        tap("Remove Night")
        pass()
        assertFalse(says("Undo"))
        until { !saved.folder.exists() }
        rule.runOnUiThread { widgets.remove(id) }
        placed = intArrayOf()
        change()
        add(out.toByteArray())
        until { app.cautley.looks.all.size == 1 }
        settle()
        shot("look added")
        val added = app.cautley.looks.all.single()
        assertEquals("Night", added.name)
        assertArrayEquals(image, added.image!!.readBytes())
        assertEquals("only added", Face.Words to Wall.Silk, choices.face to pictures.wall(false))
        tap("Night")
        until { says("Don’t save") }
        press("Don’t save")
        until { !says("Add from a file") }
        allow()
        assertEquals(first, settingsAre())
        assertEquals(Wall.Fuji, pictures.wall(false))
        assertEquals("both are hidden", setOf(CAMERA, MAPS), choices.hidden)
        assertEquals(180, choices.widgets.values.single())
        assertEquals(weather, widgets.info(choices.widgets.keys.single())?.provider)
        shot("look back")

        // Its widget is here by now, under another number.
        placed = choices.widgets.keys.toIntArray()
        until { File(added.folder, "here").exists() }
        choices.hidden = emptySet()
        choices.face = Face.Line
        rule.runOnUiThread { app.cautley.work.launch { app.cautley.looks.wear(added) } }
        until { choices.face == Face.Dial }
        assertEquals("but only once", emptySet<String>(), choices.hidden)
        // The same file again is the same look.
        looks()
        add(out.toByteArray())
        until { app.cautley.looks.all.single() !== added }
        settle()
        tap("Night")
        until { !says("Add from a file") }
        assertNull(shadowOf(rule.activity).nextStartedActivityForResult)
        assertEquals(placed.toList(), choices.widgets.keys.toList())
        restart()
        assertEquals(Face.Dial to 1, choices.face to app.cautley.looks.all.size)
    }

    private val all get() = app.cautley.looks.all
    private val worn get() = app.cautley.looks.worn?.name

    @Test
    fun `what is not in a look yet can be saved first`() {
        start()
        hang(Wall.Fuji)
        choices.face = Face.Dial
        looks()
        look()
        press("Save this look")
        until { all.size == 1 }
        assertEquals("Look 1", worn)
        // Nothing would be lost, so nothing is asked.
        tap("Look 1")
        until { !says("Add from a file") }

        choices.face = Face.Stacked
        hang(Wall.Sierra)
        looks()
        look()
        tap("Look 1")
        until { says("Discard") }
        shot("changed")
        // Back is a no to all of it.
        back()
        assertFalse(says("Discard"))
        assertEquals("only asks", Face.Stacked to 1, choices.face to all.size)
        press("Save this look")
        until { all.size == 2 }
        assertEquals("Look 2", worn)

        // Neither old nor new: the one it came from can have it, or another.
        choices.face = Face.Words
        val second = all.last()
        val image = second.image!!.readBytes()
        settle()
        look()
        tap("Look 1")
        until { says("Don’t save") }
        shot("not saved")
        press("Update Look 2")
        until { !says("Add from a file") }
        assertEquals(Face.Dial to "Look 1", choices.face to worn)
        assertEquals("what asks for it still finds it", listOf("Look 1", second.id), listOf(all.first().name, all.last().id))
        assertFalse(image.contentEquals(all.last().image!!.readBytes()))
        looks()
        tap("Look 2")
        until { !says("Add from a file") }
        assertEquals(Face.Words to Wall.Sierra, choices.face to pictures.wall(false))
        choices.face = Face.Line
        looks()
        look()
        tap("Look 1")
        until { says("Save as new") }
        press("Save as new")
        until { !says("Add from a file") }
        assertEquals(Face.Dial to 3, choices.face to all.size)

        // Another wallpaper is not in there. The page stays, as there is nothing else to put on.
        hang(Wall.Silk)
        looks()
        look()
        tap("Look 1")
        until { says("Discard") }
        press("Update")
        until { says("Updated") }
        shot("updated")
        assertTrue(says("Add from a file"))
        assertEquals(3, all.size)
        tap("Look 1")
        until { !says("Add from a file") }
        assertEquals(Wall.Silk, pictures.wall(false))

        // What came from nowhere.
        looks()
        tap("Remove Look 1")
        pass()
        assertNull(worn)
        choices.face = Face.Hour
        look()
        tap("Look 2")
        until { says("Don’t save") }
        shot("from nowhere")
        press("Save")
        until { !says("Add from a file") }
        assertEquals(Face.Words to 3, choices.face to all.size)
        restart()
        assertEquals("Look 2", worn)
    }

    @Test
    fun `it also keeps the weather, the light, the tilt and the dock, but not the town`() {
        val usual = Forecast.ask
        Forecast.ask = { throw IOException() }
        try {
            start()
            val leeds = "Leeds\t53.8\t-1.55"
            val on = mapOf("weather" to "true", "sun" to "true", "tilt" to "true", "suggests" to "true", "kinds" to "Clouds Rain Snow")
            val off = mapOf("weather" to "false", "sun" to "false", "tilt" to "false", "suggests" to "false", "kinds" to choices["kinds"]!!)
            fun now() = on.keys.associateWith { choices[it] }
            // One from before they were there is as good as one with all of them off, and leaves them alone.
            done { app.cautley.looks.save(null) }
            val old = File(all.single().folder, "choices").apply { writeText(readText().split('\u0000').filter { it.substringBefore('=') !in on }.joinToString("\u0000")) }
            assertFalse("weather=" in old.readText())
            for ((key, value) in on - "suggests") choices[key] = value
            rule.runOnUiThread { choices.suggest(true) }
            choices.place = leeds
            // In whatever order they were chosen.
            choices.kinds = setOf(Element.Snow, Element.Clouds, Element.Rain)
            assertFalse(done { app.cautley.looks.saved(all.single()) } && now() == off)
            done { app.cautley.looks.save(null) }
            val (first, second) = all
            assertFalse("Leeds" in File(second.folder, "choices").readText())
            assertTrue(done { app.cautley.looks.saved(second) })
            done { app.cautley.looks.wear(first) }
            assertEquals(on, now())

            for ((key, value) in off - "suggests") choices[key] = value
            rule.runOnUiThread { choices.suggest(false) }
            assertTrue("the first has it all", done { app.cautley.looks.saved(second) })
            choices.place = ""
            val since = choices.since
            done { app.cautley.looks.wear(second) }
            assertEquals(on, now())
            assertEquals("", choices.place)
            assertTrue("what was opened meanwhile does not count", choices.since > since)
        } finally { Forecast.ask = usual }
    }

    @Test
    fun `an update that was cut short loses nothing`() {
        start()
        done { app.cautley.looks.save(null) }
        val folder = all.single().folder
        val (old, new) = listOf(".old", ".new").map { File(folder.path + it) }
        folder.copyRecursively(new)
        assertTrue(folder.renameTo(old))
        assertEquals(listOf(folder), Looks(app.cautley).all.map(Look::folder))
        assertFalse(old.exists() || new.exists())
        folder.copyRecursively(old)
        assertEquals(listOf(folder), Looks(app.cautley).all.map(Look::folder))
        assertFalse(old.exists())
    }

    @Test
    fun `the panel is not in the picture`() {
        start()
        hang(Wall.Fuji)
        settle()
        looks()
        look()
        press("Save this look")
        until { all.size == 1 }
        repeat(2) { back() }
        tap("Widgets")
        rule.mainClock.advanceTimeBy(2000)
        settle()
        shot("panel")
        looks()
        look()
        press("Save this look")
        until { all.size == 2 }
        val (without, with) = all.map { it.image!!.readBytes() }
        shot("panel put away")
        assertArrayEquals(without, with)
    }

    @Test
    fun `looks and backups from before still work`() {
        start()
        hang(Wall.Fuji)
        rule.runOnUiThread { widgets.add(widgets.available().single()) }
        allow()
        val here = choices.widgets
        looks()
        val old = zip("home/choices" to "face=Dial\u0000elsewhere=$CLAUDE\u0000others=true\u0000top=", "home/widgets" to "${weather.flattenToString()} 90", "home/walls" to "null\nnull",
            "looks/1700000000000/name" to "Dawn", "looks/1700000000000/choices" to "face=Words\u0000top=", "looks/1700000000000/walls" to "null\nnull")
        add(old)
        until { app.cautley.looks.all.size == 2 }
        settle()
        assertEquals(listOf("Dawn", "Look 1"), app.cautley.looks.all.map(Look::name))
        shot("from before")
        tap("Dawn")
        until { says("Don’t save") }
        press("Don’t save")
        until { choices.face == Face.Words }
        assertEquals("it says nothing about widgets", here, choices.widgets)
        until { !says("Add from a file") }
        looks()
        tap("Look 1")
        until { says("Don’t save") }
        press("Don’t save")
        until { choices.face == Face.Dial }
        assertEquals(listOf(CLAUDE) to false, choices.elsewhere to choices.others)
    }

    @Test
    fun `a file to share gives nothing away`() {
        start()
        hang(Wall.Fuji)
        rule.runOnUiThread { widgets.add(widgets.available().single()) }
        allow()
        choices.icons = mapOf(MAPS to Chosen("pack", "map"), CAMERA to Chosen("pack", "lens"))
        choices.elsewhere = listOf("app.maps", CLAUDE)
        // By the time it is hidden there are others in the dock.
        done { own<Apps>("apps").run { for (other in all.filter { it.packageName != "app.maps" }) favourite(other) } }
        // The one app may be out of sight and still have drawn the icons.
        choices.listIcons = "app.maps"
        val events = hasText("Lunch with Alex", substring = true)
        until { rule.onAllNodes(events).fetchSemanticsNodes().isNotEmpty() }
        looks()
        look()
        press("Save this look")
        until { app.cautley.looks.all.size == 1 }
        // With nothing hidden there is nothing to ask.
        tap("Save Look 1 to a file")
        until { shadowOf(rule.activity).nextStartedActivityForResult?.intent?.action == Intent.ACTION_CREATE_DOCUMENT }
        choices.events = false
        choices.alarm = false
        choices.hidden = setOf(MAPS)
        settle()
        look()
        press("Save this look")
        until { app.cautley.looks.all.size == 2 }
        val (one, two) = app.cautley.looks.all.map { it.image!!.readBytes() }
        assertArrayEquals("nothing from the calendar in the picture", two, one)

        val out = ByteArrayOutputStream()
        shadowOf(app.contentResolver).registerOutputStream(file, out)
        tap("Save Look 2 to a file")
        until { says("Leave out") }
        press("Leave out")
        pick(Intent.ACTION_CREATE_DOCUMENT)
        until { says("File saved") }
        val look = app.cautley.looks.all.last()
        fun said(what: ByteArray) = ZipInputStream(ByteArrayInputStream(what)).use { zip -> generateSequence { zip.nextEntry }.associate { it.name.substringAfterLast('/') to String(zip.readBytes()) } }
        val shared = said(out.toByteArray())
        val whole = said(ByteArrayOutputStream().also { done { app.cautley.looks.pack(look, it, true) } }.toByteArray())
        assertEquals(whole.keys, shared.keys)
        assertEquals(listOf("choices", "widgets"), whole.filterValues { "app.maps" in it }.keys.sorted())
        val told = shared.getValue("choices").split('\u0000')
        assertEquals("", shared["widgets"])
        assertEquals(listOf("listIcons=app.maps"), told.filter { "app.maps" in it })
        assertTrue("$CAMERA\tpack\tlens" in shared.getValue("choices") && "elsewhere=$CLAUDE" in told && told.none { it.startsWith("hidden=") })
    }

    @Test
    fun `nor does one saved before an app was hidden`() {
        start()
        val apps = own<Apps>("apps")
        val phone = apps.dock.first()
        done { apps.favourite(phone) }
        settle()
        looks()
        look()
        press("Save this look")
        until { all.size == 1 }
        val looks = app.cautley.looks
        fun out(whole: Boolean) = ByteArrayOutputStream().also { done { looks.pack(all.single(), it, whole) } }.toByteArray().let { file ->
            ZipInputStream(ByteArrayInputStream(file)).use { zip -> generateSequence { zip.nextEntry }.associate { it.name.substringAfterLast('/') to String(zip.readBytes()) } }
        }
        done { apps.hide(apps.named.first { it !in apps.dock }, true) }
        assertFalse("there is nothing about that one in it", done { looks.hides(all.single()) })
        assertTrue("image" in out(false))
        done { apps.hide(phone, true) }
        assertTrue(done { looks.hides(all.single()) })
        assertTrue(out(true).run { "image" in this && phone.id in getValue("choices") })
        assertTrue(out(false).run { "image" !in this && values.none { phone.packageName in it } })
    }

    @Test
    fun `a look that cannot be opened changes nothing`() {
        start()
        hang(Wall.Fuji)
        choices.face = Face.Dial
        val was = File(app.filesDir, "day.jpg").readBytes()
        fun jpg(wide: Int, tall: Int) = ByteArrayOutputStream().also { Bitmap.createBitmap(wide, tall, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        // It says it is 60000 by 60000.
        val vast = jpg(16, 16).also { file ->
            val at = file.indices.first { file[it] == 0xFF.toByte() && file[it + 1] == 0xC0.toByte() }
            for (i in listOf(5, 7)) for ((j, byte) in listOf(0xEA, 0x60).withIndex()) file[at + i + j] = byte.toByte()
        }
        looks()
        for ((i, bad) in listOf("no picture".toByteArray(), vast).withIndex()) {
            val look = files("looks/$i/name" to "Bad $i".toByteArray(), "looks/$i/choices" to "face=Words\u0000top=".toByteArray(), "looks/$i/day.jpg" to jpg(90, 195), "looks/$i/night.jpg" to bad)
            add(look)
            until { all.size == i + 1 }
            settle()
            tap("Bad $i")
            until { says("Don’t save") }
            press("Don’t save")
            until { says("This look can’t be opened") }
            assertEquals(Face.Dial to Wall.Fuji, choices.face to pictures.wall(false))
            assertArrayEquals(was, File(app.filesDir, "day.jpg").readBytes())
            assertNull(pictures.night)
            pass()
        }
        shot("cannot be opened")
        // A narrow strip is a picture like any other.
        add(files("looks/3/name" to "Strip".toByteArray(), "looks/3/choices" to "face=Words\u0000top=".toByteArray(), "looks/3/day.jpg" to jpg(1080, 40), "looks/3/night.jpg" to jpg(40, 1080)))
        until { all.size == 3 }
        settle()
        tap("Strip")
        until { says("Don’t save") }
        press("Don’t save")
        until { choices.face == Face.Words }
        // Whatever is there instead of a wallpaper, there is a home screen.
        File(app.filesDir, "night.jpg").writeBytes(vast)
        restart()
        until { pictures.ready && pictures.day != null }
        assertNull(pictures.night)
        shot("strip")
    }

    @Test
    fun `a widget comes back to its place`() {
        placed = intArrayOf(7, 8, 9)
        choices.widgets = mapOf(7 to 64, 8 to 128, 9 to 212)
        start()
        settings()
        press("Widgets")
        rule.onAllNodes(hasContentDescription("Remove Widget"))[1].performClick()
        settle()
        assertEquals(listOf(7, 9), choices.widgets.keys.toList())
        shot("widget removed")
        press("Undo")
        pass()
        assertEquals(listOf(7 to 64, 8 to 128, 9 to 212), choices.widgets.toList())
        rule.onAllNodes(hasContentDescription("Remove Widget"))[0].performClick()
        settle()
        pass()
        assertFalse(says("Undo"))
        assertEquals(listOf(8, 9), choices.widgets.keys.toList())
    }

    @Test
    fun `looks move to where Android copies them from`() {
        val old = File(app.noBackupFilesDir, "looks")
        File(old, "1700000000000").run {
            mkdirs()
            File(this, "name").writeText("Dawn")
            File(this, "choices").writeText("face=Words\u0000top=")
            File(this, "walls").writeText("null\nnull")
        }
        start()
        // As the next time it is opened, with the new version.
        val looks = Looks(app.cautley)
        val look = looks.all.single()
        assertEquals("Dawn" to File(app.filesDir, "looks/1700000000000"), look.name to look.folder)
        assertFalse(old.exists())
        choices.hides = .9f
        choices.blur = BLURS
        rule.runOnUiThread { app.cautley.work.launch { looks.wear(look) } }
        until { choices.face == Face.Words }
        assertEquals("nothing was blurred then", .5f to 0, choices.hides to choices.blur)
        assertEquals("they stay there", listOf(look.folder), Looks(app.cautley).all.map(Look::folder))

        // The cloud has no room for them. From phone to phone there are no rules, which leaves nothing out.
        val rules = app.resources.getXml(R.xml.copies)
        val said = generateSequence { rules.next().takeIf { it != XmlPullParser.END_DOCUMENT } }.filter { it == XmlPullParser.START_TAG }
            .map { listOfNotNull(rules.name, rules.getAttributeValue(null, "domain"), rules.getAttributeValue(null, "path")) }.toList()
        assertEquals(listOf(listOf("data-extraction-rules"), listOf("cloud-backup"), listOf("exclude", "file", "looks"), listOf("exclude", "file", "earlier")), said)
    }

    @Test
    fun `only the main thread changes the list a page may be drawing`() {
        start()
        val looks = app.cautley.looks
        val list = Looks::class.java.getDeclaredField("all\$delegate").apply { isAccessible = true }.get(looks)
        val from = ConcurrentHashMap.newKeySet<Thread>()
        val watch = Snapshot.registerGlobalWriteObserver { if (it === list) from += Thread.currentThread() }
        fun by(what: suspend () -> Unit): Set<Thread> { from.clear(); done(what); return from.toSet() }
        val main = setOf(Looper.getMainLooper().thread)
        val out = ByteArrayOutputStream()
        assertEquals("saved", main, by { looks.save(null) })
        assertEquals("updated", main, by { looks.update(looks.all.single(), null) })
        done { looks.pack(looks.all.single(), out, true) }
        assertEquals("added", main, by { looks.unpack(ByteArrayInputStream(out.toByteArray())) })
        watch.dispose()
    }

    @Test
    fun `what is no look changes nothing`() {
        start()
        hang(Wall.Fuji)
        choices.face = Face.Dial
        looks()
        add("Just some words".toByteArray())
        until { says("This file can’t be opened") }
        shot("no look")
        look()
        press("Save this look")
        until { app.cautley.looks.all.size == 1 }

        // A file that was cut short, and one that wants to be somewhere else.
        val looks = app.cautley.looks
        val whole = ByteArrayOutputStream().also { done { looks.pack(looks.all.single(), it, true) } }.toByteArray()
        val before = looks.all.single().folder.listFiles()!!.associate { it.name to it.length() }
        assertTrue(runCatching { done { looks.unpack(ByteArrayInputStream(whole.copyOf(whole.size / 2))) } }.isFailure)
        val sly = zip("../sly" to "1", "looks/../../sly" to "1", "looks/1/../../../sly" to "1", "/sly" to "1")
        assertEquals("../sly", ZipInputStream(ByteArrayInputStream(sly)).nextEntry?.name)
        assertTrue(runCatching { done { looks.unpack(ByteArrayInputStream(sly)) } }.isFailure)
        assertTrue(app.dataDir.parentFile!!.walk().none { it.name == "sly" })
        val vast = files("looks/1/choices" to "face=Words".toByteArray(), "looks/1/name" to ByteArray(1_000_001))
        assertTrue(vast.size < 10_000)
        assertTrue(runCatching { done { looks.unpack(ByteArrayInputStream(vast)) } }.isFailure)
        assertEquals(before, looks.all.single().folder.listFiles()!!.associate { it.name to it.length() })
        assertEquals(Face.Dial to Wall.Fuji, choices.face to pictures.wall(false))
        assertFalse(File(app.noBackupFilesDir, "unpacked").exists())
    }

    private fun zip(vararg said: Pair<String, String>) = files(*said.map { (name, it) -> name to it.toByteArray() }.toTypedArray())
    private fun files(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, said) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(said)
                zip.closeEntry()
            }
        }
    }.toByteArray()
    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private companion object {
        const val CAMERA = "app.camera/app.camera.Main"
        const val MAPS = "app.maps/app.maps.Main"
    }
}
