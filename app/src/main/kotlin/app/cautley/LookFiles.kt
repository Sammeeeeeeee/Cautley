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
class LookFiles(val save: (look: Look, whole: Boolean) -> Unit, val open: () -> Unit) {
    var busy by mutableStateOf(false)
}

/** Outlives Settings, because the file is picked in another app. [tell] says how it went. */
@Composable
fun rememberLookFiles(tell: (String) -> Unit): LookFiles {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val looks = context.cautley.looks
    val resolver = context.contentResolver
    var going by rememberSaveable { mutableStateOf("") }
    var whole by rememberSaveable { mutableStateOf(true) }
    lateinit var files: LookFiles
    fun once(what: suspend () -> String) {
        files.busy = true
        // Half a file would be worse than none.
        scope.launch(NonCancellable) {
            val said = withContext(Dispatchers.IO) { what() }
            files.busy = false
            if (said.isNotEmpty()) tell(said)
        }
    }
    val to = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ZIP)) { uri: Uri? ->
        if (uri != null) once {
            runCatching { looks.pack(looks.all.first { it.id == going }, resolver.openOutputStream(uri, "wt")!!, whole) }
                .onFailure { runCatching { DocumentsContract.deleteDocument(resolver, uri) } }
                .fold({ "File saved" }) { "The file can’t be saved" }
        }
    }
    val from = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) once { runCatching { resolver.openInputStream(uri)!!.use { looks.unpack(it) } }.fold({ "" }) { "This file can’t be opened" } }
    }
    files = remember {
        LookFiles({ look, all ->
            going = look.id
            whole = all
            runCatching { to.launch("Cautley ${look.name.trim()}.zip") }
        }) {
            // Not every app that keeps files knows what a zip is.
            runCatching { from.launch(arrayOf(ZIP, "application/x-zip-compressed", "application/octet-stream")) }
        }
    }
    return files
}

private const val ZIP = "application/zip"
