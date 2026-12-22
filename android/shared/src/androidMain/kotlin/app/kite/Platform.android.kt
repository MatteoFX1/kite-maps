package app.kite

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import java.lang.ref.WeakReference
import java.util.Locale

/** Set by the Android shell at launch: the app, and the activity on screen. */
@SuppressLint("StaticFieldLeak")
object AndroidHost {
    lateinit var app: Application
    private var activityRef: WeakReference<Activity>? = null
    var activity: Activity?
        get() = activityRef?.get()
        set(v) { activityRef = v?.let { WeakReference(it) } }
}

actual class PrefStore actual constructor(name: String) {
    private val p: SharedPreferences = AndroidHost.app.getSharedPreferences(name, Context.MODE_PRIVATE)
    actual fun contains(key: String) = p.contains(key)
    actual fun getString(key: String): String? = p.getString(key, null)
    actual fun getBoolean(key: String, def: Boolean) = p.getBoolean(key, def)
    actual fun getInt(key: String, def: Int) = p.getInt(key, def)
    actual fun getStringSet(key: String): Set<String>? = p.getStringSet(key, null)
    actual fun putString(key: String, value: String?) { p.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply() }
    actual fun putBoolean(key: String, value: Boolean) { p.edit().putBoolean(key, value).apply() }
    actual fun putInt(key: String, value: Int) { p.edit().putInt(key, value).apply() }
    actual fun putStringSet(key: String, value: Set<String>) { p.edit().putStringSet(key, value).apply() }
    actual fun remove(key: String) { p.edit().remove(key).apply() }
}

actual fun elapsedRealtime(): Long = SystemClock.elapsedRealtime()

actual fun cacheDir(): String = AndroidHost.app.cacheDir.path

actual fun filesDir(): String = AndroidHost.app.filesDir.path

actual fun klog(tag: String, message: String) { Log.i(tag, message) }

/**
 * The phone's own region (miles or km, "motorways"). Read from the system, not from Kite's language:
 * with Kite set to plain "English" (Settings > Apps > Kite > Language) its locale has no country,
 * which turned a British phone's miles and yards into kilometres.
 */
actual fun systemCountry(): String =
    android.content.res.Resources.getSystem().configuration.locales.get(0)?.country?.takeIf { it.isNotEmpty() }
        ?: Locale.getDefault().country.takeIf { it.isNotEmpty() }
        // A language with no country picked ("English" alone): the SIM's country, so miles and mph stay right.
        ?: runCatching {
            val t = AndroidHost.app.getSystemService(android.telephony.TelephonyManager::class.java)
            (t?.simCountryIso?.takeIf { it.isNotEmpty() } ?: t?.networkCountryIso)?.uppercase()
        }.getOrNull().orEmpty()

actual val isIos: Boolean = false

actual fun haptic(long: Boolean) {
    AndroidHost.activity?.window?.decorView?.performHapticFeedback(
        if (long) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.CLOCK_TICK)
}

/** Android's bars are set by the activity (MainActivity), which already follows Kite's theme. */
actual fun matchSystemLook(dark: Boolean?) {}

actual fun keepScreenOn(on: Boolean) {
    val w = AndroidHost.activity?.window ?: return
    if (on) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
}

actual fun backgroundWork(): () -> Unit = {}

// Android's clean-up doesn't wait for the background (its map is fine while it runs).
actual fun watchAppHidden(onChange: (Boolean) -> Unit) {}
