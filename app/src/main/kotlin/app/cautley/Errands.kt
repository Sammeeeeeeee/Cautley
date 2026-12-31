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

/** Something to be done next, in one tap: a chat, or whatever else an [app] offers. It has the [icon] of that app, unless it has one of its own. What only matters around a certain time says when that is [at]. */
class Errand(val id: String, val app: App?, val name: String, val icon: Icon? = null, val shortcut: ShortcutInfo? = null, val call: Call? = null, val intent: PendingIntent? = null, val link: Uri? = null, val code: Code? = null, val at: Long? = call?.at ?: code?.at)

/** What "never" goes by. The phone makes the same of every message with an address in it, whoever sent it. */
private val Errand.kind get() = if (intent != null) "|$name" else id

/** Somebody waits for an answer: they have written, or called. */
class Call(val key: String, val id: String, val owner: String, val name: String, val at: Long, val open: PendingIntent?, val offers: List<Notification.Action>, val answered: Boolean, val group: Boolean) {
    companion object {
        fun of(it: StatusBarNotification, rank: Ranking?): Call? = it.notification.run {
            if (flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT) != 0) return null
            val chat = rank?.conversationShortcutInfo
            if (chat == null && category != Notification.CATEGORY_MESSAGE && category != Notification.CATEGORY_MISSED_CALL) return null
            fun said(vararg names: String) = names.firstNotNullOfOrNull { extras.getCharSequence(it)?.trim()?.ifEmpty { null } }?.toString()
            // Whoever cannot be answered, such as a shop, does not wait for that.
            if (category != Notification.CATEGORY_MISSED_CALL && actions.orEmpty().none { !it.remoteInputs.isNullOrEmpty() }) return null
            val name = chat?.shortLabel?.trim()?.ifEmpty { null }?.toString()
                // The title of a missed call only says that it is one.
                ?: (if (category == Notification.CATEGORY_MISSED_CALL) said(Notification.EXTRA_TEXT, Notification.EXTRA_TITLE) else said(Notification.EXTRA_CONVERSATION_TITLE, Notification.EXTRA_TITLE)) ?: return null
            // A bare number is nobody that is known here.
            if (name.any(Char::isDigit) && name.none(Char::isLetter)) return null
            val owner = Notices.owner(it.packageName, it.user)
            // What the phone itself makes of the message, such as the way to an address in it.
            Call(it.key, "$owner|${chat?.id ?: name}", owner, name, `when`.takeIf { at -> at in 1..it.postTime } ?: it.postTime, contentIntent, rank?.smartActions.orEmpty().filter { !it.title.isNullOrBlank() && it.actionIntent != null },
                // Whoever writes back in the notification itself has the last word there.
                extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }?.lastOrNull()?.let { it.senderPerson == null } == true,
                extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION))
        }
    }
}

/** A number that has just come in, to be typed somewhere else. It is never written down. */
class Code(val key: String, val owner: String, val number: String, val at: Long) {
    companion object {
        // Not every Android knows what a word is in other scripts, so it is told.
        private val SAYS = Regex("(?<!\\p{L})(codes?|otp|pin|passcode|password|codice|código|codigo|kod|kode|koodi|kód|код|пароль|κωδικός)(?!\\p{L})|验证码|驗證碼|認証コード|認証番号|인증번호|인증 코드|رمز|קוד|कोड", RegexOption.IGNORE_CASE)
        private val NUMBER = Regex("(?<![\\p{L}\\d.,:/+£$€#*-])(?:[A-Z]{1,2}-)?(\\d{3}[ -]\\d{3}|\\d{4,8})(?![\\p{L}\\d%]|[.,:/-]\\d)")
        private val YEAR = Regex("(19|20)\\d\\d")

        fun of(it: StatusBarNotification): Code? = it.notification.run {
            if (flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT) != 0) return null
            val says = listOf(Notification.EXTRA_TITLE, if (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) != null) Notification.EXTRA_BIG_TEXT else Notification.EXTRA_TEXT).mapNotNull(extras::getCharSequence).joinToString("\n")
            Code(it.key, Notices.owner(it.packageName, it.user), find(says) ?: return null, it.postTime)
        }

        /** With two numbers nobody can be certain which it is, and a price or a year is none. */
        fun find(says: String) = if (SAYS !in says || '%' in says) null
            else NUMBER.findAll(says).map { it.groupValues[1].filter(Char::isDigit) }.toSet().singleOrNull()?.takeUnless(YEAR::matches)
    }
}

