package app.cautley

import android.content.Context
import android.icu.util.TimeZone
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** A town and the time it keeps. */
data class Abroad(val name: String, val zone: ZoneId) {
    /** Without what it is part of. */
    val town get() = name.substringBefore(',')
    override fun toString() = "$name\t$zone"

    /** Whether it is another time there than here. */
    fun differs(now: Long) = Instant.ofEpochMilli(now).let { zone.rules.getOffset(it) != ZoneId.systemDefault().rules.getOffset(it) }

    companion object {
        /** Nothing if this phone does not know the [zone], or it would show the time in Greenwich. */
        fun of(name: String, zone: String) = runCatching { Abroad(name, ZoneId.of(zone)) }.getOrNull()
        fun of(said: String) = said.split('\t').takeIf { it.size == 2 }?.let { (name, zone) -> of(name, zone) }
    }
}

/** The cities that time zones are named after, each with its country. */
private fun Context.cities() = resources.openRawResource(R.raw.places).bufferedReader().useLines { all ->
    all.map { it.substringBefore(' ') }.mapNotNull { zone ->
        val country = runCatching { Locale.Builder().setRegion(TimeZone.getRegion(zone)).build().displayCountry }.getOrDefault("")
        Abroad.of(listOf(called(zone), country).filter(String::isNotEmpty).distinct().joinToString(), zone)
    }.toList()
}

/** Towns called [typed], or null if there is no way to know: first those that the phone knows, then more from the internet, unless one of the first is just that. */
private fun Context.abroad(typed: String): Flow<List<Abroad>?> = flow {
    val name = typed.trim()
    val own = cities().filter { " ${it.name}".contains(" $name", true) }.sortedByDescending { it.name.startsWith(name, true) }.take(5)
    if (own.isNotEmpty()) emit(own)
    if (own.any { it.town.equals(name, true) }) return@flow
    val more = cautley.forecast.abroad(name)
    emit(if (more == null) own.ifEmpty { null } else (own + more).distinctBy { it.town to it.zone })
}.flowOn(Dispatchers.IO)

/** The town whose time stands with the clock. */
@Composable
fun WorldRoom(choices: Choices, palette: Palette, back: () -> Unit) = Hall("World time", palette, back) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(ending())) {
        Named(choices.world?.name.orEmpty(), palette, context::abroad, Abroad::name, { choices.world = it }, { choices.world = null })
    }
}
