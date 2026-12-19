package app.kite

import app.kite.core.I18n
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * The phone's own translator, for Google reviews written in another language (0.9.0). On iPhone
 * that is Apple's Translation, which only Swift can reach; on Android an open-source engine
 * (Firefox's translation models). Both run on the phone: the reviews' text never goes anywhere
 * to be translated. Where there's no translator, reviews show as written.
 */
interface TranslateBridge {
    /**
     * Each of [texts] in [target] ("es"). [done] gets one entry per text, on the main thread: the
     * translation, or "" where the text is already in that language or couldn't be translated.
     */
    fun translate(texts: List<String>, target: String, done: (List<String>) -> Unit)
}

object PhoneTranslate {
    /** Set at launch: by the iPhone app's Swift side, or by the Android app. */
    var bridge: TranslateBridge? = null

    private val known = HashMap<String, String>()

    /** [texts] in Kite's language: one entry per text, null where it stays as written. */
    suspend fun translate(texts: List<String>): List<String?> {
        val target = I18n.lang
        val b = bridge ?: return texts.map { null }
        val todo = texts.filter { it.isNotBlank() && "$target|$it" !in known }.distinct()
        if (todo.isNotEmpty()) {
            val got = suspendCancellableCoroutine<List<String>> { c ->
                runCatching { b.translate(todo, target) { if (c.isActive) c.resume(it) } }
                    .onFailure { if (c.isActive) c.resume(emptyList()) }
            }
            // A translator that gave nothing back (languages not downloaded, say) is asked again next time.
            // Nothing at all back (the iPhone's languages not downloaded yet, or the download turned down) isn't kept either.
            if (got.size == todo.size && got.any { it.isNotBlank() }) todo.forEachIndexed { i, t -> known["$target|$t"] = got[i] }
            klog("KiteTrace", "phone translation to $target: ${todo.size} asked, ${got.count { it.isNotBlank() }} translated" +
                (got.firstOrNull { it.isNotBlank() }?.let { " (\"${it.take(60)}\")" } ?: ""))
        }
        return texts.map { t -> known["$target|$t"]?.takeIf { it.isNotBlank() && it.trim() != t.trim() } }
    }
}
