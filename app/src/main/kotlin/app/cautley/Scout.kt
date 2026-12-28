package app.cautley

import android.content.ClipboardManager
import android.content.ClipData
import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.provider.ContactsContract.Contacts
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Something the search finds that is no app, and what a tap on it does: go to it, do what an app offers, [copy] it, or search the web for these [words]. */
class Hit(
    val id: String, val name: String, val note: String? = null, val app: App? = null, val face: Icon? = null, val sign: DrawScope.(Color) -> Unit = {},
    val intent: Intent? = null, val errand: Errand? = null, val copy: String? = null, val words: String? = null,
)

/** Apps come first: nothing else shows before so few are left, and then no more of a kind than this. */
const val FEW = 3

/** Everything else that is on the phone to be found. */
class Scout(private val context: Context, private val apps: Apps) {
    private class Thing(val kind: Int, val answer: Hit) {
        val key = plain(answer.name)
        val words = words(answer.name)
    }
    private val reading = Mutex()
    private var things: List<Thing>? = null

    fun forget() { things = null }

    /** The first of each kind that begin like this. */
    suspend fun near(typed: String): List<Hit> {
        val all = reading.withLock { things ?: read().also { things = it } }
        return withContext(Dispatchers.Default) {
            val query = plain(typed)
            val sum = sum(typed)?.let { Hit("sum", number(it), sign = { same(it) }, copy = number(it, true)) }
            listOfNotNull(sum) + all.mapNotNull { thing -> sure(thing.key, thing.words, query)?.takeIf { it <= 1 }?.let { it to thing } }.sortedBy { it.first }
                .groupBy({ it.second.kind }, { it.second.answer }).toSortedMap().values.flatMap { it.take(FEW) }
        }
    }

    private suspend fun read(): List<Thing> {
        val offers = apps.offers().map { Hit("do|${it.id}", it.name, it.app?.name, it.app, errand = it) }
        return withContext(Dispatchers.IO) { listOf(people(), offers, plans()).flatMapIndexed { kind, some -> some.map { Thing(kind, it) } } }
    }

    private fun people(): List<Hit> = if (!context.may(Manifest.permission.READ_CONTACTS)) emptyList() else runCatching {
        context.contentResolver.query(
            Contacts.CONTENT_URI, arrayOf(Contacts._ID, Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY, Contacts.PHOTO_THUMBNAIL_URI),
            null, null, "${Contacts.STARRED} DESC, ${Contacts.SORT_KEY_PRIMARY}",
        )?.use { row ->
            buildList {
                while (row.moveToNext()) {
                    val name = row.getString(2)?.trim().orEmpty()
                    if (name.isEmpty()) continue
                    val card = Contacts.getLookupUri(row.getLong(0), row.getString(1))
                    add(Hit("who|$card", name, face = row.getString(3)?.let { Icon.createWithContentUri(it.toUri()) }, sign = { person(it) }, intent = Intent(Intent.ACTION_VIEW, card)))
                }
            }
        }
    }.getOrNull().orEmpty()

    /** What is planned for the year to come. Something that comes again only counts once. */
    private fun plans(): List<Hit> {
        val now = System.currentTimeMillis()
        return (context.planned(now) + Tasks.near(context, now, YEAR)).sortedBy(Next::by).distinctBy { it.title to it.task }.map {
            val how = DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL or if (it.at == null) 0 else DateUtils.FORMAT_SHOW_TIME
            Hit("plan|${it.task}|${it.title}", it.title, DateUtils.formatDateTime(context, it.at ?: it.by, how), sign = { colour -> scale(1.35f) { if (it.task) ticked(colour, 1f) else diary(colour, 1f) } }, intent = it.open)
        }
    }

    companion object {
        /** What others have typed after these words. Nobody is asked before there is nothing like it on the phone. */
        suspend fun web(typed: String): List<Hit> = withContext(Dispatchers.IO) {
            runCatching {
                val all = JSONArray(Forecast.ask("https://duckduckgo.com/ac/?type=list&q=${Uri.encode(typed)}")).getJSONArray(1)
                List(all.length(), all::getString).distinct().filter { plain(it) != plain(typed) }.take(FEW).map(::asks)
            }.getOrDefault(emptyList())
        }

        fun asks(words: String) = Hit("web|$words", words, sign = { magnifier(center.x, center.y, 24 * density, it) }, words = words)

        /** Numbers and addresses are nobody else's business. */
        fun worth(typed: String) = typed.length >= 3 && typed.any(Char::isLetter) && '@' !in typed
    }
}

