package app.cautley

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Build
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toBitmap
import androidx.core.os.bundleOf
import androidx.core.view.children
import androidx.core.view.isVisible
import kotlin.math.roundToInt

/** Other apps' widgets, in the order they sit in the stack. */
class Widgets(private val activity: ComponentActivity, private val choices: Choices) {
    private val host = object : AppWidgetHost(activity.applicationContext, HOST) {
        override fun onCreateView(context: Context, id: Int, info: AppWidgetProviderInfo?) = Bare(context)
        override fun onAppWidgetRemoved(id: Int) = remove(id).finish()
    }
    private val manager = AppWidgetManager.getInstance(activity)
    private var adding = 0
    /** Those that are still to come from a look, and how tall. The first is the one being added. */
    private val coming = ArrayDeque<Pair<ComponentName, Int>>()

    init {
        // Android may rebuild the home screen while a widget is being set up in front of it.
        activity.savedStateRegistry.run {
            consumeRestoredStateForKey("widgets")?.let {
                adding = it.getInt("adding")
                coming += kinds(it.getString("coming").orEmpty())
            }
            registerSavedStateProvider("widgets") {
                Bundle().apply {
                    putInt("adding", adding)
                    putString("coming", coming.joinToString("\n") { (of, tall) -> "${of.flattenToString()} $tall" })
                }
            }
        }
    }

    /** Counted each time one joins the stack. */
    var added by mutableIntStateOf(0)
        private set

