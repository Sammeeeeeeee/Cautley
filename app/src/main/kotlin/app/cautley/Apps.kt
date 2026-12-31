package app.cautley

import android.app.ActivityOptions
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageInstaller
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.annotation.RequiresApi
import android.os.UserHandle
import android.provider.MediaStore
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.Collator
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.pow

const val TOP = 4

/** How long before something begins, and how long after it began or came in, it is likely to be done next. */
private const val SOON = 120_000L
private const val LATELY = 600_000L
/** For how long whoever has written or called may stand above the dock. */
private const val WAITING = 3_600_000L
/** How long the dock waits for Android to say what was used meanwhile. */
private const val PATIENCE = 150L
private const val ARCHIVE = "app.cautley.ARCHIVE"
/** What says which app is in front, and whether anybody looks. */
private val TELLING = setOf(
    UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.SCREEN_INTERACTIVE, UsageEvents.Event.SCREEN_NON_INTERACTIVE,
    UsageEvents.Event.KEYGUARD_SHOWN, UsageEvents.Event.KEYGUARD_HIDDEN, UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP,
)
/** Work comes, goes, is paused and is resumed. */
private val SHIFTS = listOf(Intent.ACTION_MANAGED_PROFILE_ADDED, Intent.ACTION_MANAGED_PROFILE_REMOVED, Intent.ACTION_MANAGED_PROFILE_AVAILABLE, Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE, Intent.ACTION_MANAGED_PROFILE_UNLOCKED)

class Shortcut(val info: ShortcutInfo, val icon: ImageBitmap?) {
    val name = info.shortLabel?.toString().orEmpty()
}

class App(val info: LauncherActivityInfo, val work: Boolean = false) {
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
    /** Its data and its icon are still here, but the app itself has to be downloaded again. */
    val archived = Build.VERSION.SDK_INT >= 35 && info.applicationInfo.isArchived
    /** When it was put on the phone, unless it came with it. */
    val installed = if (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0) info.firstInstallTime else null
    /** Focus mode or a time limit holds it back. Android says which when it is tapped. */
    var paused by mutableStateOf(false)
    val owner = Notices.owner(packageName, info.user)
    val waiting get() = Notices.waiting[owner] ?: 0
    /** How much of it is here, while a store updates it or brings it back. */
    val coming get() = Apps.coming[owner]
    /** The same in a word, for TalkBack. */
    val state get() = listOfNotNull("Work".takeIf { work }, if (coming != null) "Downloading" else if (paused) "Paused" else null).joinToString().ifEmpty { null }
}

