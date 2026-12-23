package app.cautley

import android.app.Activity
import android.content.Context
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.os.Bundle
import android.util.SizeF
import android.util.SparseIntArray
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.children
import androidx.core.view.isVisible

/** Other apps' widgets, in the order they sit in the stack. */
class Widgets(private val activity: ComponentActivity, private val choices: Choices) {
    private val host = object : AppWidgetHost(activity.applicationContext, 1) {
        override fun onCreateView(context: Context, id: Int, info: AppWidgetProviderInfo?) = Bare(context)
    }
    private val manager = AppWidgetManager.getInstance(activity)
    private var adding = 0

    private val allow = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) setUp() else drop()
    }

    fun start() = runCatching { host.startListening() }
    fun stop() = runCatching { host.stopListening() }

    fun info(id: Int): AppWidgetProviderInfo? = manager.getAppWidgetInfo(id)
    fun label(info: AppWidgetProviderInfo): String = info.loadLabel(activity.packageManager)

    fun available() = manager.installedProviders
        .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }

    fun tall(id: Int) = choices.widgets[id] ?: 0

    /** In Cautley's colours and straight on the glass, if the widget allows it. */
    fun view(id: Int, width: Float, palette: Palette): View {
        val info = info(id) ?: return View(activity)
        val night = activity.resources.configuration.isNightModeActive
        return (host.createView(activity, id, info) as Bare).apply {
            setPadding(0, 0, 0, 0)
            setColorResources(colours(palette))
            setOnLightBackground(!palette.dark)
            light = if (palette.dark == night) !palette.dark else null
            settle()
            updateAppWidgetSize(Bundle(), listOf(SizeF(width, tall(id).toFloat())))
        }
    }

    /** The names Android gives the colours it takes from the wallpaper, filled from ours instead. */
    private fun colours(palette: Palette) = SparseIntArray().apply {
        val ink = Lab(palette.ink.toArgb())
        val strong = if (ink.chroma < .03f) 0f else 1f
        val families = listOf("accent1" to .2f, "accent2" to .05f, "accent3" to .09f, "neutral1" to .008f, "neutral2" to .016f)
        for ((family, chroma) in families) for (step in listOf(0, 10, 50) + (100..1000 step 100)) {
            val name = activity.resources.getIdentifier("system_${family}_$step", "color", "android")
            val light = (100 - step / 10f + 16) / 116
            if (name != 0) put(name, if (step == 0) -1 else vivid(light, ink.hue + if (family == "accent3") 50 else 0, chroma * strong).toArgb())
        }
    }

    fun add(info: AppWidgetProviderInfo) {
        adding = host.allocateAppWidgetId()
        if (manager.bindAppWidgetIdIfAllowed(adding, info.profile, info.provider, null)) return setUp()
        val ask = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, adding)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
        if (runCatching { allow.launch(ask) }.isFailure) drop()
    }

    private fun setUp() {
        val info = info(adding) ?: return drop()
        val optional = info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info.configure == null || optional) return keep()
        if (runCatching { host.startAppWidgetConfigureActivityForResult(activity, adding, 0, SET_UP, null) }.isFailure) keep()
    }

    fun result(request: Int, result: Int) {
        if (request == SET_UP) if (result == Activity.RESULT_OK) keep() else drop()
    }

    private fun keep() {
        val wants = (info(adding)?.minHeight ?: 0) / activity.resources.displayMetrics.density
        choices.widgets += adding to (SIZES.firstOrNull { it >= wants - 8 } ?: SIZES.last())
        adding = 0
    }

    private fun drop() {
        host.deleteAppWidgetId(adding)
        adding = 0
    }

    fun remove(id: Int) {
        host.deleteAppWidgetId(id)
        choices.widgets -= id
    }

    fun resize(id: Int, tall: Int) {
        choices.widgets += id to tall
    }

    companion object {
        private const val SET_UP = 7
        val SIZES = listOf(64, 128, 212)
    }
}

/** Takes away a widget's own background, so that the glass is its background, unless its words would then be hard to read. */
private class Bare(context: Context) : AppWidgetHostView(context) {
    /** Whether the glass is light, or null to leave the widget as it came. */
    var light: Boolean? = null

    override fun updateAppWidget(views: RemoteViews?) {
        super.updateAppWidget(views)
        settle()
    }

    /** Android also makes the view afresh by itself, when the size changes. */
    override fun onViewAdded(child: View) {
        super.onViewAdded(child)
        settle()
    }

    fun settle() {
        val light = light ?: return
        val content = getChildAt(childCount - 1) ?: return
        val words = ArrayList<TextView>().also { gather(content, it) }.map { Color(it.currentTextColor).luminance() }
        if (words.isEmpty()) return
        val readable = words.count { if (light) it < .4f else it > .3f } >= words.size * .8f
        val grounds = grounds(content)
        if (readable) grounds.forEach { if (it is ImageView) it.setImageDrawable(null) else it.background = null }
        // Words made for a wallpaper, with nothing behind them: they need a card.
        setBackgroundColor(if (readable || grounds.isNotEmpty()) 0 else if (light) 0xFF1C1B22.toInt() else 0xFFF3F3F7.toInt())
    }

    /** Whatever covers the whole widget from behind: how Android asks for it to be made, or the usual ways it is done without. */
    private fun grounds(content: View) = buildList<View> {
        content.findViewById<View>(android.R.id.background)?.takeIf { it.background != null || it is ImageView }?.let(::add)
        var view: View? = content
        repeat(3) {
            val here = view ?: return@buildList
            if (here.background != null && here !in this) add(here)
            val inner = (here as? ViewGroup)?.children?.filter { it.isVisible && it.layoutParams.run { width == -1 && height == -1 } }?.toList().orEmpty()
            inner.firstOrNull()?.takeIf { it is ImageView && inner.size > 1 && it !in this }?.let(::add)
            view = inner.firstOrNull { it is ViewGroup }
        }
    }

    private fun gather(view: View, into: MutableList<TextView>) {
        if (!view.isVisible) return
        if (view is TextView && view.text.isNotEmpty() && view.background == null) into += view
        if (view is ViewGroup) for (i in 0 until view.childCount) gather(view.getChildAt(i), into)
    }
}