    private val allow = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) return@registerForActivityResult setUp()
        // One no is enough for all of them.
        coming.clear()
        drop()
    }

    /** The widgets of an app that has gone, or has been locked, go with it. Android only says so while it is being listened to. */
    fun start() = runCatching {
        host.startListening()
        val gone = choices.widgets - host.appWidgetIds.toSet()
        if (gone.isNotEmpty()) choices.lost = gone
        gone.keys.forEach { remove(it).finish() }
    }
    fun stop() {
        seen(null)
        runCatching { host.stopListening() }
    }

    /** Tells the apps that ask for it which widget can be seen now, if any, so that the others can rest. Android keeps the answer until the phone restarts. */
    fun seen(now: Int?) = runCatching {
        for (id in choices.widgets.keys) {
            if (info(id)?.activityInfo?.metaData?.getBoolean(SEEN) != true) continue
            val known = manager.getAppWidgetOptions(id)
            if (!known.containsKey(SEEN) || known.getBoolean(SEEN) != (id == now)) manager.updateAppWidgetOptions(id, bundleOf(SEEN to (id == now)))
        }
    }

    fun info(id: Int): AppWidgetProviderInfo? = manager.getAppWidgetInfo(id)
    fun label(info: AppWidgetProviderInfo): String = info.loadLabel(activity.packageManager)

    /** Only the one another app asks for, if one does. */
    fun available() = asked?.getAppWidgetProviderInfo(activity)?.let(::listOf) ?: manager.installedProviders
        .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }

    /** The one being changed, and where a finger has its top edge. */
    var editing by mutableStateOf<Int?>(null)
        private set
    /** The same, and still that one while its tools go away. */
    var edited by mutableStateOf<Int?>(null)
        private set
    private var pulled by mutableStateOf<Float?>(null)

    fun edit(id: Int?) {
        settle()
        editing = id
        if (id != null) edited = id
    }

    fun tall(id: Int) = pulled?.takeIf { id == editing } ?: kept(id)
    fun kept(id: Int) = (choices.widgets[id] ?: 0).toFloat()

    fun pull(tall: Float) {
        pulled = tall
    }

    fun settle() {
        val id = editing ?: return
        choices.widgets += id to (pulled ?: return).roundToInt()
        pulled = null
    }

    /** One place to the left or the right in the stack. */
    fun move(id: Int, by: Int) {
        val all = choices.widgets.toList().toMutableList()
        val at = all.indexOfFirst { it.first == id }
        if (at + by !in all.indices) return
        all.add(at + by, all.removeAt(at))
        choices.widgets = all.toMap()
    }

    fun mayChange(id: Int) = info(id)?.let { it.configure != null && it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0 } == true
    fun change(id: Int) = runCatching { host.startAppWidgetConfigureActivityForResult(activity, id, 0, CHANGE, null) }

    /** How many places it takes on an ordinary home screen. */
    fun cells(info: AppWidgetProviderInfo): Pair<Int, Int> {
        if (info.targetCellWidth > 0 && info.targetCellHeight > 0) return info.targetCellWidth to info.targetCellHeight
        val density = activity.resources.displayMetrics.density
        fun cells(size: Int) = ((size / density + 30) / 70).roundToInt().coerceIn(1, 5)
        return cells(info.minWidth) to cells(info.minHeight)
    }

    /** Its size in dp in those places. */
    fun natural(info: AppWidgetProviderInfo) = cells(info).let { (x, y) -> Size(x * 84f, y * 92f) }

    /** A widget as its app means it to be seen before it is added, drawn afresh in Cautley's colours. Not every app has one. */
    fun preview(info: AppWidgetProviderInfo, palette: Palette): (() -> View)? {
        val home = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
        val sent = asked?.extras?.getParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, RemoteViews::class.java)
        val made = sent ?: if (Build.VERSION.SDK_INT >= 35 && info.generatedPreviewCategories and home != 0)
            runCatching { manager.getWidgetPreview(info.provider, info.profile, home) }.getOrNull() else null
        val views = made ?: if (info.previewLayout != 0) RemoteViews(info.provider.packageName, info.previewLayout) else return null
        return {
            Bare(activity).apply {
                // A preview is drawn by its app, and a mistake there must not reach the home screen.
                runCatching {
                    setAppWidget(-1, info)
                    setPadding(0, 0, 0, 0)
                    dress(palette)
                    updateAppWidget(views)
                }
            }
        }
    }

    fun image(info: AppWidgetProviderInfo): ImageBitmap? = runCatching { info.loadPreviewImage(activity, 0)?.toBitmap()?.asImageBitmap() }.getOrNull()

    private fun Bare.dress(palette: Palette) {
        setColorResources(colours(palette))
        setOnLightBackground(!palette.dark)
        light = if (palette.dark == activity.resources.configuration.isNightModeActive) !palette.dark else null
    }

    /** In Cautley's colours and straight on the glass, if the widget allows it. */
    fun view(id: Int, palette: Palette): View {
        val info = info(id) ?: return View(activity)
        return (host.createView(activity, id, info) as Bare).apply {
            setPadding(0, 0, 0, 0)
            dress(palette)
            settle()
        }
    }

    /** Tells the app how much room its widget has, so that it can show more or less. */
    fun fit(view: View, width: Float, tall: Float) {
        (view as? AppWidgetHostView)?.updateAppWidgetSize(Bundle(), listOf(SizeF(width, tall)))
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

    /** What is on the [list] of a look, and how tall. */
    private fun kinds(list: String) = list.lines().map { it.split(' ') }.mapNotNull { line ->
        val tall = line.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
        ComponentName.unflattenFromString(line[0])?.let { it to tall }
    }

    /** Adds what is on the [list] of a look and not here, one after another: Android or the widget may have a question first. */
    fun bring(list: String) {
        val here = choices.widgets.keys.mapNotNull { info(it)?.provider }.toMutableList()
        coming.clear()
        coming += kinds(list).filter { (of) -> !here.remove(of) }
        next()
    }

    private fun next() {
        adding = 0
        while (coming.isNotEmpty()) {
            val (of) = coming.first()
            manager.installedProviders.find { it.provider == of }?.let { return place(it) }
            coming.removeFirst()
        }
    }

    fun add(info: AppWidgetProviderInfo) {
        coming.clear()
        place(info)
    }

    private fun place(info: AppWidgetProviderInfo) {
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
        val wants = (info(adding) ?: return drop()).minHeight / activity.resources.displayMetrics.density
        asked?.runCatching { accept(Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, adding) }) }
        choices.widgets += adding to (coming.removeFirstOrNull()?.second ?: SIZES.firstOrNull { it >= wants - 8 } ?: SIZES.last())
        added++
        next()
    }

    private fun drop() {
        host.deleteAppWidgetId(adding)
        coming.removeFirstOrNull()
        next()
    }

    /** Those that may still come back. */
    private val leaving = mutableSetOf<Int>()

    fun remove(id: Int): Note {
        if (editing == id) edit(null)
        val was = choices.widgets.toList()
        val at = was.indexOfFirst { it.first == id }
        choices.widgets -= id
        leaving += id
        return Note("Removed", {
            leaving -= id
            if (at >= 0 && id !in choices.widgets) choices.widgets = choices.widgets.toList().toMutableList().apply { add(at.coerceAtMost(size), was[at]) }.toMap()
        }) {
            leaving -= id
            if (id !in choices.widgets) letGo(id)
        }
    }

    /** A look that has one like it would have to ask for it again. */
    private fun letGo(id: Int) {
        if (info(id)?.let { activity.cautley.looks.needs(it.provider) } != true) host.deleteAppWidgetId(id)
    }

    /** Lets go of what is neither in the dock nor in a look. */
    fun sweep() = host.appWidgetIds.filter { it != adding && it !in choices.widgets && it !in leaving }.forEach(::letGo)

    companion object {
        const val HOST = 1
        /** An app asks for this with a <meta-data> of its widget, and finds the answer under the same name in the widget's options. */
        const val SEEN = "app.cautley.SEEN"
        private const val SET_UP = 7
        private const val CHANGE = 8
        /** How tall a new one may be, in dp. A finger can choose any other height. */
        private val SIZES = listOf(64, 128, 212)

        /** A widget another app wants to add here, until it is added or the page is closed. */
        var asked by mutableStateOf<LauncherApps.PinItemRequest?>(null)
    }
}

/** On another phone Android has other numbers for the widgets that came along, and says which. The home screen may have been seen before that. */
class Moved : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AppWidgetManager.ACTION_APPWIDGET_HOST_RESTORED || intent.getIntExtra(AppWidgetManager.EXTRA_HOST_ID, 0) != Widgets.HOST) return
        val old = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_OLD_IDS) ?: return
        val new = old.zip(intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS) ?: return).toMap()
        val choices = context.cautley.choices
        choices.widgets = (choices.lost.filterKeys(new::contains) + choices.widgets.filterKeys { it in new || it !in new.values }).mapKeys { (id) -> new[id] ?: id }
        choices.lost = emptyMap()
    }
}

/** Takes away a widget's own background, so that the glass is its background, unless its words would then be hard to read. */
private class Bare(context: Context) : AppWidgetHostView(context) {
    /** Whether the glass is light, or null to leave the widget as it came. */
    var light: Boolean? = null

    init {
        // The home screen goes from left to right in every language. What others make goes the way of the phone.
        layoutDirection = LAYOUT_DIRECTION_LOCALE
    }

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
