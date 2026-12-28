package app.cautley

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.MediaStore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whichever browser is the usual one. */
const val USUAL = "usual"
const val CLAUDE = "com.anthropic.claude"
/** As many as there is room for beside the words. */
const val PLACES_TO_SEARCH = 3

/** Somewhere to take what was typed. Without an [app] it is the usual browser. */
class Elsewhere(val id: String, val name: String, val app: App?, private val ask: (String) -> Intent) {
    fun search(context: Context, words: String) {
        if (context.go(ask(words)) || app != null) return
        context.go(google(words))
    }

    /** In the middle of where it is drawn. */
    fun draw(scope: DrawScope, size: Float, palette: Palette) = scope.run {
        if (app == null) magnifier(center.x, center.y, size * .87f, palette.text) else app.list?.draw(this, center.x, center.y, size, palette) ?: Unit
    }
}

/** A shared text is the start of a chat, or of a search. */
private fun share(words: String) = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, words)
/** Whatever fits: a song, an album or an artist. */
private fun music(words: String) = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*").putExtra(SearchManager.QUERY, words)
/** With whichever search engine the browser is set to. */
private fun web(words: String) = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, words)
private fun google(words: String) = page("https://www.google.com/search?q=${Uri.encode(words)}")
private fun page(address: String) = Intent(Intent.ACTION_VIEW, address.toUri())

/** Looks for [words] in the usual browser. */
fun Context.browse(words: String) = go(web(words).setPackage(packageManager.resolveActivity(page("https://example.com"), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName)) || go(google(words))

/** How to ask the apps that are not browsers. */
private val ASKED: Map<String, (String) -> Intent> = mapOf(
    CLAUDE to ::share,
    "com.openai.chatgpt" to ::share,
    "com.google.android.apps.bard" to ::share,
    "ai.perplexity.app.android" to ::share,
    "ai.mistral.chat" to ::share,
    "com.deepseek.chat" to ::share,
    "org.wikipedia" to ::share,
    "com.spotify.music" to ::music,
    "md.obsidian" to { page("obsidian://search?query=${Uri.encode(it)}") },
    "com.google.android.youtube" to { Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY, it) },
    "com.google.android.apps.maps" to { page("geo:0,0?q=${Uri.encode(it)}") },
    "com.android.vending" to { page("market://search?q=${Uri.encode(it)}&c=apps") },
)

/** The usual browser, and those of [apps] that Android says would answer. */
fun Context.elsewhere(apps: List<App>): List<Elsewhere> {
    fun answers(intent: Intent) = packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL or PackageManager.MATCH_DEFAULT_ONLY)
        .filter { it.activityInfo.exported }.map { it.activityInfo.packageName }.toSet()
    val site = page("https://example.com")
    val searchers = answers(web("a"))
    val browsers = answers(site)
    val usual = packageManager.resolveActivity(site, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    return listOf(Elsewhere(USUAL, "Default browser", null) { web(it).setPackage(usual) }) +
        apps.filter { it.info.user == Process.myUserHandle() }.distinctBy(App::packageName).mapNotNull { app ->
            val name = app.packageName
            val ask = ASKED[name]?.takeIf { name in answers(it("a").setPackage(name)) }
                ?: (::web).takeIf { name in searchers }
                ?: (::google).takeIf { name in browsers }
                ?: return@mapNotNull null
            Elsewhere(name, app.name, app) { ask(it).setPackage(name) }
        }
}

@Composable
fun rememberElsewhere(apps: Apps): List<Elsewhere> {
    val context = LocalContext.current
    val found by produceState(emptyList<Elsewhere>(), apps.all, apps.hidden) {
        value = withContext(Dispatchers.Default) { context.elsewhere((apps.all + apps.hidden).sortedBy(App::key)) }
    }
    return found
}

/** Those the person has chosen, in that order. One that has gone from the phone is left out. */
fun List<Elsewhere>.chosen(choices: Choices) = choices.elsewhere.mapNotNull { id -> find { it.id == id } }
