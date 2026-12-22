package app.kite

// What each phone does its own way, behind one shape the shared app uses. The Android versions are
// in androidMain, the iPhone ones in iosMain; everything else in Kite is the same code on both.

/** Small saved values (settings), in SharedPreferences on Android and UserDefaults on iPhone. */
expect class PrefStore(name: String) {
    fun contains(key: String): Boolean
    fun getString(key: String): String?
    fun getBoolean(key: String, def: Boolean): Boolean
    fun getInt(key: String, def: Int): Int
    fun getStringSet(key: String): Set<String>?
    fun putString(key: String, value: String?)
    fun putBoolean(key: String, value: Boolean)
    fun putInt(key: String, value: Int)
    fun putStringSet(key: String, value: Set<String>)
    fun remove(key: String)
}

/**
 * The phone's protected store for the few things that must stay secret (the person's own Google
 * key): the Keychain on iPhone, a key locked inside the phone's secure hardware on Android. What
 * is kept here never goes into a backup of the phone and never leaves it.
 */
expect object Secrets {
    fun get(name: String): String?
    /** Keeps [value] (null or empty removes it). False when the protected store wouldn't take it. */
    fun set(name: String, value: String?): Boolean
}

/** The iPhone's Keychain can only be reached from Swift: the small Swift part of the app hands this over at launch. */
interface SecretBridge {
    fun read(name: String): String?
    fun write(name: String, value: String?): Boolean
}

object SecretStore {
    /** Set by the iPhone app's Swift side at launch. */
    var bridge: SecretBridge? = null
}

/** Milliseconds from the phone's running timer (not its clock): for how old something is. */
expect fun elapsedRealtime(): Long

/** A folder for files Kite can rebuild (cached roads, cameras...). */
expect fun cacheDir(): String

/** A line in the phone's log (logcat on Android, the console on iPhone). */
expect fun klog(tag: String, message: String)

/** The phone's country, like "GB". */
expect fun systemCountry(): String

/** Which phone this is. */
expect val isIos: Boolean

/** A short buzz: a tick for a tap on the map, or a longer one for a long press. */
expect fun haptic(long: Boolean = false)

/** The screen stays on while driving. */
expect fun keepScreenOn(on: Boolean)

/** The phone's own parts (the iPhone keyboard, the clock at the top) in Kite's light or dark look. */
expect fun matchSystemLook(dark: Boolean?)

/**
 * Whether [url] is a kind of link Kite hands on: a web page, a phone number, an email or a map
 * spot. A place's website or number comes from outside (a search answer, an imported file), so
 * anything else, like a link into another app's insides, is simply not opened.
 */
fun opensSafely(url: String): Boolean =
    url.substringBefore(':', "").lowercase() in setOf("http", "https", "tel", "mailto", "geo")

/** The biggest file Kite reads when asked to pick one (a backup or a places list is far smaller). */
const val MAX_PICKED_FILE_BYTES = 25_000_000

/** Things Kite hands to the rest of the phone: links, sharing, the clipboard, Settings. */
expect object Phone {
    /** Opens a link in whatever app handles it (browser, dialer, another maps app). */
    fun open(url: String)
    /** Opens a web page in a browser window on top of Kite (Safari's on iPhone, a Custom Tab on Android), so Kite stays a swipe away. */
    fun openInApp(url: String)
    fun share(text: String)
    /** Shares a file Kite made (the diagnostics report). */
    fun shareFile(path: String, mime: String, title: String)
/** Lets the person choose one file (a backup, or places from another maps app) and hands back its name and contents. Nothing happens if they cancel. */
    fun pickFile(onPicked: (name: String, bytes: ByteArray) -> Unit)
    fun copy(text: String)
    /** Whether something text-like was copied, without reading it (so the phone shows no paste notice). */
    fun hasCopiedText(): Boolean
    fun paste(): String?
    /** The phone's own Location settings (location turned off for the whole phone). */
    fun openLocationSettings()
    /** "0.8.0 (80)". */
    val appVersion: String
    val appId: String
    /** "Google Pixel 10 Pro, Android 16" / "iPhone, iOS 26.1". */
    val deviceName: String
}

/** Times and numbers the way the phone is set to show them (12 or 24 hour clock, separators). */
expect object LocalFormat {
    fun time(epochMillis: Long): String
    fun dateTime(epochMillis: Long): String
    fun count(n: Int): String
    /** "AM", "PM" in the phone's language. */
    val amPm: List<String>
    val is24Hour: Boolean
}

/** Search by voice. Says what was heard, or null when nothing was (or the phone can't listen). */
expect object Dictation {
    fun available(): Boolean
    fun listen(onResult: (String?) -> Unit)
    fun stop()
}

/** Degrees to radians. */
fun toRadians(deg: Double): Double = deg * kotlin.math.PI / 180.0

/** A folder for files Kite keeps (police history...); not cleared by the phone. */
expect fun filesDir(): String

/** Asks the phone for a little time to finish work after the app leaves the screen (iPhone); call the result when done. */
expect fun backgroundWork(): () -> Unit

/**
 * Tells [onChange] when the whole app goes into the background (true) and comes back (false). Not
 * screen by screen: Kite's own web pages (a place's site, its reviews) leave the app where it is.
 */
expect fun watchAppHidden(onChange: (Boolean) -> Unit)
