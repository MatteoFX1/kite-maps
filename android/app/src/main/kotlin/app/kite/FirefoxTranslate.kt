package app.kite

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.kite.core.FirefoxModels
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * Android's review translator (0.9.0): Firefox's translation models, run on the phone by slimt,
 * with CLD2 to tell which language each review is in. Both are open source and built into the
 * app (android/app/src/main/cpp). A model is downloaded from Mozilla the first time a language
 * needs it (about 20 MB packed) and kept; nothing of the reviews leaves the phone. With no signal
 * and no model yet, reviews just show as written.
 */
object FirefoxTranslate : TranslateBridge {
    private const val TAG = "KiteTrace"
    /** The engine is loaded on the first translation, not at launch: most launches never need it. */
    private val ready: Boolean by lazy {
        runCatching { System.loadLibrary("kitetranslate"); true }
            .onFailure { Log.i(TAG, "translator: engine not in this build ($it)") }.getOrDefault(false)
    }
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "kite-translate").apply { priority = Thread.MIN_PRIORITY + 1 } }
    private var release: ScheduledFuture<*>? = null
    private val main = Handler(Looper.getMainLooper())
    private lateinit var dir: File
    private var index: Map<String, FirefoxModels.Model>? = null
    private var indexTriedAt = 0L

    /**
     * A small phone (Android's low-RAM flag, or under 3 GB): one model in memory at a time, a pair
     * through English done in two steps, and models let go as soon as the reviews are done.
     */
    private var small = false

    /** Two models at most stay loaded (a pair through English needs both), one on a small phone. */
    private val loaded = object : LinkedHashMap<String, Long>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>): Boolean =
            (size > (if (small) 1 else 2)).also { if (it) drop(eldest.value) }
    }

    /** Sets the translator up; false where the engine isn't in this build (then reviews show as written). */
    fun start(context: Context, built: Boolean): Boolean {
        if (!built) return false
        dir = File(context.filesDir, "translate").apply { mkdirs() }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        small = am?.isLowRamDevice == true || info.totalMem in 1 until 3_000_000_000L
        if (small) Log.i(TAG, "translator: small phone (${info.totalMem / 1_000_000} MB), one model at a time")
        return true
    }

    private fun releaseAll() { loaded.values.forEach { drop(it) }; loaded.clear() }

    /**
     * The engine's matrix library keeps, per thread, a cache of each model's weights keyed by
     * their memory address, and never clears it. Once a model is let go, a newly loaded one can sit
     * at the same address and get the old model's weights (gibberish out). So the engine runs on
     * its own thread, and every time a model is let go that thread is replaced: its cache goes
     * with it.
     */
    private var native: ExecutorService = newNative()
    private fun newNative(): ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "kite-translate-engine").apply { priority = Thread.MIN_PRIORITY + 1 } }
    private fun <T> onNative(f: () -> T): T = native.submit(Callable(f)).get()
    private fun drop(handle: Long) {
        free(handle)
        native.shutdown()
        native = newNative()
    }

    override fun translate(texts: List<String>, target: String, done: (List<String>) -> Unit) {
        worker.execute {
            val out = runCatching { if (ready) work(texts, target) else texts.map { "" } }
                .onFailure { Log.w(TAG, "translator: $it") }
                .getOrElse { texts.map { "" } }
            main.post { done(out) }
            // Models take memory: let them go once reviews haven't been translated for two minutes
            // (right away on a small phone).
            release?.cancel(false)
            if (small) releaseAll() else release = worker.schedule({ releaseAll() }, 2, TimeUnit.MINUTES)
        }
    }

    private fun work(texts: List<String>, target: String): List<String> {
        val out = MutableList(texts.size) { "" }
        val langs = texts.map { runCatching { detect(it.encodeToByteArray()) }.getOrDefault("") }
        for ((from, which) in texts.indices.groupBy { langs[it] }) {
            val route = FirefoxModels.route(from, target)
            if (route.isEmpty()) continue
            // One language that can't be had (no signal for its model) doesn't hold the others back.
            fun get(pair: String) = runCatching { model(pair) }.onFailure { Log.i(TAG, "translator: $pair not available ($it)") }.getOrNull()
            val src = Array(which.size) { texts[which[it]].encodeToByteArray() }
            val got: Array<ByteArray>? = if (small) {
                // One model at a time: into English, let that model go, then out of English.
                var step: Array<ByteArray>? = src
                for (pair in route) {
                    val h = get(pair)
                    if (h == null) { step = null; break }
                    step = step?.let { onNative { translate(h, it) } }
                    if (route.size > 1) releaseAll()
                }
                step
            } else {
                val handles = route.mapNotNull { get(it) }
                if (handles.size != route.size) null
                else if (handles.size == 1) onNative { translate(handles[0], src) } else onNative { pivot(handles[0], handles[1], src) }
            }
            if (got == null) continue
            got?.forEachIndexed { i, b -> out[which[i]] = b.decodeToString() }
            Log.i(TAG, "translator: ${which.size} from $from to $target through ${route.joinToString(" + ")}")
        }
        return out
    }

    /** The loaded model for [pair] ("es-en"), downloading it first if it's not on the phone yet. */
    private fun model(pair: String): Long? {
        loaded[pair]?.let { return it }
        val files = files(pair) ?: return null
        val head = files.model.inputStream().use { s -> ByteArray(256 * 1024).let { it.copyOf(s.read(it).coerceAtLeast(0)) } }
        val (enc, dec) = FirefoxModels.layers(head) ?: (6 to 2)
        val handle = runCatching {
            onNative { load(files.model.path, files.vocab.path, files.targetVocab?.path ?: "", files.shortlist.path, enc, dec) }
        }.getOrNull()?.takeIf { it != 0L } ?: return null
        loaded[pair] = handle
        return handle
    }

    private class Files(val model: File, val vocab: File, val targetVocab: File?, val shortlist: File)

    private fun files(pair: String): Files? {
        val home = File(dir, pair)
        val done = File(home, "ready")
        if (!done.exists()) {
            val m = models()?.get(pair) ?: return null
            home.mkdirs()
            fun get(path: String, name: String) = File(home, name).also { fetch("${m.base}/$path", it) }
            val started = System.currentTimeMillis()
            val model = get(m.model, "model.bin")
            if (m.modelSha256 != null && sha256(model) != m.modelSha256) { model.delete(); error("$pair model checksum doesn't match") }
            val vocab = m.vocab
            if (vocab != null) get(vocab, "vocab.spm") else { get(m.srcVocab!!, "vocab.spm"); get(m.trgVocab!!, "trgvocab.spm") }
            get(m.shortlist, "lex.bin")
            done.writeText(m.model)
            Log.i(TAG, "translator: downloaded $pair (${model.length() / 1_000_000} MB) in ${(System.currentTimeMillis() - started) / 1000} s")
        }
        val trg = File(home, "trgvocab.spm")
        return Files(File(home, "model.bin"), File(home, "vocab.spm"), trg.takeIf { it.exists() }, File(home, "lex.bin"))
    }

    /** Mozilla's list of models: kept on the phone, looked at again after a week. */
    private fun models(): Map<String, FirefoxModels.Model>? {
        index?.let { return it }
        val file = File(dir, "models.json")
        val stale = !file.exists() || System.currentTimeMillis() - file.lastModified() > 7 * 86_400_000L
        if (stale && System.currentTimeMillis() - indexTriedAt > 60_000) {
            indexTriedAt = System.currentTimeMillis()
            runCatching { fetch(FirefoxModels.INDEX_URL, file, gzip = false) }.onFailure { Log.i(TAG, "translator: model list not reachable ($it)") }
        }
        if (!file.exists()) return null
        return FirefoxModels.parse(file.readText()).takeIf { it.isNotEmpty() }?.also { index = it }
    }

    /** Downloads [url] into [to] (unpacking .gz), whole or not at all. */
    private fun fetch(url: String, to: File, gzip: Boolean = url.endsWith(".gz")) {
        if (app.kite.core.Http.demoOffline) error("no signal (demo)")
        val part = File(to.path + ".part")
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "Kite")
        try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode} for ${url.substringAfterLast('/')}")
            val input = if (gzip) GZIPInputStream(c.inputStream) else c.inputStream
            input.use { i -> FileOutputStream(part).use { o -> i.copyTo(o, 64 * 1024) } }
            if (!part.renameTo(to)) error("couldn't keep ${to.name}")
        } finally {
            c.disconnect(); part.delete()
        }
    }

    private fun sha256(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    @JvmStatic private external fun detect(utf8: ByteArray): String
    @JvmStatic private external fun load(model: String, vocab: String, targetVocab: String, shortlist: String, encoder: Int, decoder: Int): Long
    @JvmStatic private external fun free(handle: Long)
    @JvmStatic private external fun translate(handle: Long, texts: Array<ByteArray>): Array<ByteArray>?
    @JvmStatic private external fun pivot(first: Long, second: Long, texts: Array<ByteArray>): Array<ByteArray>?
}
