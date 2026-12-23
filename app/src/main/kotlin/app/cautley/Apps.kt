package app.cautley

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.text.Collator
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

const val TOP = 4

class App(val info: LauncherActivityInfo, icon: ImageBitmap?) {
    /** Drawn in the background, so a name can show before its icon does. */
    var icon by mutableStateOf(icon)
    val name = info.label.toString()
    val key = plain(name)
    val initial = key.firstOrNull { it.isLetterOrDigit() }?.takeIf(Char::isLetter)?.uppercaseChar() ?: '#'
    val id: String = info.componentName.flattenToShortString() + info.user.hashCode()
}

class Apps(private val context: Context) {
    private val launcher = context.getSystemService(LauncherApps::class.java)
    private val prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    private val icons = ConcurrentHashMap<String, ImageBitmap>()

    var all by mutableStateOf(emptyList<App>())
        private set
    var top by mutableStateOf(emptyList<App>())
        private set
    var usageAllowed by mutableStateOf(true)
        private set

    fun watch(changed: () -> Unit): () -> Unit {
        val callback = object : LauncherApps.Callback() {
            override fun onPackageAdded(name: String, user: UserHandle) = changed()
            override fun onPackageRemoved(name: String, user: UserHandle) = changed()
            override fun onPackageChanged(name: String, user: UserHandle) = changed()
            override fun onPackagesAvailable(names: Array<String>, user: UserHandle, replacing: Boolean) = changed()
            override fun onPackagesUnavailable(names: Array<String>, user: UserHandle, replacing: Boolean) = changed()
        }
        launcher.registerCallback(callback)
        return { launcher.unregisterCallback(callback) }
    }

    suspend fun refresh() {
        val found = withContext(Dispatchers.Default) {
            val order = Collator.getInstance()
            launcher.profiles
                .flatMap { launcher.getActivityList(null, it) }
                .filter { it.componentName.packageName != context.packageName }
                .map { App(it, icons[it.version]) }
                .sortedWith { a, b -> order.compare(a.name, b.name) }
        }
        val ranked = withContext(Dispatchers.IO) { mostUsed(found) }
        val before = prefs.getString("top", null)?.split('\n').orEmpty()
        val slots = settle(before, ranked.map(App::id))
        prefs.edit { putString("top", slots.joinToString("\n")) }
        val chosen = slots.map { id -> ranked.first { it.id == id } }
        withContext(Dispatchers.Default) { chosen.forEach(::draw) }
        usageAllowed = allowed()
        all = found
        top = chosen
        withContext(Dispatchers.Default) { found.forEach { ensureActive(); draw(it) } }
    }

    fun open(app: App, from: Rect, options: Bundle?) =
        runCatching { launcher.startMainActivity(app.info.componentName, app.info.user, from, options) }

    fun details(app: App, from: Rect) =
        runCatching { launcher.startAppDetailsActivity(app.info.componentName, app.info.user, from, null) }

    private fun draw(app: App) {
        if (app.icon == null) app.icon = icons.getOrPut(app.info.version) { singleColour(app.info.getIcon(0)) }
    }

    /** The install path changes with every update, so an updated app gets a new icon. */
    private val LauncherActivityInfo.version get() = applicationInfo.sourceDir + name

    private fun allowed() = context.getSystemService(AppOpsManager::class.java)
        .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
        AppOpsManager.MODE_ALLOWED

    /** Everything used in the last fortnight, longest first, then sensible defaults to fill the row. */
    private fun mostUsed(apps: List<App>): List<App> {
        val now = System.currentTimeMillis()
        val used = context.getSystemService(UsageStatsManager::class.java)
            .queryAndAggregateUsageStats(now - TimeUnit.DAYS.toMillis(14), now)
            .mapValues { it.value.totalTimeInForeground }
        val mine = apps.filter { it.info.user == Process.myUserHandle() }.distinctBy { it.info.componentName.packageName }
        val byUse = mine
            .filter { (used[it.info.componentName.packageName] ?: 0) > 0 }
            .sortedByDescending { used[it.info.componentName.packageName] }
        val usual = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
        ).mapNotNull { intent ->
            val name = context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
            mine.find { it.info.componentName.packageName == name }
        }
        return (byUse + usual + mine).distinctBy(App::id)
    }
}

/** The new top four, keeping any app that is still in it where the thumb expects it. */
fun settle(before: List<String>, ranked: List<String>): List<String> {
    val top = ranked.take(TOP)
    val fresh = top.filterNot(before::contains).iterator()
    val kept = before.take(TOP).map { it.takeIf(top::contains) }
    return (kept + List(TOP - kept.size) { null }).mapNotNull { it ?: if (fresh.hasNext()) fresh.next() else null }
}

fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase().trim()

/** 0 for the best match, null for none: start of name, start of a word, initials, anywhere. */
fun match(key: String, query: String): Int? {
    val words = key.split(' ', '-', '.', '_').filter(String::isNotEmpty)
    return when {
        key.startsWith(query) -> 0
        words.any { it.startsWith(query) } -> 1
        words.joinToString("") { it.take(1) }.startsWith(query) -> 2
        query in key -> 3
        else -> null
    }
}

fun search(apps: List<App>, typed: String): List<App> {
    val query = plain(typed)
    if (query.isEmpty()) return apps
    return apps.mapNotNull { app -> match(app.key, query)?.let { it to app } }.sortedBy { it.first }.map { it.second }
}

private val MARKS = Regex("\\p{Mn}+")