/** What else was found. What is on the phone stands [first] if no app fits, and otherwise [last], as does the web. */
class Catch(val first: List<Hit>, val last: List<Hit>, val open: (Hit, Rect) -> Unit) {
    /** Opens whatever stands at the top, which may be this [app]. */
    fun go(app: App?, from: Rect, taps: Taps) {
        val it = first.firstOrNull() ?: if (app == null) last.firstOrNull() else null
        if (it != null) open(it, from) else if (app != null) taps.open(app, from)
    }
}

/** What there is besides apps for what is [typed], once no more of those than this [fits]. Only if none does, the web may be asked. */
@Composable
fun rememberCatch(apps: Apps, smart: Boolean, visit: Visit, typed: CharSequence, fits: Int, start: (Errand, Rect) -> Unit): Catch {
    val context = LocalContext.current
    val feel = LocalFeel.current
    val scout = remember { Scout(context, apps) }
    val words = typed.trim().toString()
    val begun = words.isNotEmpty()
    val on = smart && begun && fits <= FEW
    LaunchedEffect(begun) { scout.forget() }
    val found by produceState(emptyList<Hit>(), on, words, fits == 0) {
        val near = if (on) scout.near(words) else emptyList()
        if (!on || fits > 0 || near.isNotEmpty() || !Scout.worth(words)) {
            value = near
            return@produceState
        }
        // Whatever still fits stays until the web has answered.
        value = (listOf(Scout.asks(words)) + value.filter { it.words?.startsWith(words, true) == true }).distinctBy(Hit::id)
        delay(300)
        value = listOf(Scout.asks(words)) + Scout.web(words)
    }
    fun open(it: Hit, from: Rect) = when {
        it.errand != null -> start(it.errand, from)
        it.intent != null || it.words != null -> if (if (it.intent != null) context.go(it.intent) else context.browse(it.words!!)) visit.gone = true else Unit
        else -> {
            feel.press()
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, it.copy))
        }
    }
    val (web, near) = (if (on) found else emptyList()).partition { it.words != null }
    return if (fits == 0) Catch(near, web, ::open) else Catch(emptyList(), near, ::open)
}

@Composable
fun HitRow(it: Hit, palette: Palette, colour: Color, modifier: Modifier, stage: Stage, enabled: Boolean, open: (Hit, Rect) -> Unit) {
    val place = remember { Place() }
    val face = rememberSign(it.face, it.id)
    Row(
        modifier.fillMaxWidth().height(Dp(stage.row / stage.dp)).clickable(null, null, enabled, role = Role.Button) { open(it, place.bounds) }.padding(horizontal = MARGIN.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(ICON.dp).onGloballyPositioned { at -> place.at = at }) {
            val side = size.width
            if (it.app != null) it.app.list?.draw(this, center.x, center.y, side, palette)
            else if (face != null) clipPath(Path().apply { addOval(Rect(center, side * .46f)) }) { drawImage(face, dstOffset = IntOffset.Zero, dstSize = IntSize(side.toInt(), side.toInt())) }
            else it.sign(this, colour)
        }
        BasicText(it.name, Modifier.weight(1f).padding(start = GAP.dp), Body.copy(color = colour), overflow = TextOverflow.Ellipsis, maxLines = 1)
        if (it.note != null) BasicText(it.note, Modifier.padding(start = 12.dp), Label.copy(color = palette.quiet), overflow = TextOverflow.Ellipsis, maxLines = 1)
    }
}

private fun DrawScope.same(colour: Color) {
    for (y in listOf(-4, 4)) drawLine(colour, center + Offset(-8f, y.toFloat()) * density, center + Offset(8f, y.toFloat()) * density, 2.4f * density, StrokeCap.Round)
}

private fun DrawScope.person(colour: Color) {
    val pen = Stroke(2.2f * density, cap = StrokeCap.Round)
    drawCircle(colour, 4.6f * density, center + Offset(0f, -5f) * density, style = pen)
    drawArc(colour, 180f, 180f, false, center + Offset(-9f, 3f) * density, Size(18f, 14f) * density, style = pen)
}

/** Looking glass, in which something turns up. */
fun DrawScope.seeker(colour: Color, t: Float) {
    val size = 22 * density
    magnifier(center.x, center.y, size, colour)
    drawCircle(colour, size * .14f * t.coerceAtLeast(0f), center - Offset(size, size) * .09f)
}
