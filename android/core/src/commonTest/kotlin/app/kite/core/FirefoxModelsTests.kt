package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FirefoxModelsTests {
    private val index = """
        {"generated":"x","baseUrl":"https://example.org/data/","models":{
          "es-en":[{"architecture":"base-memory","releaseStatus":"Release","files":{
            "lexicalShortlist":{"path":"models/es-en/a/lex.50.50.esen.s2t.bin.gz"},
            "model":{"path":"models/es-en/a/model.esen.intgemm.alphas.bin.gz","uncompressedSize":31561787,"uncompressedHash":"abc"},
            "vocab":{"path":"models/es-en/a/vocab.esen.spm.gz"}}}],
          "ru-en":[
            {"architecture":"base","releaseStatus":"Release Desktop","files":{"lexicalShortlist":{"path":"d/lex"},"model":{"path":"d/model","uncompressedSize":43000000},"vocab":{"path":"d/vocab"}}},
            {"architecture":"base-memory","releaseStatus":"Release Android","files":{"lexicalShortlist":{"path":"a/lex"},"model":{"path":"a/model","uncompressedSize":31600000},"vocab":{"path":"a/vocab"}}},
            {"architecture":"tiny","files":{"lexicalShortlist":{"path":"t/lex"},"model":{"path":"t/model","uncompressedSize":17000000},"vocab":{"path":"t/vocab"}}}],
          "cs-en":[
            {"architecture":"base-memory","releaseStatus":"Release","files":{"lexicalShortlist":{"path":"r/lex"},"model":{"path":"r/model","uncompressedSize":31600000},"vocab":{"path":"r/vocab"}}},
            {"architecture":"tiny","files":{"lexicalShortlist":{"path":"t/lex"},"model":{"path":"t/model","uncompressedSize":17000000},"vocab":{"path":"t/vocab"}}}],
          "en-ja":[{"architecture":"base-memory","releaseStatus":"Release","files":{"lexicalShortlist":{"path":"j/lex"},"model":{"path":"j/model","uncompressedSize":43800000},
            "srcVocab":{"path":"j/srcvocab"},"trgVocab":{"path":"j/trgvocab"}}}],
          "xx-en":[{"files":{"model":{"path":"broken"}}}]
        }}
    """.trimIndent()

    @Test fun picksTheModelMeantForPhones() {
        val m = FirefoxModels.parse(index)
        assertEquals("a/model", m["ru-en"]?.model)
        assertEquals("r/model", m["cs-en"]?.model, "a released model beats a smaller unreleased one")
        val es = m["es-en"]!!
        assertEquals("https://example.org/data", es.base)
        assertEquals("abc", es.modelSha256)
        assertEquals("models/es-en/a/vocab.esen.spm.gz", es.vocab)
        assertEquals("j/srcvocab", m["en-ja"]?.srcVocab)
        assertEquals("j/trgvocab", m["en-ja"]?.trgVocab)
        assertNull(m["xx-en"], "an entry without a shortlist or vocabulary is left out")
    }

    @Test fun goesThroughEnglishWhenThereIsNoDirectModel() {
        assertEquals(listOf("es-en", "en-de"), FirefoxModels.route("es", "de"))
        assertEquals(listOf("en-fr"), FirefoxModels.route("en", "fr"))
        assertEquals(listOf("it-en"), FirefoxModels.route("it", "en"))
        assertEquals(emptyList(), FirefoxModels.route("pt", "pt"))
        assertEquals(emptyList(), FirefoxModels.route("", "pt"))
        assertEquals(listOf("he-en", "en-es"), FirefoxModels.route("iw", "es"), "CLD2's old code for Hebrew")
        assertEquals(listOf("zh_hant-en", "en-de"), FirefoxModels.route("zh-Hant", "de"))
        assertEquals(listOf("pt-en", "en-es"), FirefoxModels.route("pt-BR", "es"))
    }

    @Test fun readsTheLayerCountFromTheModelFile() {
        val names = "....encoder_l1_self_Wq\u0000encoder_l6_ffn_W1\u0000decoder_l1_rnn_W\u0000decoder_l4_ffn_b2\u0000ÿþ"
        val head = ByteArray(names.length) { names[it].code.toByte() }
        assertEquals(6 to 4, FirefoxModels.layers(head))
        assertNull(FirefoxModels.layers("no tensors here".encodeToByteArray()))
        assertTrue(FirefoxModels.parse("not json").isEmpty())
    }
}
