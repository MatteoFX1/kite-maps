package app.kite

import android.os.Handler
import android.os.Looper
import android.util.Log
import app.kite.core.FirefoxModels
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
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
    private val ready: Boolean = runCatching { System.loadLibrary("kitetranslate"); true }
        .onFailure { Log.i(TAG, "translator: engine not in this build ($it)") }.getOrDefault(false)
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "kite-translate").apply { priority = Thread.MIN_PRIORITY + 1 } }
    private var release: ScheduledFuture<*>? = null
    private val main = Handler(Looper.getMainLooper())
    private lateinit var dir: File
    private var index: Map<String, FirefoxModels.Model>? = null
    private var indexTriedAt = 0L

    /** Two models at most stay loaded (a pair through English needs both): about 70 MB of memory. */
    private val loaded = object : LinkedHashMap<String, Long>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>): Boolean =
            (size > 2).also { if (it) free(eldest.value) }
    }

    /** Sets the translator up; false where the engine isn't built in (then reviews show as written). */
    fun start(filesDir: File): Boolean {
        if (!ready) return false
        dir = File(filesDir, "translate").apply { mkdirs() }
        return true
    }

    override fun translate(texts: List<String>, target: String, done: (List<String>) -> Unit) {
        worker.execute {
            val out = runCatching { work(texts, target) }
                .onFailure { Log.w(TAG, "translator: $it") }
                .getOrElse { texts.map { "" } }
            main.post { done(out) }
            // Models take memory: let them go once reviews haven't been translated for two minutes.
            release?.cancel(false)
            release = worker.schedule({ loaded.values.forEach { free(it) }; loaded.clear() }, 2, TimeUnit.MINUTES)
        }
    }

    private fun work(texts: List<String>, target: String): List<String> {
        val out = MutableList(texts.size) { "" }
        val langs = texts.map { runCatching { detect(it.encodeToByteArray()) }.getOrDefault("") }
        for ((from, which) in texts.indices.groupBy { langs[it] }) {
            val route = FirefoxModels.route(from, target)
            if (route.isEmpty()) continue
            // One language that can't be had (no signal for its model) doesn't hold the others back.
            val handles = route.mapNotNull { pair -> runCatching { model(pair) }.onFailure { Log.i(TAG, "translator: $pair not available ($it)") }.getOrNull() }
            if (handles.size != route.size) continue
            val src = Array(which.size) { texts[which[it]].encodeToByteArray() }
            val got = if (handles.size == 1) translate(handles[0], src) else pivot(handles[0], handles[1], src)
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
            load(files.model.path, files.vocab.path, files.targetVocab?.path ?: "", files.shortlist.path, enc, dec)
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
