package app.cautley

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Looks in files, which the person keeps wherever they like. */
class LookFiles(val save: (Look) -> Unit, val open: () -> Unit) {
    var busy by mutableStateOf(false)
    /** How the last of it went. */
    var said by mutableStateOf("")
}

/** Outlives Settings, because the file is picked in another app. [tell] says how it went if Settings is gone. */
@Composable
fun rememberLookFiles(stage: Stage, tell: (String) -> Unit): LookFiles {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val looks = context.cautley.looks
    val resolver = context.contentResolver
    var going by rememberSaveable { mutableStateOf("") }
    lateinit var files: LookFiles
    fun once(what: suspend () -> String) {
        files.busy = true
        // Half a file would be worse than none.
        scope.launch(NonCancellable) {
            files.said = withContext(Dispatchers.IO) { what() }
            files.busy = false
            if (!stage.motion.settingsOpen && files.said.isNotEmpty()) tell(files.said)
        }
    }
    val to = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ZIP)) { uri: Uri? ->
        if (uri != null) once {
            runCatching { looks.pack(looks.all.first { it.id == going }, resolver.openOutputStream(uri, "wt")!!) }
                .onFailure { runCatching { DocumentsContract.deleteDocument(resolver, uri) } }
                .fold({ "File saved" }) { "The file can’t be saved" }
        }
    }
    val from = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) once { runCatching { resolver.openInputStream(uri)!!.use { looks.unpack(it) } }.fold({ "" }) { "This file can’t be opened" } }
    }
    files = remember {
        LookFiles({
            going = it.id
            runCatching { to.launch("Cautley ${it.name.trim()}.zip") }
        }) {
            // Not every app that keeps files knows what a zip is.
            runCatching { from.launch(arrayOf(ZIP, "application/x-zip-compressed", "application/octet-stream")) }
        }
    }
    return files
}

private const val ZIP = "application/zip"
