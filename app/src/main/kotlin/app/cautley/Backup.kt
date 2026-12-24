package app.cautley

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Everything that was chosen, in a file the person keeps wherever they like. */
class Backup(val save: () -> Unit, val restore: () -> Unit) {
    var busy by mutableStateOf(false)
    /** How the last of it went. */
    var said by mutableStateOf("")
}

/** Outlives Settings, because the file is picked in another app. [done] once all of it is back. [tell] says how it went if Settings is gone. */
@Composable
fun rememberBackup(widgets: Widgets, stage: Stage, tell: (String) -> Unit, done: () -> Unit): Backup {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    lateinit var backup: Backup
    fun once(what: suspend () -> String) {
        backup.busy = true
        // Half of it would be worse than none.
        scope.launch(NonCancellable) {
            backup.said = what()
            backup.busy = false
            if (!stage.motion.settingsOpen && backup.said.isNotEmpty()) tell(backup.said)
        }
    }
    val to = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ZIP)) { uri: Uri? ->
        if (uri != null) once {
            val list = widgets.list()
            withContext(Dispatchers.IO) {
                runCatching { context.cautley.looks.pack(context.contentResolver.openOutputStream(uri, "wt")!!, list) }
                    .onFailure { runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) } }
            }.fold({ "Backup saved" }) { "The backup can’t be saved" }
        }
    }
    val from = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) once {
            withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)!!.use { context.cautley.looks.unpack(it) } } }.fold({
                done()
                widgets.bring(it)
                ""
            }) { "This backup can’t be opened" }
        }
    }
    backup = remember {
        Backup({ runCatching { to.launch("Cautley ${LocalDate.now()}.zip") } }, {
            // Not every app that keeps files knows what a zip is.
            runCatching { from.launch(arrayOf(ZIP, "application/x-zip-compressed", "application/octet-stream")) }
        })
    }
    return backup
}

@Composable
fun BackupRoom(backup: Backup, palette: Palette, back: () -> Unit) = Hall("Backup", palette, back) {
    LaunchedEffect(Unit) { backup.said = "" }
    Column(Modifier.padding(horizontal = MARGIN.dp, vertical = 8.dp)) {
        Line("Save backup", palette, go = backup.save.takeIf { !backup.busy })
        Line("Restore backup", palette, go = backup.restore.takeIf { !backup.busy })
        BasicText(backup.said, Modifier.padding(top = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, Body.copy(color = palette.quiet))
    }
}

private const val ZIP = "application/zip"