/** The odds of somebody new in a new app, and what it takes to stand above the dock. Much of what is said in a group needs no answer, so there it takes three in a row, or nearly always. */
const val STRANGER = .75f
const val LIKELY = .6f
const val LIKELIER = .85f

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
    /** What has been put away, and up to when. */
    private var shut = emptyMap<String, Long>()
    private val away = File(context.filesDir, "away")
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
        shut = emptyMap()
        away.delete()
    }

    /** Whoever has been put away comes back with something new, and anything else half a day later. */
    fun away(id: String, at: Long?) = shut[id]?.let { until -> (at ?: System.currentTimeMillis()) <= until } == true
    fun away(it: Errand) = away(it.id, it.at) || away(it.kind, it.at)

    suspend fun put(it: Errand, ever: Boolean) {
        shut += if (ever) it.kind to Long.MAX_VALUE else it.id to (it.at ?: (System.currentTimeMillis() + 43_200_000))
        keep()
    }

    suspend fun bring(it: Errand) {
        shut -= it.kind
        keep()
    }

    private suspend fun keep() {
        val all = shut
        withContext(disk) { runCatching { away.writeText(all.entries.joinToString("") { "${it.value}\t${Uri.encode(it.key)}\n" }) } }
    }

    /** Writes down what is new, and what Android has [seen] since. Whatever is of these [hidden] owners is forgotten. */
    suspend fun learn(hidden: Set<String>, seen: (Long) -> List<Moment>) = turn.withLock { withContext(NonCancellable) {
        val new = fresh
        val now = System.currentTimeMillis()
        val old = known
        if (old == null) shut += withContext(disk) { runCatching { away.readLines() }.getOrDefault(emptyList()).mapNotNull { line -> line.split('\t').takeIf { it.size == 2 }?.let { (until, id) -> until.toLongOrNull()?.let { Uri.decode(id) to it } } } }
        shut.filterKeys { it.substringBefore('|') !in hidden }.let {
            if (it.size == shut.size) return@let
            shut = it
            keep()
        }
        known = withContext(disk) {
            val before = old ?: all()
            val more = seen(maxOf(looked, file.lastModified()))
            Diary(before.did + new.did + more, before.came + new.came).kept { it.id.substringBefore('|') !in hidden && it.at <= now }.also { if (old == null || it.size != before.size || new.size + more.size > 0) write(it) }
        }
        looked = now
        fresh = Diary(fresh.did.drop(new.did.size), fresh.came.drop(new.came.size))
        if (!on) rest()
    } }

    /** How likely each is to be done next, with those who are still [waiting]. */
    suspend fun chances(waiting: Map<String, Long>): Map<String, Float> = withContext(Dispatchers.Default) {
        wits.now.chances(known?.did.orEmpty(), Moment("", System.currentTimeMillis()), waiting)
    }

    suspend fun odds() = withContext(Dispatchers.Default) { known?.odds().orEmpty() }

    suspend fun study() {
        val past = withContext(disk) { all() }
        wits.learn(past.did) { now -> past.came.filter { it.at < now.at && now.at - it.at < 3 * 86_400_000L }.associate { it.id to it.at } }
    }

    /** Everything that is written down. */
    fun all(): Diary {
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
     * How often each was the very next thing done, of the last ten times that they had waited a minute. It starts from how often that is so in the same app, and that from three times out of four, as in the Copenhagen data.
     * There, whoever waits and is at least [LIKELY] is the next one 80 times in 100, and 90 times if anything at all is done within the hour.
     */
    fun odds(): Map<String, Float> {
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
        fun List<Boolean>.from(odds: Float) = (count { it } + 4 * odds) / (size + 4)
        val apps = right.entries.groupBy({ it.key.substringBefore('|') }) { it.value }.mapValues { it.value.flatten().from(STRANGER) }
        return apps + right.mapValues { (id, all) -> all.takeLast(10).from(apps.getValue(id.substringBefore('|'))) }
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
