package app.cautley

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate

/** A backup the person keeps somewhere. In [folder] is only where that is, and what the home screen looked like. */
class Copy(val folder: File) {
    val time get() = folder.name.toLong()
    val image get() = File(folder, "image")
    val place by lazy { File(folder, PLACE).readText().toUri() }

    companion object { const val PLACE = "place" }
}

/** Every [Copy] that was saved or opened here, the newest first. */
class Copies(private val context: Context) {
    private val folder = File(context.noBackupFilesDir, "copies")
    var all by mutableStateOf(kept())
        private set
    private fun kept() = folder.listFiles().orEmpty().filter { it.name.toLongOrNull() != null && File(it, Copy.PLACE).exists() }.map(::Copy).sortedByDescending(Copy::time)

    /** Not every app that keeps files lets us back in later. */
    suspend fun add(place: Uri, time: Long, image: ByteArray?) = withContext(Dispatchers.IO) { runCatching {
        context.contentResolver.takePersistableUriPermission(place, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        all.filter { it.place == place }.forEach { it.folder.deleteRecursively() }
        val copy = File(folder, "$time").apply { deleteRecursively() }.apply { mkdirs() }
        image?.let { File(copy, "image").writeBytes(it) }
        File(copy, Copy.PLACE).writeText("$place")
        all = kept()
    } }

    /** The file itself stays where it is. */
    fun remove(copy: Copy) {
        runCatching { context.contentResolver.releasePersistableUriPermission(copy.place, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        copy.folder.deleteRecursively()
        all -= copy
    }
}

/** Everything that was chosen, in a file the person keeps wherever they like. */
class Backup(val save: (Bitmap?) -> Unit, val open: () -> Unit, val restore: (Copy) -> Unit) {
    var busy by mutableStateOf(false)
    /** How the last of it went. */
    var said by mutableStateOf("")
}

/** Outlives Settings, because the file is picked in another app. [done] once all of it is back. [tell] says how it went if Settings is gone. */
@Composable
fun rememberBackup(widgets: Widgets, stage: Stage, tell: (String) -> Unit, done: () -> Unit): Backup {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copies = context.cautley.copies
    var image by remember { mutableStateOf<Bitmap?>(null) }
    lateinit var backup: Backup
    fun once(what: suspend () -> String) {
        if (backup.busy) return
        backup.busy = true
        backup.said = ""
        // Half of it would be worse than none.
        scope.launch(NonCancellable) {
            backup.said = what()
            backup.busy = false
            if (!stage.motion.settingsOpen && backup.said.isNotEmpty()) tell(backup.said)
        }
    }
    suspend fun bring(uri: Uri): Unpacked? {
        val all = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)!!.use { context.cautley.looks.unpack(it) } } }.getOrNull() ?: return null
        done()
        widgets.bring(all.widgets)
        return all
    }
    val to = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ZIP)) { uri: Uri? ->
        if (uri != null) once {
            val list = widgets.list()
            withContext(Dispatchers.IO) {
                val shot = image?.let { ByteArrayOutputStream().apply { it.compress(Bitmap.CompressFormat.JPEG, 90, this) }.toByteArray() }
                runCatching { context.cautley.looks.pack(context.contentResolver.openOutputStream(uri, "wt")!!, list, shot) }
                    .onSuccess { copies.add(uri, it, shot) }
                    .onFailure { runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) } }
            }.fold({ "Backup saved" }) { "The backup can’t be saved" }
        }
    }
    val from = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) once {
            val all = bring(uri) ?: return@once LOST
            copies.add(uri, all.time, all.image)
            ""
        }
    }
    backup = remember {
        Backup({
            image = it
            runCatching { to.launch("Cautley ${LocalDate.now()}.zip") }
        }, {
            // Not every app that keeps files knows what a zip is.
            runCatching { from.launch(arrayOf(ZIP, "application/x-zip-compressed", "application/octet-stream")) }
        }) { once { if (bring(it.place) == null) LOST else "" } }
    }
    return backup
}

/** Every backup there is, as the home screen looked in it. The first tap only asks, because it changes everything. */
@Composable
fun BackupRoom(backup: Backup, photo: () -> Bitmap, palette: Palette, back: () -> Unit) = Hall("Backup", palette, back) {
    val context = LocalContext.current
    val feel = LocalFeel.current
    val copies = context.cautley.copies
    var asked by remember { mutableStateOf<Copy?>(null) }
    LaunchedEffect(Unit) { backup.said = "" }
    if (backup.said.isNotEmpty()) BasicText(backup.said, Modifier.padding(horizontal = MARGIN.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, Body.copy(color = palette.quiet))
    Phones {
        item("new") {
            More("Save backup", palette, Modifier.animateItem()) {
                feel.press()
                if (!backup.busy) backup.save(runCatching(photo).getOrNull())
            }
        }
        items(copies.all, key = Copy::time) { copy ->
            val date = remember(copy) { DateUtils.formatDateTime(context, copy.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH) }
            val ready = asked == copy
            fun tap() {
                feel.press()
                if (ready) backup.restore(copy)
                asked = copy.takeIf { !ready }
            }
            Column(Modifier.animateItem()) {
                Shown(copy.image, date, palette, ::tap)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).heightIn(min = 48.dp).padding(start = 34.dp).then(if (ready) Modifier.clickable(null, null, role = Role.Button, onClick = ::tap) else Modifier), Alignment.Center) {
                        BasicText(
                            if (ready) "Restore" else date, style = Label.copy(color = if (ready) palette.ink else palette.text, fontWeight = if (ready) FontWeight.SemiBold else Label.fontWeight, textAlign = TextAlign.Center),
                            maxLines = 2,
                        )
                    }
                    Remove(date, palette) { copies.remove(copy) }
                }
            }
        }
        item("file", { GridItemSpan(maxLineSpan) }) { Line("Restore from a file", palette, go = backup.open.takeIf { !backup.busy }) }
    }
}

private const val ZIP = "application/zip"
private const val LOST = "This backup can’t be opened"
