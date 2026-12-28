package app.cautley

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.content.Context
import android.content.pm.ShortcutInfo
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Parcelable
import android.os.Process
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Something to be done next, in one tap: a chat, or whatever else an [app] offers. It has the [icon] of that app, unless it has one of its own. */
class Errand(val id: String, val app: App?, val name: String, val icon: Icon? = null, val shortcut: ShortcutInfo? = null, val call: Call? = null, val intent: PendingIntent? = null, val link: Uri? = null)

/** Somebody waits for an answer: they have written, or called. */
class Call(val key: String, val id: String, val owner: String, val name: String, val at: Long, val open: PendingIntent?, val offers: List<Notification.Action>, val answered: Boolean) {
    companion object {
        fun of(it: StatusBarNotification, rank: Ranking?): Call? = it.notification.run {
            if (flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT) != 0) return null
            val chat = rank?.conversationShortcutInfo
            if (chat == null && category != Notification.CATEGORY_MESSAGE && category != Notification.CATEGORY_MISSED_CALL) return null
            fun said(vararg names: String) = names.firstNotNullOfOrNull { extras.getCharSequence(it)?.trim()?.ifEmpty { null } }?.toString()
            val name = chat?.shortLabel?.trim()?.ifEmpty { null }?.toString()
                // The title of a missed call only says that it is one.
                ?: (if (category == Notification.CATEGORY_MISSED_CALL) said(Notification.EXTRA_TEXT, Notification.EXTRA_TITLE) else said(Notification.EXTRA_CONVERSATION_TITLE, Notification.EXTRA_TITLE)) ?: return null
            val owner = Notices.owner(it.packageName, it.user)
            // What the phone itself makes of the message, such as the way to an address in it.
            Call(it.key, "$owner|${chat?.id ?: name}", owner, name, `when`.takeIf { at -> at in 1..it.postTime } ?: it.postTime, contentIntent, rank?.smartActions.orEmpty().filter { !it.title.isNullOrBlank() && it.actionIntent != null },
                // Whoever writes back in the notification itself has the last word there.
                extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }?.lastOrNull()?.let { it.senderPerson == null } == true)
        }
    }
}

/** What was done lately, and who asked for an answer when. It is none of the dock's business, nor the other way round. */
class Errands(private val context: Context) {
    private val file = File(context.filesDir, "errands")
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val wits = Wits(context, R.raw.nudge, "nudge")
    private val turn = Mutex()
    private var known: Diary? = null
    /** What has happened since that was written down. */
    private var fresh = Diary()
    private var looked = 0L
    private val on get() = context.cautley.choices.errands

    fun did(id: String, at: Long = System.currentTimeMillis()) {
        if (on) fresh = Diary(fresh.did + Moment(id, at, at + 30_000), fresh.came)
    }

    fun came(id: String, at: Long) {
        if (on) fresh = Diary(fresh.did, fresh.came + Moment(id, at))
    }

    fun rest() {
        known = null
        fresh = Diary()
    }

    /** Wanted again: whatever was done meanwhile is left out. */
    fun again() {
        looked = System.currentTimeMillis()
        file.setLastModified(looked)
    }

    /** Writes down what is new, and what Android has [seen] since. Whatever is not of these [owners] is forgotten. */
    suspend fun learn(owners: Set<String>, seen: (Long) -> List<Moment>) = turn.withLock { withContext(NonCancellable) {
        val new = fresh
        val now = System.currentTimeMillis()
        val old = known
        known = withContext(disk) {
            val before = old ?: read()
            val more = seen(maxOf(looked, file.lastModified()))
            Diary(before.did + new.did + more, before.came + new.came).kept { it.id.substringBefore('|') in owners && it.at <= now }.also { if (old == null || it.size != before.size || new.size + more.size > 0) write(it) }
        }
        looked = now
        fresh = Diary(fresh.did.drop(new.did.size), fresh.came.drop(new.came.size))
        if (!on) rest()
    } }

    /** How likely each is to be done next, with those who are still [waiting]. */
    suspend fun chances(waiting: Map<String, Long>): Map<String, Float> = withContext(Dispatchers.Default) {
        wits.now.chances(known?.did.orEmpty(), Moment("", System.currentTimeMillis()), waiting)
    }

    suspend fun proven() = withContext(Dispatchers.Default) { known?.proven().orEmpty() }

