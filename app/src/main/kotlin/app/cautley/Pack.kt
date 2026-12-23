package app.cautley

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.util.Xml
import org.xmlpull.v1.XmlPullParser

/** An icon pack: an app with a list of which of its pictures belongs to which app. */
class Pack(context: Context, val name: String) {
    private val from = context.packageManager.getResourcesForApplication(name)
    private val pictures by lazy {
        HashMap<String, String>().apply {
            runCatching {
                read("appfilter") { list, picture ->
                    val app = list.getAttributeValue(null, "component") ?: return@read
                    val component = ComponentName.unflattenFromString(app.substringAfter('{').substringBefore('}')) ?: return@read
                    putIfAbsent(component.flattenToString(), picture)
                }
            }
        }
    }

    /** Every picture in it, by name. The list by app is ten times as long, so it only stands in for a missing one. */
    val all by lazy {
        val names = LinkedHashSet<String>()
        runCatching { read("drawable") { _, picture -> names += picture } }
        names.ifEmpty { pictures.values.toSet() }.toList()
    }

    private fun read(file: String, item: (XmlPullParser, String) -> Unit) {
        fun all(list: XmlPullParser) {
            while (list.next() != XmlPullParser.END_DOCUMENT) if (list.eventType == XmlPullParser.START_TAG && list.name == "item")
                list.getAttributeValue(null, "drawable")?.let { item(list, it) }
        }
        val listed = from.getIdentifier(file, "xml", name)
        if (listed != 0) from.getXml(listed).use(::all)
        else from.assets.open("$file.xml").use { all(Xml.newPullParser().apply { setInput(it, null) }) }
    }

    fun icon(app: ComponentName): Drawable? = pictures[app.flattenToString()]?.let(::picture)

    fun picture(called: String): Drawable? {
        val id = from.getIdentifier(called, "drawable", name)
        return if (id == 0) null else runCatching { from.getDrawable(id, null) }.getOrNull()
    }

    companion object {
        fun label(context: Context, name: String) = runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(name, 0)).toString() } }.getOrDefault(name)

        fun installed(context: Context) = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme")
            .flatMap { context.packageManager.queryIntentActivities(Intent(it), 0) }
            .map { it.activityInfo.packageName }
            .distinct()
    }
}
