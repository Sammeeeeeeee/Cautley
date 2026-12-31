package app.cautley

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.Application
import android.app.PendingIntent
import android.app.role.RoleManager
import android.appwidget.AppWidgetHost
import android.content.ComponentName
import android.content.IntentFilter
import android.content.ContentProvider
import android.content.ContentValues
import android.content.ContextWrapper
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.LauncherApps.ShortcutQuery
import android.content.pm.LauncherUserInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.ShortcutInfo
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Insets
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.provider.CalendarContract
import android.provider.Settings
import android.view.WindowInsets
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.async
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAppWidgetHost
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowLauncherApps
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.util.TimeZone
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.ContinuationInterceptor
import kotlin.math.abs

/** A phone with the launcher on it, for a test to tap and to look at. It is instrumented so that its time is the phone's. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rGB-w360dp-h780dp-xxhdpi", instrumentedPackages = ["app.cautley"], shadows = [Rig.Host::class, Rig.Home::class])
abstract class Rig {
    /** Says which widgets Android has [placed]. The same for every test: Robolectric only looks once what stands in for a host of our own kind. */
    @Implements(AppWidgetHost::class)
    class Host : ShadowAppWidgetHost() {
        @Implementation
        fun getAppWidgetIds() = placed

        @Implementation
        public override fun allocateAppWidgetId() = given++
    }

    /** Opens apps and says what stores are bringing in, which Robolectric cannot do yet. */
    @Implements(LauncherApps::class)
    class Home : ShadowLauncherApps() {
        private val app get() = ApplicationProvider.getApplicationContext<Application>()
        private val installer get() = app.packageManager.packageInstaller

        @Implementation
        fun startMainActivity(name: ComponentName, user: UserHandle, from: Rect?, options: Bundle?) {
            whose = user
            app.startActivity(Intent().setComponent(name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        @Implementation
        public override fun getActivityList(name: String?, user: UserHandle): List<LauncherActivityInfo> = super.getActivityList(name, user).filter { it.componentName !in gone }

        /** It only knows those that an app has made itself, which is all there are here. */
        @Implementation
        public override fun getShortcuts(ask: ShortcutQuery, user: UserHandle): List<ShortcutInfo> = super.getShortcuts(ask.setQueryFlags(ShortcutQuery.FLAG_MATCH_DYNAMIC or ShortcutQuery.FLAG_MATCH_PINNED), user).orEmpty()

        @Implementation
        public override fun startShortcut(it: ShortcutInfo, from: Rect?, options: Bundle?) = app.startActivity(Intent(it.intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

        @Implementation
        fun getProfiles() = listOfNotNull(Process.myUserHandle(), second)

        @Implementation
        fun getLauncherUserInfo(user: UserHandle) = make("android.content.pm.LauncherUserInfo", if (user == second) kind else "android.os.usertype.full.SYSTEM", 0, Bundle()) as LauncherUserInfo

        @Implementation
        public override fun registerPackageInstallerSessionCallback(executor: Executor, callback: PackageInstaller.SessionCallback) = installer.registerSessionCallback(callback, Handler(Looper.getMainLooper()))

        @Implementation
        public override fun unregisterPackageInstallerSessionCallback(callback: PackageInstaller.SessionCallback) = installer.unregisterSessionCallback(callback)

        @Implementation
        public override fun getAllPackageInstallerSessions(): List<PackageInstaller.SessionInfo> = installer.allSessions
    }

    protected val app: Application get() = ApplicationProvider.getApplicationContext()

    @get:Rule(order = 0) val phone = object : ExternalResource() {
        override fun before() {
            unblock()
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
            SystemClock.setCurrentTimeMillis(NOON)
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
            ShadowEnvironment.addExternalDir("sdcard")
            shadowOf(app.getSystemService(RoleManager::class.java)).addHeldRole(RoleManager.ROLE_HOME)
            shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_ALLOWED)
            for ((name, colour) in listOf("Phone" to 0xFF2E7D32, "Messages" to 0xFF1565C0, "Browser" to 0xFFEF6C00, "Camera" to 0xFF6A1B9A, "Maps" to 0xFFC62828)) install(name, colour.toInt())
            shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
            ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, Diary())
            app.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(NOON + 20 * 3_600_000 + 2_182_000, null), PendingIntent.getActivity(app, 0, Intent(), PendingIntent.FLAG_IMMUTABLE))
            app.getSharedPreferences("home", 0).edit().putBoolean("guided", true).putBoolean("asked", true).commit()
            placed = intArrayOf()
            given = 0
            lunch = "Lunch with Alex"
            gone = emptySet()
            second = null
            kind = UserManager.USER_TYPE_PROFILE_MANAGED
            prepare()
        }
        /** Compose has one line for all tests, to say that something has changed. If a test ends while something waits there, it never gets through, nor does anything after it. */
        override fun after() {
            // Or its messages would still be there for whichever test comes next.
            ReflectionHelpers.getStaticField<Notices?>(Notices::class.java, "running")?.onListenerDisconnected()
            ShadowLooper.idleMainLooper(32, TimeUnit.MILLISECONDS)
        }
        /** The same goes for what comes between two tests, from work still going on in the background. Robolectric has thrown that away, but Compose goes on waiting for it. */
        private fun unblock() = ReflectionHelpers.getField<Runnable>(AndroidUiDispatcher.Main[ContinuationInterceptor], "dispatchCallback").run()
    }

    /** A calendar with two things in it. It counts how often it is [asked]. */
    private class Diary : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, where: String?, values: Array<String>?, order: String?) = MatrixCursor(columns).apply {
            asked++
            addRow(arrayOf<Any>(1L, lunch, NOON + 5_782_000, NOON + 9_382_000).copyOf(columns!!.size))
            addRow(arrayOf<Any>(2L, "Dentist", NOON + 16_582_000, NOON + 18_382_000).copyOf(columns!!.size))
        }
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, where: String?, values: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, of: Array<String>?) = 0
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    /** Whatever has to be there before the launcher starts. */
    protected open fun prepare() {}

    /** Puts an app on the phone, which answers to [filter]. */
    protected fun install(name: String, colour: Int, id: String = "app.${name.lowercase()}", filter: IntentFilter? = null, entry: String = "Main", user: UserHandle = Process.myUserHandle()) {
        val about = ApplicationInfo().apply { packageName = id; sourceDir = "/$id"; nonLocalizedLabel = name; uid = 10_100 }
        val activity = ActivityInfo().apply { exported = true; packageName = id; this.name = "$id.$entry"; applicationInfo = about; nonLocalizedLabel = name }
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(id, activity.name))
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = id; applicationInfo = about; activities = arrayOf(activity) })
        shadowOf(app.packageManager).addDrawableResolution(id, 0, AdaptiveIconDrawable(ColorDrawable(colour), ColorDrawable(0)))
        val states = make("android.content.pm.IncrementalStatesInfo", false, 1f, 0L)
        val info = make("android.content.pm.LauncherActivityInfo", app, make("android.content.pm.LauncherActivityInfoInternal", activity, states, user, false))
        shadowOf(app.getSystemService(LauncherApps::class.java)).run {
            addActivity(user, info as LauncherActivityInfo)
            addEnabledPackage(user, id)
        }
        if (filter != null) shadowOf(app.packageManager).run {
            addIntentFilterForActivity(ComponentName(id, activity.name), filter.apply { addCategory(Intent.CATEGORY_DEFAULT) })
        }
    }

    protected fun start() {
        val inset = { dp: Int -> (dp * app.resources.displayMetrics.density).toInt() }
        rule.runOnUiThread {
            rule.activity.window.decorView.dispatchApplyWindowInsets(
                WindowInsets.Builder()
                    .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, inset(32), 0, 0))
                    .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, inset(16))).build(),
            )
        }
        rest()
    }

    protected fun settle() {
        repeat(3) {
            rule.waitForIdle()
            ShadowLooper.idleMainLooper()
        }
    }

    /** Settles until nothing is under way behind the scenes either. To sleep for a while instead is too short on a slow machine, and too long on any other. */
    protected fun rest() = rule.waitUntil(60_000) {
        val quiet = quiet()
        settle()
        quiet && quiet()
    }

    /** Waits for the first sign of something, and until it is done: until then a tap may count for nothing. */
    protected fun until(what: () -> Boolean) {
        rule.waitUntil(60_000) { settle(); what() }
        rest()
    }

    /** The threads that all work is done on only say so in words. */
    private fun quiet() = "${Dispatchers.Default.asExecutor()}".let { says -> QUIET.all { it in says } } && shadowOf(Looper.getMainLooper()).isIdle

    /** What [what] comes to. It may wait for something that ends on this very thread, so the thread is not held up. */
    @OptIn(ExperimentalCoroutinesApi::class)
    protected fun <T> done(what: suspend () -> T): T {
        val job = MainScope().async { what() }
        rule.waitUntil(60_000) { settle(); job.isCompleted }
        return job.getCompleted()
    }

    protected fun find(says: String): SemanticsNodeInteraction = rule.onNode(hasContentDescription(says))
    protected fun tap(says: String) {
        find(says).performClick()
        settle()
    }

    /** Taps one of the things to choose from, which may first have to be scrolled to. */
    protected fun choose(says: String) {
        find(says).performScrollTo().performClick()
        settle()
    }

    /** Holds the clock until the dock turns into the editor. */
    protected fun edit() {
        rule.onNode(CLOCK).performTouchInput { longClick() }
        settle()
    }

    /** What the launcher keeps to itself. */
    @Suppress("UNCHECKED_CAST")
    protected fun <T> own(name: String): T {
        val field = MainActivity::class.java.declaredFields.first { it.name == name || it.name == "$name\$delegate" }.apply { isAccessible = true }.get(rule.activity)
        return (if (field is Lazy<*>) field.value else field) as T
    }
    protected val choices: Choices get() = own("choices")
    protected val pictures: Pictures get() = own("pictures")

    /** Forgets all that is not written down, as when Android has ended the launcher and starts it again. */
    protected fun restart() {
        val new = Cautley::class.java.getDeclaredConstructor().newInstance().also { ReflectionHelpers.callInstanceMethod<Unit>(ContextWrapper::class.java, it, "attachBaseContext", ReflectionHelpers.ClassParameter.from(Context::class.java, app.baseContext)) }
        for (name in listOf("choices", "pictures", "looks", "hunch", "errands")) Cautley::class.java.getDeclaredField("$name\$delegate").run {
            isAccessible = true
            set(app, get(new))
        }
        rule.activityRule.scenario.recreate()
        start()
    }

    protected fun hang(wall: Wall, dark: Boolean = false) {
        done { pictures.choose(wall, dark, 1080, 2340) }
        settle()
    }

    protected fun look(): Bitmap = rule.onRoot().captureToImage().asAndroidBitmap()

    /** Every pixel above the dock, as it stands while the clock is changed. */
    protected fun clock() = look().run { IntArray(width * (height * 3 / 4)).also { getPixels(it, 0, width, 0, 0, width, height * 3 / 4) } }

    /** How many of them are clearly not the same. */
    protected fun differ(one: IntArray, other: IntArray) = one.indices.count { i -> (0..16 step 8).any { abs((one[i] shr it and 255) - (other[i] shr it and 255)) > 24 } }

    protected fun shot(name: String) {
        val file = File(System.getenv("SHOTS") ?: return, "$name.png")
        file.outputStream().use { look().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    companion object {
        var placed = intArrayOf()
        /** How many numbers for widgets it has given away. */
        private var given = 0
        var asked = 0
        /** What the first thing in the calendar is called. */
        var lunch = ""
        /** What apps can no longer be opened by. */
        var gone = emptySet<ComponentName>()
        /** On which side the last app was opened. */
        var whose: UserHandle? = null
        /** Android keeps these to itself. */
        private fun make(name: String, vararg of: Any?): Any =
            Class.forName(name).declaredConstructors.first { it.parameterCount == of.size }.apply { isAccessible = true }.newInstance(*of)
        /** Who else is on the phone, and as what. */
        var second: UserHandle? = null
        var kind = ""
        private val QUIET = listOf("global CPU queue size = 0,", "blocking tasks = 0,", "CPUs acquired = 0}")
        /** 21 June 2026, 10:23:38 in London. */
        const val NOON = 1_782_033_818_000L
        val CLOCK = SemanticsMatcher("the clock") { it.config.getOrNull(SemanticsActions.OnLongClick)?.label == "Change the clock" }
    }
}
