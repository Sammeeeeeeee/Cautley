package app.cautley

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Tries wallpapers on, for the day or for dark mode. Only [keep] keeps one: however else the editor closes, the one before comes back. */
class Fitting(
    val choose: (Wall, dark: Boolean) -> Unit, val again: (Past, dark: Boolean) -> Unit,
    /** Asks for a photo of your own. */
    val own: (dark: Boolean) -> Unit,
    /** Shows Muzei's, or asks for it, or for Muzei itself where that is not [there]. */
    val follow: (dark: Boolean, there: Boolean) -> Unit,
    val keep: () -> Unit,
)

/** Outlives the editor: a wallpaper takes a moment, and a photo is picked in another app. [hanging] is whether the editor changes the one for dark mode, or null if it is the clock. */
@Composable
fun rememberFitting(hanging: MutableState<Boolean?>, pictures: Pictures, choices: Choices, visit: Visit, stage: Stage, tell: (String) -> Unit): Fitting {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val motion = stage.motion
    var painting by remember { mutableStateOf<Job?>(null) }
    var forNight by rememberSaveable { mutableStateOf(false) }

    fun hang(dark: Boolean, sorry: String, stands: Boolean = false, choose: suspend (Int, Int) -> Boolean) {
        val shut = !motion.lookOpen
        painting?.cancel()
        choices.attempt()
        painting = scope.launch {
            if (!choose(stage.size.width.toInt(), stage.size.height.toInt())) return@launch tell(sorry)
            choices.hides = .5f
            if (stands) choices.behind = true
            // Without the editor there would be no tick.
            if (!shut) return@launch
            hanging.value = dark
            motion.moveLook(true)
        }
    }
    val picked = rememberLauncherForActivityResult(PickVisualMedia()) { photo ->
        visit.picking = false
        val dark = forNight
        if (photo != null) hang(dark, "This photo can’t be opened") { wide, tall -> pictures.choose(photo, dark, wide, tall, false) }
    }
    // Android has asked already. At once, or it would pass for one that is to replace all of ours.
    val offered = rememberLauncherForActivityResult(StartActivityForResult()) {
        if (Muzei.hangs(context)) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            pictures.follow(forNight)
            choices.settle(false)
            choices.hides = .5f
        }
    }
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(motion.lookOpen) {
        if (motion.lookOpen) opened = true
        if (motion.lookOpen || !opened) return@LaunchedEffect
        painting?.cancel()
        visit.keeping?.join()
        pictures.drop()
        choices.settle(false)
        snapshotFlow { motion.look }.first { it < .01f }
        hanging.value = null
    }
    return remember(stage) {
        Fitting(
            choose = { wall, dark -> hang(dark, SORRY, wall.kind == Style.Subjects) { wide, tall -> pictures.choose(wall, dark, wide, tall, false) } },
            again = { past, dark -> hang(dark, SORRY, past.wall?.kind == Style.Subjects) { wide, tall -> pictures.choose(past, dark, wide, tall, false) } },
            own = {
                forNight = it
                visit.picking = true
                picked.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
            },
            follow = { dark, there ->
                forNight = dark
                when {
                    Muzei.hangs(context) -> hang(dark, "") { _, _ -> pictures.follow(dark, false) }
                    there -> runCatching { offered.launch(Muzei.offer(context)!!) }.onFailure { tell("Muzei can’t be opened") }
                    !context.go(Intent(Intent.ACTION_VIEW, Muzei.STORE.toUri())) -> tell("There is no app store here")
                }
            },
            keep = {
                val last = painting
                painting = null
                visit.keeping = context.cautley.work.launch(start = CoroutineStart.UNDISPATCHED) {
                    last?.join()
                    val kept = pictures.keep()
                    withContext(Dispatchers.Main) {
                        choices.settle(kept)
                        if (!kept) tell("This wallpaper can’t be saved")
                    }
                }
            },
        )
    }
}

private const val SORRY = "This wallpaper can’t be opened"