class Apps(private val context: Context, private val choices: Choices) {
    private val launcher = context.getSystemService(LauncherApps::class.java)
    private val prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE)
    private val known = ConcurrentHashMap<String, App>()
    private val icons = Icons(context)
    private val opens = Opens(prefs)
    private val habits = Habits(context)
    /** The likeliest first, if that is wanted. */
    private var suggested = emptyList<String>()
    private val done = context.cautley.errands
    /** Whether the home screen has come back since the dock was last worked out, and when that was. */
    private var back = false
    private var arrived = 0L
    private val learning = Mutex()
    private val employer = Employer(context)
    /** Counted for every app that comes, goes or changes. The list is only made again after one of those. */
    private var changes = 0
    private var listed = -1
    private var profiles = emptyList<UserHandle>()
    private var time = emptyMap<String, Long>()
    private var timed = 0L

    /** Everything on the phone, by name and most used first. What is hidden is in no other list. */
    var named = emptyList<App>()
        private set
    private var ranked = emptyList<App>()
    var hidden by mutableStateOf(emptyList<App>())
        private set

    /** By name. */
    var all by mutableStateOf(emptyList<App>())
        private set
    /** By time spent in them on this phone. Work has a list of its own. */
    var used by mutableStateOf(emptyList<App>())
        private set
    /** By how often they are opened from here. */
    var opened by mutableStateOf(emptyList<App>())
        private set
    var work by mutableStateOf(emptyList<App>())
        private set
    var workPaused by mutableStateOf(false)
        private set
    /** The last few to be installed. */
    var fresh by mutableStateOf(emptyList<App>())
        private set
    var dock by mutableStateOf(emptyList<App>())
        private set
    /** What comes next in line for the dock. */
    var next by mutableStateOf(emptyList<App>())
        private set
    /** What is likely to be done next, the likeliest first. */
    var errands by mutableStateOf(emptyList<Errand>())
        private set
    /** The last call that was joined from here, by when it began. */
    private var joined by mutableStateOf<Long?>(null)
    /** How surely each gets the next answer when they wait. */
    private var odds by mutableStateOf(emptyMap<String, Float>())
    /** Every app that Android can lock, and whether it has. */
    var locks by mutableStateOf(emptyMap<String, Boolean>())
        private set
    /** Whether it is known which apps are locked now. Until then nothing they say is shown. */
    var sure by mutableStateOf(false)
    var usageAllowed by mutableStateOf(true)
        private set
    /** Muzei, if it is on the phone. */
    val muzei get() = (all + hidden).find { it.packageName == Muzei.APP && !it.work }
    /** The last one to be opened, until the home screen is back. */
    var latest: App? = null

    fun watch(load: () -> Unit): () -> Unit {
        fun changed() {
            changes++
            load()
        }
        val callback = object : LauncherApps.Callback() {
            override fun onPackageAdded(name: String, user: UserHandle) = changed()
            override fun onPackageChanged(name: String, user: UserHandle) = changed()
            override fun onPackageRemoved(name: String, user: UserHandle) = changed()
            override fun onPackagesAvailable(names: Array<String>, user: UserHandle, replacing: Boolean) = changed()
            override fun onPackagesUnavailable(names: Array<String>, user: UserHandle, replacing: Boolean) = changed()
            override fun onPackagesSuspended(names: Array<String>, user: UserHandle) = changed()
            override fun onPackagesUnsuspended(names: Array<String>, user: UserHandle) = changed()
        }
        // Android answers a request to archive with a question for the user.
        val question = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, 0) != PackageInstaller.STATUS_PENDING_USER_ACTION) return
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.let { context.go(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
        val shift = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = changed()
        }
        launcher.registerCallback(callback)
        context.registerReceiver(question, IntentFilter(ARCHIVE), Context.RECEIVER_NOT_EXPORTED)
        context.registerReceiver(shift, IntentFilter().apply { SHIFTS.forEach(::addAction) }, Context.RECEIVER_NOT_EXPORTED)
        return {
            launcher.unregisterCallback(callback)
            context.unregisterReceiver(question)
            context.unregisterReceiver(shift)
        }
    }

    /** Keeps up with what stores are bringing in. */
    suspend fun follow() {
        val over = HashSet<Int>()
        callbackFlow {
            val callback = object : PackageInstaller.SessionCallback() {
                override fun onCreated(id: Int) { trySend(Unit) }
                override fun onBadgingChanged(id: Int) {}
                override fun onActiveChanged(id: Int, active: Boolean) { trySend(Unit) }
                override fun onProgressChanged(id: Int, progress: Float) { trySend(Unit) }
                override fun onFinished(id: Int, success: Boolean) {
                    // Android says so a moment before it takes it off the list.
                    over += id
                    trySend(Unit)
                }
            }
            launcher.registerPackageInstallerSessionCallback(context.mainExecutor, callback)
            send(Unit)
            awaitClose {
                launcher.unregisterPackageInstallerSessionCallback(callback)
                coming = emptyMap()
            }
        }.flowOn(Dispatchers.IO).conflate().collect {
            coming = withContext(Dispatchers.IO) { launcher.allPackageInstallerSessions }
                .filter { it.isActive && it.sessionId !in over }
                .mapNotNull { session -> session.appPackageName?.let { Notices.owner(it, session.user) to session.progress } }.toMap()
            delay(if (Thrift.on) 2000 else 100)
        }
    }

    suspend fun refresh() {
        // A look can turn it off as well.
        if (habits.on && !choices.suggests) {
            habits.rest()
            guess()
        }
        if (habits.on) coroutineScope {
            val told = launch { learn() }
            // What was used last says the most about what comes next.
            withTimeoutOrNull(PATIENCE) { told.join() }
            again()
        }
        val seen = changes
        val (people, found) = withContext(Dispatchers.Default) {
            launcher.profiles.let { it to if (seen == listed && it == profiles) named else list(it) }
        }
        listed = seen
        profiles = people
        named = found
        val allowed = withContext(Dispatchers.IO) { allowed() }
        // An hour changes little about a fortnight, and Android has to add up every day of it.
        if (!allowed) time = emptyMap()
        else if (time.isEmpty() || SystemClock.elapsedRealtime() - timed > 3_600_000) {
            time = withContext(Dispatchers.IO) { time() }
            timed = SystemClock.elapsedRealtime()
        }
        ranked = found.sortedByDescending { if (it.info.user == Process.myUserHandle()) time[it.packageName] ?: 0 else 0 }
        // The dock starts as it was: with what the phone says is used most. From there, only openings count.
        opens.start(ranked.filter { !it.work && (time[it.packageName] ?: 0) > 0 }.distinctBy(App::packageName).take(8).map(App::id))
        usageAllowed = allowed
        val first = choices.suggests && !habits.on
        if (first) remember()
        workPaused = found.find(App::work)?.let { app -> withContext(Dispatchers.IO) { employer.isPaused(app.info.user) } } == true
        sort()
        draw()
        // What was missed meanwhile can wait, and counts from the next time the home screen comes.
        if (first) learn()
    }

    private fun list(people: List<UserHandle>): List<App> {
        val order = Collator.getInstance()
        val here = people
            .flatMap { launcher.getActivityList(null, it) }
            .filter { it.componentName.packageName != context.packageName }
            .associateBy { it.version }
        val working = people.filter(employer::has)
        val resting = people.filter(employer::isPaused)
        // The icons of apps that have gone, or have been updated since, go with them.
        known.keys.retainAll(here.keys)
        return here.map { (version, info) ->
            known.getOrPut(version) { App(info, info.user in working) }.apply { paused = info.user in resting || info.applicationInfo.flags and ApplicationInfo.FLAG_SUSPENDED != 0 }
        }.sortedWith { a, b -> order.compare(a.name, b.name) }
    }

    /** An app that offers other icons may go by another name after a change, and so may any after an update. If it is the only one of its package, it is still the same. */
    private fun recognise() {
        for (old in choices.hidden - named.map(App::id).toSet()) {
            fun App.whose() = "${info.user.hashCode()}"
            // Under the same name with another number at the end it was somebody else's.
            val new = named.filter { it.packageName == old.substringBefore('/') && old.endsWith(it.whose()) && old.removePrefix(it.info.componentName.flattenToShortString()).toIntOrNull() == null }
                .groupBy { it.whose() }.maxByOrNull { it.key.length }?.value?.singleOrNull() ?: continue
            choices.hidden = choices.hidden - old + new.id
        }
    }

    private suspend fun sort() {
        recognise()
        val (unseen, seen) = named.partition { it.id in choices.hidden }
        hidden = unseen
        all = seen
        val shown = ranked.filter { it.id !in choices.hidden }
        used = shown.filter { !it.work }
        fresh = shown.filter { it.installed != null }.sortedByDescending { it.installed }.take(8)
        opened = shown.sortedByDescending { opens.of(it.id) }
        work = opened.filter(App::work)
        if (suggested.isEmpty()) guess()
        arrange()
    }

    /** Work, and what is hidden or locked, is nobody's business: it is neither remembered nor suggested. */
    private fun fits(app: App) = !app.work && app.id !in choices.hidden && locks[app.id] != true

    private suspend fun remember() = learning.withLock {
        if (habits.on) return@withLock
        seeLocks()
        habits.wake()
        // It can be turned off meanwhile.
        if (!choices.suggests) habits.rest()
    }

    private suspend fun learn() {
        remember()
        learning.withLock {
            habits.forget(choices.hidden + named.filterNot(::fits).map(App::id))
            // To save the battery it is content with what was opened from here. Android remembers the rest for some days.
            val again = (!usageAllowed || !Thrift.on) && habits.learn { seen(max(it, choices.since), it > 0) }
            // What it had learnt before went with the mix, so it does not wait for the night.
            if (again) context.cautley.run { work.launch { hunch.learn(habits.all()) } }
        }
    }

    private suspend fun guess() {
        val ids = all.filter(::fits).map(App::id).toSet()
        suggested = habits.suggest(slots.toSet()).filter(ids::contains)
    }

    /** Whether the dock suggests apps. What it has learnt stays for the next time. */
    suspend fun suggest(on: Boolean) {
        choices.suggest(on)
        if (on) learn() else habits.rest()
        guess()
        arrange()
        draw()
    }

    suspend fun plan(on: Boolean) {
        choices.errands = on
        if (on) done.again()
        Notices.again()
        plan()
    }

    /** Works out what is likely to be done next. Where the apps in use offer something that has never been done from here, that comes last. */
    suspend fun plan() {
        if (!choices.errands || !sure) {
            if (!choices.errands) done.rest()
            errands = emptyList()
            odds = emptyMap()
            return
        }
        // It can be known who is there before that is sorted, and an app that is brought up to date is gone for a moment. Neither is a reason to forget.
        val mine = named.filter(::fits).groupBy(App::owner)
        done.learn(named.map(App::owner).toSet() - mine.keys, ::deeds)
        val calls = Notices.calls.filter { it.owner in mine }.sortedByDescending(Call::at).distinctBy(Call::id)
        val waiting = calls.associateBy(Call::id)
        val chances = done.chances(calls.associate { it.id to it.at }).entries.sortedByDescending { it.value }.map { it.key }.filterNot { id -> done.away(id, waiting[id]?.at) }.take(3 * TOP)
        val offers = withContext(Dispatchers.IO) {
            val known = (chances - waiting.keys).groupBy { it.substringBefore('|') }.flatMap { (owner, ids) -> mine[owner].orEmpty().take(1).flatMap { offered(it, ids.map { it.substringAfter('|') }) } }.associateBy(Errand::id)
            val more = if (known.size + calls.size >= 2 * TOP) emptyList() else (dock + next + used).distinctBy(App::id).filter(::fits).take(2 * TOP).mapNotNull { app -> offered(app).firstOrNull { it.id !in known && it.id !in waiting && !done.away(it) } }
            chances.mapNotNull { id -> known[id] ?: waiting[id]?.let { Errand(id, mine.getValue(it.owner).first(), it.name, call = it) } }.flatMap { listOf(it) + it.hints() } + more
        }
        val now = System.currentTimeMillis()
        val code = Notices.code?.takeIf { it.owner in mine && now - it.at < LATELY }?.let { Errand("code", mine.getValue(it.owner).first(), "Copy ${it.number}", code = it) }
        errands = listOfNotNull(context.meeting(now, choices), code).filterNot(done::away) + offers.distinctBy(Errand::id).filterNot(done::away).take(3 * TOP)
        odds = done.odds()
    }

    /** On its way out. It shrinks before the others close up. */
    var leaving by mutableStateOf<String?>(null)
        private set
    fun away(errand: Errand) = done.away(errand)

    /** Puts [errand] away until there is something new, or for good. */
    suspend fun dismiss(errand: Errand, ever: Boolean) {
        done.put(errand, ever)
        leaving = errand.id
        delay(260)
        errands = errands.filterNot(done::away)
        leaving = null
        plan()
    }

    suspend fun welcome(errand: Errand) {
        done.bring(errand)
        plan()
    }

    /** What the phone makes of a message, such as the way to an address in it. */
    private fun Errand.hints() = call?.offers.orEmpty().map { Errand("$id|${it.title}", app, "${it.title}", it.getIcon(), intent = it.actionIntent) }

    /** What is likely enough to stand above the dock: a call that begins, a code that has come in, and then whoever waits for an answer, unless they seldom get one. The latest first. */
    fun certain(now: Long) = errands.filter { it.at != null && now - it.at in -SOON..<(if (it.call == null) LATELY else WAITING) && it.at != joined && (it.call == null || (odds[it.id] ?: odds[it.call.owner] ?: STRANGER) >= if (it.call.group) LIKELIER else LIKELY) }
        .sortedWith(compareBy<Errand> { it.call != null }.thenByDescending(Errand::at))

    /** What [app] offers: these [ids], or else what it would show first itself. Only the home app may ask. */
    private fun offered(app: App, ids: List<String>? = null) = runCatching {
        val ask = LauncherApps.ShortcutQuery().setPackage(app.packageName)
        if (ids != null) ask.setShortcutIds(ids).setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED or LauncherApps.ShortcutQuery.FLAG_MATCH_CACHED)
        else ask.setActivity(app.info.componentName).setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
        launcher.getShortcuts(ask, app.info.user).orEmpty().filter { it.isEnabled && !it.shortLabel.isNullOrBlank() }.sortedWith(compareBy({ it.isDeclaredInManifest }, ShortcutInfo::getRank))
            .map { Errand("${app.owner}|${it.id}", app, "${it.shortLabel}", shortcut = it) }
    }.getOrDefault(emptyList())

    /** Everything apps offer to do, whatever the search makes of it. */
    suspend fun offers(): List<Errand> {
        val mine = all.filter(::fits).groupBy(App::owner)
        return withContext(Dispatchers.IO) {
            runCatching {
                val ask = LauncherApps.ShortcutQuery().setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_CACHED)
                launcher.getShortcuts(ask, Process.myUserHandle()).orEmpty().filter { it.isEnabled && !it.shortLabel.isNullOrBlank() }.sortedBy(ShortcutInfo::getRank).mapNotNull {
                    val app = mine[Notices.owner(it.`package`, it.userHandle)]?.first() ?: return@mapNotNull null
                    Errand("${app.owner}|${it.id}", app, "${it.shortLabel}", shortcut = it)
                }
            }.getOrDefault(emptyList())
        }
    }

    fun open(errand: Errand, from: Rect, options: Bundle?): Boolean {
        val open = when {
            errand.shortcut != null -> runCatching { launcher.startShortcut(errand.shortcut, from, options) }.isSuccess
            errand.call != null -> Notices.open(context, errand.call)
            // Whoever copies something stays here.
            errand.code != null -> return false.also { Notices.copy(context, errand.code) }
            errand.intent != null -> errand.intent.open(context)
            else -> context.go(Intent(Intent.ACTION_VIEW, errand.link)).also { joined = errand.at }
        }
        if (open && errand.app != null) count(errand.app, errand.id.takeIf { errand.intent == null })
        return open
    }

    /** The home screen is back. */
    fun arrive() {
        back = true
        arrived = SystemClock.uptimeMillis()
        habits.arrive()
    }

    /** Suggests again, once for each return. From then on nothing in the dock moves by itself. */
    private suspend fun again() {
        // After a second somebody may be about to touch it.
        if (!back || !habits.on || all.isEmpty() || SystemClock.uptimeMillis() - arrived >= 1000) return
        guess()
        arrange()
        back = false
    }

    /** Android has one of its own for when there is no other. */
    private fun homes() = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).filter { it.priority >= 0 }.map { it.activityInfo.packageName }.toSet()

    /** Which apps were in use [since] then, as far as Android remembers and may tell. Cautley may have been the home screen [before]. */
    private fun seen(since: Long, before: Boolean): List<Moment>? = if (!usageAllowed) null else runCatching {
        val homes = homes()
        val ids = named.filter { fits(it) && it.packageName !in homes }.associate { it.packageName to it.id }
        context.getSystemService(UsageStatsManager::class.java).queryEvents(since, System.currentTimeMillis()).moments(homes, ids, context.packageName, before, habits.left)
    }.getOrNull()

    private fun deeds(since: Long): List<Moment> = if (!usageAllowed) emptyList() else runCatching {
        context.getSystemService(UsageStatsManager::class.java).queryEvents(since, System.currentTimeMillis()).done()
    }.getOrDefault(emptyList())

    /** All that the dock and the pills go by, one thing a line, for whoever looks into how good they are. Whatever is hidden, locked, at work or gone is only another app, and people are numbers. */
    suspend fun report(): String {
        seeLocks()
        val mine = named.filter(::fits)
        val favourites = choices.favourites
        return withContext(Dispatchers.IO) {
            val homes = homes()
            val (ids, owners) = mine.map(App::id).toSet() to mine.map(App::owner).toSet()
            val names = mine.map(App::packageName).toSet() + homes
            val people = HashMap<String, Int>()
            fun app(id: String) = if (id in ids) id else "other"
            fun who(id: String) = id.substringBefore('|').let { if (it in owners) it else "other" } + "|" + people.getOrPut(id) { people.size }
            buildString {
                fun line(vararg of: Any) = of.joinTo(this, "\t", postfix = "\n")
                line("on", TimeZone.getDefault().id, "dock ${choices.suggests}", "since ${choices.since}", "pills ${choices.errands}", "usage $usageAllowed")
                line("homes", homes.joinToString(" "))
                line("favourites", favourites.joinToString(" ", transform = ::app))
                for (it in habits.all()) line("used", it.at, it.until, it.home, it.ahead, app(it.id))
                for ((at, id, place, dock) in habits.shown()) line("shown", at, app(id), place, dock.split(' ').joinToString(" ", transform = ::app))
                done.all().run {
                    for (it in did) line("did", it.at, it.until, it.ahead, who(it.id))
                    for (it in came) line("came", it.at, it.ahead, who(it.id))
                }
                if (usageAllowed) runCatching {
                    val all = context.getSystemService(UsageStatsManager::class.java).queryEvents(0, System.currentTimeMillis())
                    val event = UsageEvents.Event()
                    while (all.getNextEvent(event)) if (event.eventType in TELLING) line("event", event.timeStamp, event.eventType, if (event.packageName in names) event.packageName else "other")
                }
                // What was learnt here, which only goes with this version.
                for (it in listOf("hunch", "nudge")) File(context.filesDir, "$it.own").takeIf(File::exists)?.let { own -> line(it, Base64.encodeToString(own.readBytes(), Base64.NO_WRAP)) }
            }
        }
    }

    /** What the dock had last, even before a restart. */
    private val slots get() = prefs.getString("top", null)?.split('\n').orEmpty()

    /** Favourites first, then what is suggested, then whatever is opened most from here. Work only comes home as a favourite. Android is only asked for the usual ones if those are too few. */
    private fun arrange() {
        val favourites = choices.favourites.mapNotNull { id -> all.find { it.id == id } }
        fun may(app: App) = !habits.on || fits(app)
        val ranked = sequence {
            yieldAll(favourites)
            yieldAll(suggested.mapNotNull { id -> all.find { it.id == id } })
            yieldAll(opened.filter { !it.work && opens.of(it.id) > 0 && may(it) })
            yieldAll(usual().filter(::may))
            yieldAll(used.filter(::may))
        }.distinctBy(App::id).take(TOP).toList()
        val slots = settle(slots, ranked.map(App::id))
        prefs.edit { putString("top", slots.joinToString("\n")) }
        dock = slots.map { id -> ranked.first { it.id == id } }
        next = (suggested - slots.toSet()).take(2 * TOP).mapNotNull { id -> all.find { it.id == id } }
    }

    private val turn = Mutex()

    /** Draws whatever is not in its style yet, and [again] what is. */
    suspend fun draw(again: App? = null) = turn.withLock { withContext(Dispatchers.Default) {
        again?.styles = "" to ""
        val (home, list) = choices.homeIcons to choices.listIcons
        val chosen = choices.icons
        fun draw(app: App, docked: Boolean) {
            // Whoever has chosen another style since is waiting to draw it.
            if (choices.homeIcons != home || choices.listIcons != list) return
            if (docked && (app.home == null || app.styles.first != home)) {
                app.home = icons.art(app.info, home, chosen[app.id], app.work)
                app.styles = home to app.styles.second
            }
            if (app.list == null || app.styles.second != list) {
                app.list = icons.art(app.info, list, chosen[app.id], app.work)
                app.styles = app.styles.first to list
            }
        }
        // Whatever may be suggested next has to be there at once.
        (dock + suggested.take(3 * TOP).mapNotNull { id -> all.find { it.id == id } }).forEach { draw(it, true) }
        // Half the phone, so that the wallpaper and the home screen need not wait.
        val some = Dispatchers.Default.limitedParallelism((Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(2))
        (used + work + hidden).forEach { if (it.list == null || it.styles.second != list) launch(some) { draw(it, false) } }
    } }

    /** One app in any style, to choose between them. A pack shows its own icon. */
    suspend fun sample(app: App, style: String) = withContext(Dispatchers.Default) {
        if (style in STYLES) icons.art(app.info, style, work = app.work) else runCatching { icons.sample(style) }.getOrNull()
    }

    /** One app the way it would be drawn in any style, a pack's included. */
    suspend fun worn(app: App, style: String) = withContext(Dispatchers.Default) { icons.art(app.info, style, choices.icons[app.id], app.work) }

    /** Gives [app] another icon, or its own back. */
    suspend fun dress(app: App, icon: Chosen?) {
        choices.icons = if (icon == null) choices.icons - app.id else choices.icons + (app.id to icon)
        draw(app)
    }

    /** Every picture in every pack on the phone. */
    suspend fun pictures() = withContext(Dispatchers.IO) {
        Pack.installed(context).flatMap { name -> icons.pack(name)?.all.orEmpty().map { Chosen(name, it) } }
    }

    suspend fun picture(chosen: Chosen) = withContext(Dispatchers.IO) { icons.picture(chosen) }

    fun open(app: App, from: Rect, options: Bundle?) = runCatching {
        launcher.startMainActivity(app.info.componentName, app.info.user, from, options)
        count(app)
        latest = app
    }.isSuccess

    /** What an app offers to do straight away. Only the home app may ask. */
    suspend fun shortcuts(app: App): List<Shortcut> = withContext(Dispatchers.IO) {
        runCatching {
            val ask = LauncherApps.ShortcutQuery().setPackage(app.packageName).setActivity(app.info.componentName)
                .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
            launcher.getShortcuts(ask, app.info.user).orEmpty().filter(ShortcutInfo::isEnabled)
                .sortedWith(compareBy({ !it.isDeclaredInManifest }, ShortcutInfo::getRank)).take(4)
                .map { Shortcut(it, runCatching { launcher.getShortcutIconDrawable(it, 0)?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull()) }
        }.getOrDefault(emptyList())
    }

    fun open(app: App, shortcut: Shortcut, from: Rect, options: Bundle?) = runCatching {
        launcher.startShortcut(shortcut.info, from, options)
        count(app, "${app.owner}|${shortcut.info.id}")
    }.isSuccess

    /** One more time that [app] was opened, and for what [errand] if that is known. */
    private fun count(app: App, errand: String? = null) {
        opens.add(app.id)
        if (!fits(app)) return
        fun known(all: List<App>) = all.map { if (fits(it)) it.id else "other" }
        habits.add(app.id, known(dock), known(next))
        if (errand != null) done.did(errand)
    }

    fun mayRemove(app: App) = app.info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0

    suspend fun mayArchive(app: App) = Build.VERSION.SDK_INT >= 35 && app.info.user == Process.myUserHandle() && !app.archived &&
        withContext(Dispatchers.IO) { runCatching { context.packageManager.isAppArchivable(app.packageName) }.getOrDefault(false) }

    /** Frees its space, and keeps its data and its place here. */
    @RequiresApi(35)
    fun archive(app: App) = runCatching {
        val answer = PendingIntent.getBroadcast(
            context, 0, Intent(ARCHIVE).setPackage(context.packageName), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        context.packageManager.packageInstaller.requestArchive(app.packageName, answer.intentSender)
    }

    /** Whether Android asks who it is before it opens [app], or null if it cannot. It only tells the home app. */
    suspend fun locked(app: App): Boolean? {
        if (Build.VERSION.SDK_INT < 37 || Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.CINNAMON_BUN_2 || app.info.user != Process.myUserHandle()) return null
        return withContext(Dispatchers.IO) {
            runCatching { launcher.getApplicationInfo(app.packageName, 0, app.info.user).takeIf { it.isAppLockSupported }?.isAppLockEnabled }.getOrNull()
        }
    }

    suspend fun seeLocks() {
        locks = withContext(Dispatchers.IO) { named.mapNotNull { app -> locked(app)?.let { app.id to it } }.toMap() }
        sure = named.isNotEmpty()
    }

    /** Android asks for a fingerprint or the PIN first, and does the rest. */
    @RequiresApi(37)
    fun lock(app: App, on: Boolean) = runCatching {
        val options = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE)
        context.packageManager.getEnableAppLockIntentForPackage(app.packageName, on)?.send(options.toBundle())
    }

    /** Android says so once it is done. */
    fun pauseWork(on: Boolean) = named.find(App::work)?.let { employer.pause(it.info.user, on) }

    suspend fun hide(app: App, away: Boolean) {
        choices.hidden = if (away) choices.hidden + app.id else choices.hidden - app.id
        if (away) {
            choices.favourites -= app.id
            habits.forget(setOf(app.id))
        }
        sort()
        draw()
    }

    fun details(app: App, from: Rect) =
        runCatching { launcher.startAppDetailsActivity(app.info.componentName, app.info.user, from, null) }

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

    /** Dragged to a place in the dock, an app is there to stay. */
    fun place(app: App, slot: Int) {
        val slots = (dock - app).toMutableList().apply { add(slot.coerceAtMost(size), app) }
        prefs.edit { putString("top", slots.joinToString("\n", transform = App::id)) }
        if (app.id !in choices.favourites) choices.favourites += app.id
        arrange()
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
        all.find { it.packageName == name && !it.work }
    }

    companion object {
        /** How much is here of every app that a store is bringing in. */
        var coming by mutableStateOf(emptyMap<String, Float>())
            private set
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