    suspend fun study() {
        val past = withContext(disk) { read() }
        wits.learn(past.did) { now -> past.came.filter { it.at < now.at && now.at - it.at < 3 * 86_400_000L }.associate { it.id to it.at } }
    }

    private fun read(): Diary {
        val all = runCatching { file.readLines() }.getOrDefault(emptyList()).mapNotNull { line ->
            val (what, at, until, ahead, id) = line.split('\t').takeIf { it.size == 5 } ?: return@mapNotNull null
            what to Moment(Uri.decode(id), at.toLongOrNull() ?: return@mapNotNull null, until.toLongOrNull() ?: return@mapNotNull null, true, ahead.toIntOrNull() ?: return@mapNotNull null)
        }.groupBy({ it.first }) { it.second }
        return Diary(all[DID].orEmpty(), all[CAME].orEmpty())
    }

    private fun write(all: Diary) {
        fun lines(what: String, some: List<Moment>) = some.joinToString("") { "$what\t${it.at}\t${it.until}\t${it.ahead}\t${Uri.encode(it.id)}\n" }
        val new = File(file.path + ".new")
        runCatching {
            new.writeText(lines(DID, all.did) + lines(CAME, all.came))
            new.renameTo(file)
        }
    }

    private companion object {
        const val DID = "did"
        const val CAME = "came"
    }
}

/** The oldest first. */
class Diary(val did: List<Moment> = emptyList(), val came: List<Moment> = emptyList()) {
    val size get() = did.size + came.size

    /** Only what is [wanted], and each thing once: Cautley, the notification and the app itself may all have told of it. As long as a chat goes on, it is one. */
    fun kept(wanted: (Moment) -> Boolean): Diary {
        val once = ArrayList<Moment>()
        for (it in did.filter(wanted).sortedBy(Moment::at)) {
            val last = once.lastOrNull()
            if (last?.id == it.id && it.at - last.until < 300_000) once[once.lastIndex] = Moment(it.id, last.at, maxOf(last.until, it.until), true, last.ahead)
            else once += it
        }
        return Diary(once.takeLast(MANY), came.filter(wanted).distinctBy { it.id to it.at }.sortedBy(Moment::at).takeLast(MANY))
    }

    /**
     * Who may stand above the dock while they wait: those who were the very next thing at least nine of the last ten times that they had waited a minute.
     * In the Copenhagen data that is right 95 times in 100, where the net at its surest is only right 80 times.
     */
    fun proven(): Set<String> {
        val right = HashMap<String, MutableList<Boolean>>()
        val counted = HashSet<String>()
        var next = 0
        for (it in came) {
            // Once something else has been done, all may ask again.
            while (next < did.size && did[next].at < it.at) {
                next++
                counted.clear()
            }
            var answer = next
            while (answer < did.size && did[answer].at < it.at + 60_000) answer++
            if (answer == did.size) break
            if (answer > next && did[answer - 1].id == it.id || !counted.add(it.id)) continue
            right.getOrPut(it.id) { ArrayList() } += did[answer].id == it.id
        }
        return right.filterValues { it.size >= 10 && it.takeLast(10).count { it } >= 9 }.keys
    }

    private companion object {
        const val MANY = 2000
    }
}

/** What apps say was used in them while they were in front, such as a chat. They say so as well when something only came in. */
fun UsageEvents.done(): List<Moment> = buildList {
    val event = UsageEvents.Event()
    var front = ""
    while (getNextEvent(event)) when (event.eventType) {
        UsageEvents.Event.ACTIVITY_RESUMED -> front = event.packageName
        UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> front = ""
        UsageEvents.Event.SHORTCUT_INVOCATION -> if (event.packageName == front) event.shortcutId?.let {
            add(Moment("${Notices.owner(front, Process.myUserHandle())}|$it", event.timeStamp, event.timeStamp + 30_000))
        }
    }
}

/** Android only lets what is in view open something else, and wants to be told that it may. */
fun PendingIntent.open(context: Context) = runCatching {
    val options = ActivityOptions.makeBasic()
    if (Build.VERSION.SDK_INT >= 36) options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE)
    else if (Build.VERSION.SDK_INT >= 34) @Suppress("DEPRECATION") options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
    send(context, 0, null, null, null, null, options.toBundle())
}.isSuccess
