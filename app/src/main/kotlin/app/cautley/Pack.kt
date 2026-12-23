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
    private val pictures = HashMap<String, String>()

    init {
        val listed = from.getIdentifier("appfilter", "xml", name)
        if (listed != 0) from.getXml(listed).use(::read)
        else from.assets.open("appfilter.xml").use { read(Xml.newPullParser().apply { setInput(it, null) }) }
    }

    private fun read(list: XmlPullParser) {
        while (list.next() != XmlPullParser.END_DOCUMENT) {
            if (list.eventType != XmlPullParser.START_TAG || list.name != "item") continue
            val app = list.getAttributeValue(null, "component") ?: continue
            val picture = list.getAttributeValue(null, "drawable") ?: continue
            val component = ComponentName.unflattenFromString(app.substringAfter('{').substringBefore('}')) ?: continue
            pictures.putIfAbsent(component.flattenToString(), picture)
        }
    }

    fun icon(app: ComponentName): Drawable? {
        val id = from.getIdentifier(pictures[app.flattenToString()] ?: return null, "drawable", name)
        return if (id == 0) null else runCatching { from.getDrawable(id, null) }.getOrNull()
    }

    companion object {
        fun installed(context: Context) = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme")
            .flatMap { context.packageManager.queryIntentActivities(Intent(it), 0) }
            .map { it.activityInfo.packageName }
            .distinct()
    }
}
