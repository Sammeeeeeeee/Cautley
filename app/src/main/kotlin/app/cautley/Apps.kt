package app.cautley

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.pow

const val TOP = 4

class App(val info: LauncherActivityInfo) {
    /** Drawn in the background, so a name can show before its icon does. */
    var home by mutableStateOf<Art?>(null)
    var list by mutableStateOf<Art?>(null)
    var styles = "" to ""
    val name = info.label.toString()
    val key = plain(name)
    val words = words(name)
    val initial = key.firstOrNull { it.isLetterOrDigit() }?.takeIf(Char::isLetter)?.uppercaseChar() ?: '#'
    val packageName: String get() = info.componentName.packageName
    val id: String = info.componentName.flattenToShortString() + info.user.hashCode()
}

class Apps(private val context: Context, private val choices: Choices) {
    private val launcher = context.getSystemService(LauncherApps::class.java)
    private val prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    private val known = ConcurrentHashMap<String, App>()
    private val icons = Icons(context)
    private val opens = Opens(prefs)

    /** By name. */
    var all by mutableStateOf(emptyList<App>())
        private set
    /** By time spent in them on this phone. */
    var used by mutableStateOf(emptyList<App>())
        private set
    /** By how often they are opened from here. */
    var opened by mutableStateOf(emptyList<App>())
        private set
    var dock by mutableStateOf(emptyList<App>())
        private set
    var usageAllowed by mutableStateOf(true)
        private set
    /** The last one to be opened, until the home screen is back. */
    var latest: App? = null

    fun watch(changed: () -> Unit): () -> Unit {
        val callback = object : LauncherApps.Callback() {
            override fun onPackageAdded(name: String, user: UserHandle) = changed()
            override fun onPackageChanged(name: String, user: UserHandle) = changed()
            override fun onPackageRemoved(name: String, user: UserHandle) = changed()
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
                .map { info -> known.getOrPut(info.version) { App(info) } }
                .sortedWith { a, b -> order.compare(a.name, b.name) }
        }
        val time = withContext(Dispatchers.IO) { time() }
        val ranked = found.sortedByDescending { if (it.info.user == Process.myUserHandle()) time[it.packageName] ?: 0 else 0 }
        // The dock starts as it was: with what the phone says is used most. From there, only openings count.
        opens.start(ranked.filter { (time[it.packageName] ?: 0) > 0 }.distinctBy(App::packageName).take(8).map(App::id))
        usageAllowed = allowed()
        all = found
        used = ranked
        opened = ranked.sortedByDescending { opens.of(it.id) }
        arrange()
        draw()
    }

    /** Favourites first, then whatever is opened most from here. */
    private fun arrange() {
        val favourites = choices.favourites.mapNotNull { id -> all.find { it.id == id } }
        val often = opened.filter { opens.of(it.id) > 0 }
        val ranked = (favourites + often + usual() + used).distinctBy(App::id)
        val slots = settle(prefs.getString("top", null)?.split('\n').orEmpty(), ranked.map(App::id))
        prefs.edit { putString("top", slots.joinToString("\n")) }
        dock = slots.map { id -> ranked.first { it.id == id } }
    }

