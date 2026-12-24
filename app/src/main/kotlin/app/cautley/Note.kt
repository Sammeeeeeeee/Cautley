package app.cautley

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min
import kotlin.math.roundToInt

/** A few words about what just happened. Until they have gone it can be taken back, and only then is it [done]. */
class Note(val what: String, val undo: (() -> Unit)? = null, private val done: () -> Unit = {}) {
    var over by mutableStateOf(false)
        private set

    fun finish() = end(done)
    fun takeBack() = end { undo?.invoke() }
    private fun end(how: () -> Unit) {
        if (over) return
        over = true
        how()
    }
}

/** Shows a [note] over the dock, or at the bottom of Settings, for as long as it takes to read. */
@Composable
fun Told(note: Note?, stage: Stage, palette: Palette) {
    val up = remember { Animatable(0f) }
    val patience = LocalAccessibilityManager.current
    LaunchedEffect(note) {
        if (note == null) return@LaunchedEffect
        try {
            up.animateTo(1f, spring(.62f, 500f))
            val time = if (note.undo == null) 2200L else 6000L
            withTimeoutOrNull(patience?.calculateRecommendedTimeoutMillis(time, containsText = true, containsControls = note.undo != null) ?: time) {
                snapshotFlow { note.over }.first { it }
            }
        } finally { note.finish() }
        up.animateTo(0f, spring(1f, 500f))
    }
    if (note == null) return
    val settings = stage.motion.settingsOpen
    Box(
        Modifier.fillMaxWidth().offset {
            val floor = if (settings) min(stage.size.height - stage.navigationBar, stage.keyboardTop) - 8 * stage.dp else stage.glass.top
            IntOffset(0, (floor - (if (note.undo == null) 58 else 66) * stage.dp).roundToInt())
        }.graphicsLayer {
            val t = up.value
            alpha = (t * 1.6f).coerceIn(0f, 1f)
            translationY = (1 - t) * 22 * stage.dp
            scaleX = .9f + .1f * t
            scaleY = scaleX
        },
        Alignment.Center,
    ) {
        Row(Modifier.background(Color(if (settings) 0xFF2B2B31 else 0xFF17171B), RoundedCornerShape(50)), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                note.what, Modifier.padding(start = 18.dp, end = if (note.undo == null) 18.dp else 4.dp, top = 11.dp, bottom = 11.dp).semantics { liveRegion = LiveRegionMode.Polite },
                Label.copy(color = Color.White),
            )
            if (note.undo != null && !note.over) BasicText(
                "Undo", Modifier.clickable(null, null, role = Role.Button, onClick = note::takeBack).padding(start = 12.dp, end = 20.dp, top = 15.dp, bottom = 15.dp),
                Label.copy(color = remember(palette) { palette(palette.ink, true).ink }, fontWeight = FontWeight.SemiBold),
            )
        }
    }
}
