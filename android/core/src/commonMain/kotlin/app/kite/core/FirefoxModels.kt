package app.kite.core

/**
 * Which of Firefox's translation models the Android translator needs (0.9.0). Mozilla publishes
 * one model per direction, always to or from English, listed in [INDEX_URL]. Everything here is
 * plain logic, so it is tested on any machine; the downloads and the engine are the app's.
 */
object FirefoxModels {
    /** Mozilla's own list of the models Firefox uses (MPL-2.0), with where each file is kept. */
    const val INDEX_URL = "https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data/db/models.json"

    /** One model: its pair ("es-en"), the files to fetch (paths under [base]), and the model's checksum. */
    data class Model(
        val pair: String,
        val base: String,
        val model: String,
        val vocab: String?,
        val srcVocab: String?,
        val trgVocab: String?,
        val shortlist: String,
        val modelSha256: String?,
        val modelBytes: Long,
    )

    /** The models to run, in order, for [from] into [to]: one model, two through English, or none. */
    fun route(from: String, to: String): List<String> {
        val f = code(from); val t = code(to)
        if (f.isEmpty() || t.isEmpty() || f == t) return emptyList()
        return when {
            f == "en" -> listOf("en-$t")
            t == "en" -> listOf("$f-en")
            else -> listOf("$f-en", "en-$t")
        }
    }

    /** Language codes as Mozilla's list spells them (CLD2 says "iw" for Hebrew, "zh-Hant" for Taiwan's Chinese). */
    fun code(lang: String): String = when (val l = lang.trim().replace('-', '_').lowercase()) {
        "iw" -> "he"
        "in" -> "id"
        "zh_hant", "zh_tw", "zh_hk" -> "zh_hant"
        "zh_hans", "zh_cn" -> "zh"
        "nn" -> "nn"
        "un", "xx", "xxx", "" -> ""
        else -> l.substringBefore('_')
    }

    /**
     * The model to use for each pair in Mozilla's list. Where a pair has several, the one marked for
     * Android wins, then a released one, then the smallest: phones want the lighter model.
     */
    fun parse(json: String): Map<String, Model> {
        val root = Json.obj(json) ?: return emptyMap()
        val base = root["baseUrl"].text()?.trimEnd('/') ?: return emptyMap()
        val models = root["models"].asMap() ?: return emptyMap()
        val out = HashMap<String, Model>()
        for ((pair, list) in models) {
            val choice = list.asMaps().orEmpty().mapNotNull { e ->
                val files = e["files"].asMap() ?: return@mapNotNull null
                val model = files["model"].asMap() ?: return@mapNotNull null
                val path = model["path"].text() ?: return@mapNotNull null
                val shortlist = files["lexicalShortlist"].asMap()?.get("path").text() ?: return@mapNotNull null
                val vocab = files["vocab"].asMap()?.get("path").text()
                val src = files["srcVocab"].asMap()?.get("path").text()
                val trg = files["trgVocab"].asMap()?.get("path").text()
                if (vocab == null && (src == null || trg == null)) return@mapNotNull null
                val status = e["releaseStatus"].text().orEmpty()
                val rank = when {
                    status.contains("Android", ignoreCase = true) -> 0
                    status == "Release" -> 1
                    status.startsWith("Release") -> 2
                    status.isNotEmpty() -> 3
                    else -> 4
                }
                val size = model["uncompressedSize"].long() ?: Long.MAX_VALUE
                Triple(rank, size, Model(pair, base, path, vocab, src, trg, shortlist, model["uncompressedHash"].text(), size))
            }.minWithOrNull(compareBy<Triple<Int, Long, Model>>({ it.first }, { it.second }))
            if (choice != null) out[pair] = choice.third
        }
        return out
    }

    /**
     * How many encoder and decoder layers a model file has, read from its tensor names
     * ("encoder_l6_…", "decoder_l4_…"), which sit near the start of the file. Null if none are found.
     */
    fun layers(head: ByteArray): Pair<Int, Int>? {
        val text = CharArray(head.size) { (head[it].toInt() and 0xFF).toChar() }.concatToString()
        // Plain text search: Regex.findAll on Android copies the whole text once per match.
        fun most(side: String): Int {
            var best = 0; var from = 0
            val key = "${side}_l"
            while (true) {
                val at = text.indexOf(key, from)
                if (at < 0) return best
                var j = at + key.length
                while (j < text.length && text[j].isDigit()) j++
                if (j > at + key.length && j < text.length && text[j] == '_') best = maxOf(best, text.substring(at + key.length, j).toInt())
                from = at + 1
            }
        }
        val enc = most("encoder"); val dec = most("decoder")
        return if (enc > 0 && dec > 0) enc to dec else null
    }
}