    suspend fun draw() = withContext(Dispatchers.Default) {
        val (home, list) = choices.homeIcons to choices.listIcons
        fun draw(app: App, docked: Boolean) {
            if (docked && (app.home == null || app.styles.first != home)) {
                app.home = icons.art(app.info, home)
                app.styles = home to app.styles.second
            }
            if (app.list == null || app.styles.second != list) {
                app.list = icons.art(app.info, list)
                app.styles = app.styles.first to list
            }
        }
        dock.forEach { draw(it, true) }
        // Half the phone, so that the wallpaper and the home screen need not wait.
        val some = Dispatchers.Default.limitedParallelism((Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(2))
        used.forEach { launch(some) { draw(it, false) } }
    }

    /** One app in any style, to choose between them. A pack shows its own icon. */
    suspend fun sample(app: App, style: String) = withContext(Dispatchers.Default) {
        if (style in STYLES) icons.art(app.info, style) else runCatching { icons.pack(style) }.getOrNull()
    }

    fun open(app: App, from: Rect, options: Bundle?) = runCatching {
        launcher.startMainActivity(app.info.componentName, app.info.user, from, options)
        opens.add(app.id)
        latest = app
    }.isSuccess

    fun details(app: App, from: Rect) =
        runCatching { launcher.startAppDetailsActivity(app.info.componentName, app.info.user, from, null) }

    fun isFavourite(app: App) = app.id in choices.favourites

    /** With the dock full of favourites, a new one has to take the place of [instead]. */
    suspend fun favourite(app: App, instead: App? = null) {
        val now = choices.favourites
        choices.favourites = if (app.id in now) now - app.id else now - setOfNotNull(instead?.id) + app.id
        if (instead != null || app.id !in now) prefs.edit {
            val slots = dock.map(App::id).toMutableList()
            val at = slots.indexOf(instead?.id ?: slots.lastOrNull { it !in now })
            if (app.id !in slots && at >= 0) slots[at] = app.id
            putString("top", slots.joinToString("\n"))
        }
        arrange()
        draw()
    }

    val full get() = choices.favourites.count { id -> all.any { it.id == id } } >= TOP

    /** The install path changes with every update, so an updated app gets a new icon. */
    private val LauncherActivityInfo.version get() = applicationInfo.sourceDir + componentName.className + user.hashCode() + label

    private fun allowed() = context.getSystemService(AppOpsManager::class.java)
        .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
        AppOpsManager.MODE_ALLOWED

    /** Time spent in every app over the last fortnight. */
    private fun time(): Map<String, Long> {
        val now = System.currentTimeMillis()
        return context.getSystemService(UsageStatsManager::class.java)
            .queryAndAggregateUsageStats(now - TimeUnit.DAYS.toMillis(14), now)
            .mapValues { it.value.totalTimeInForeground }
    }

    private fun usual() = listOf(
        Intent(Intent.ACTION_DIAL),
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
        Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
    ).mapNotNull { intent ->
        val name = context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
        all.find { it.packageName == name }
    }
}

/** How often each app is opened from here. An opening counts for half after a fortnight. */
private class Opens(private val prefs: SharedPreferences) {
    private val counts = HashMap<String, Pair<Float, Long>>()

    init {
        prefs.getString("opens", null)?.lines()?.forEach { line ->
            val (id, count, at) = line.split('\t').takeIf { it.size == 3 } ?: return@forEach
            counts[id] = (count.toFloatOrNull() ?: 0f) to (at.toLongOrNull() ?: 0)
        }
    }

    fun of(id: String): Float {
        val (count, at) = counts[id] ?: return 0f
        return count * .5f.pow((System.currentTimeMillis() - at).coerceAtLeast(0) / 1_209_600_000f)
    }

    fun add(id: String, count: Float = 1f) {
        counts[id] = of(id) + count to System.currentTimeMillis()
        prefs.edit { putString("opens", counts.entries.joinToString("\n") { (id, it) -> "$id\t${it.first}\t${it.second}" }) }
    }

    fun start(ids: List<String>) {
        if (counts.isEmpty()) ids.forEachIndexed { i, id -> add(id, 4f - i * .4f) }
    }
}

/** The new dock, keeping any app that is still in it where the thumb expects it. */
fun settle(before: List<String>, ranked: List<String>): List<String> {
    val top = ranked.take(TOP)
    val fresh = top.filterNot(before::contains).iterator()
    val kept = before.take(TOP).map { it.takeIf(top::contains) }
    return (kept + List(TOP - kept.size) { null }).mapNotNull { it ?: if (fresh.hasNext()) fresh.next() else null }
}
