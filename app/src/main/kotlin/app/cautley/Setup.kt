package app.cautley

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Once, before the guide: everything Android does not allow yet. */
@Composable
fun Setup(apps: Apps, choices: Choices, pictures: Pictures, music: Music, visit: Visit, palette: Palette, shows: (Boolean) -> Unit) {
    if (remember { choices.asked }) return
    val context = LocalContext.current
    val grants = rememberGrants(apps, choices, pictures, music, visit.arrivals).all
    /** What was missing at first stays, with a tick. */
    var missed by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var tried by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val missing = grants.filter { !it.given }.map(Grant::name)
    val known = visit.isHome && pictures.ready && apps.all.isNotEmpty()
    LaunchedEffect(known, missing) {
        if (!known) return@LaunchedEffect
        missed = (missed + missing).distinct()
        if (missed.isEmpty()) choices.asked = true
    }
    val here = known && !choices.asked && missed.isNotEmpty()
    LaunchedEffect(here) { shows(here) }
    val teaches = remember { !choices.guided && context.canSwipe() }
    AnimatedVisibility(
        here,
        enter = slideInVertically(spring(.9f, 260f)) { it }, exit = slideOutVertically(spring(.9f, 260f)) { it },
    ) {
        BackHandler {}
        Column(
            Modifier.fillMaxSize().background(palette.ground).clickable(null, null) {}.semantics { paneTitle = "Permissions" }.statusBarsPadding().navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText("Permissions", Modifier.fillMaxWidth().padding(start = MARGIN.dp, end = MARGIN.dp, top = 30.dp, bottom = 20.dp).semantics { heading() }, Title.copy(color = palette.text))
            LazyColumn(Modifier.weight(1f).padding(horizontal = MARGIN.dp)) {
                items(grants.filter { it.name in missed }, key = { it.name }) { grant ->
                    Allowing(Grant(grant.name, grant.given, grant.guarded) { tried += grant.name; grant.ask() }, palette)
                    if (grant.guarded && !grant.given && grant.name in tried) BasicText(
                        "Blocked? In App info, tap ⋮, then “Allow restricted settings”",
                        Modifier.fillMaxWidth().clickable(null, null, role = Role.Button, onClick = context::details).padding(top = 4.dp, bottom = 16.dp),
                        Label.copy(color = palette.ink),
                    )
                }
            }
            // The same as what the guide says next.
            Box(Modifier.padding(24.dp).background(DARK, RoundedCornerShape(26.dp)).clickable(null, null, role = Role.Button) { choices.asked = true }.padding(horizontal = 28.dp, vertical = 14.dp)) {
                BasicText(if (teaches) "Start guide" else "Done", style = Body.copy(color = Color.White))
            }
        }
    }
}
