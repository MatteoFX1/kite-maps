package app.kite

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/** Android's text-to-speech: other audio is turned down while it talks (music comes back up between instructions). */
actual object Speech {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val pending = mutableListOf<String>()
    private val am by lazy { AndroidHost.app.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val main = Handler(Looper.getMainLooper())
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs).build()
    private var speaking = 0
    private var report: (Boolean) -> Unit = {}

    actual fun warmUp(voiceMissing: (Boolean) -> Unit) {
        report = voiceMissing
        warmUp()
    }

    /** The phone's language for Kite changed (Android's per-app language): start the voice again in it. */
    fun languageChanged() {
        main.post {
            val t = tts ?: return@post
            tts = null; ready = false; bestVoice = null; current = null; voiceList = emptyList()
            runCatching { t.stop(); t.shutdown() }
            warmUp()
        }
    }

    private fun warmUp() {
        if (tts != null) return
        tts = TextToSpeech(AndroidHost.app) { status ->
            if (status != TextToSpeech.SUCCESS) { noVoice(); return@TextToSpeech }
            val t = tts ?: return@TextToSpeech
            // Off the main thread: this callback comes on it, and asking the speech app for its voices
            // can take several seconds (Google's sends back a long list). Done here it froze Kite at launch
            // long enough for Android to report it as not responding.
            worker.execute { setUp(t) }
        }
    }

    /** Language, best voice, speed and listener, on a background thread; then queued words are spoken. */
    private fun setUp(t: TextToSpeech) {
        runCatching {
            t.setAudioAttributes(attrs)
            // Kite's own language first (0.9.0): Spanish words with a Spanish voice. With no voice for it
            // installed, Kite speaks English instead, so the words always match the voice.
            val own = app.kite.core.I18n.lang.takeIf { it != "en" }?.let { l -> Locale.getDefault().takeIf { it.language == l } ?: Locale.forLanguageTag(l) }
            translated = own != null && runCatching { t.setLanguage(own) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
            val lang = Locale.getDefault().takeIf { it.language == "en" } ?: if (Fmt.yards) Locale.UK else Locale.US
            val ok = translated || runCatching {
                t.setLanguage(lang) >= TextToSpeech.LANG_AVAILABLE || t.setLanguage(Locale.UK) >= TextToSpeech.LANG_AVAILABLE ||
                    t.setLanguage(Locale.US) >= TextToSpeech.LANG_AVAILABLE
            }.getOrDefault(false)
            if (!ok) { noVoice(); return }
            main.post { report(false) }
            language = t.voice?.locale?.language ?: (if (translated) app.kite.core.I18n.lang else "en")
            voiceList = usable(t)
            current = null
            pickVoice(t)
            t.setSpeechRate(0.97f)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) = finished()
                @Deprecated("old API") override fun onError(id: String?) = finished()
                override fun onStop(id: String?, interrupted: Boolean) = finished()
            })
        }.onFailure { noVoice(); return }
        main.post {
            // Kite may have given up on this one meanwhile (no voice found): only the current one counts.
            if (tts !== t) return@post
            ready = true
            pending.forEach { speak(it, false) }
            pending.clear()
        }
    }

    /** The language the speech app was set to speak ("en", "es"...), so the picked voice can be checked against it. */
    @Volatile private var language = "en"
    /** The voice Kite chose automatically, so picking Automatic again goes back to it. */
    @Volatile private var bestVoice: android.speech.tts.Voice? = null
    /** The voice last set on the speech app (read from here: asking the speech app can wait behind a slow call). */
    @Volatile private var current: android.speech.tts.Voice? = null
    /**
     * The speech app's usable voices, asked for once when it starts ([setUp]): the list can take seconds
     * to come back, and the speech app answers one call at a time, so asking again would hold up speaking.
     */
    @Volatile private var voiceList: List<android.speech.tts.Voice> = emptyList()
    /** One background worker for everything that talks to the speech app, so quick taps are done in order. */
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    /** The speech app said it has no voice since the voice list was asked for. */
    @Volatile private var gaveUp = false

    /** Voices that work with no signal and are on the phone (not ones the speech app would fetch first). */
    private fun usable(t: TextToSpeech) = runCatching {
        t.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.features?.contains("notinstalled") != true && it.locale.language == language }
    }.getOrDefault(emptyList())

    /** The voice picked in Settings when it's still there; otherwise the best-sounding one for the language. On [worker]. */
    private fun pickVoice(t: TextToSpeech) {
        runCatching {
            val all = voiceList
            val best = bestVoice?.takeIf { it in all }
                ?: all.filter { it.locale == t.voice?.locale }.maxByOrNull { it.quality }
                ?: all.maxByOrNull { it.quality }
            bestVoice = best
            val id = AppSettings.voiceId
            val v = all.firstOrNull { id.isNotEmpty() && it.name == id } ?: best
            if (v != null && v != current) { t.voice = v; current = v }
            if (current == null) current = t.voice
        }
    }

    actual fun voices(done: (List<VoiceOption>?) -> Unit) = voices(done, 0)

    /**
     * The speech app may still be starting: wait for it up to about 30 seconds (starting it only once), then
     * give up with null. Also null straight away when it says it has no voice at all. Not 10 seconds: just
     * after a cold start Google's speech app can take over 10 seconds to list its voices, and the page
     * then said "Couldn't load the phone's voices" although they were on their way.
     */
    private fun voices(done: (List<VoiceOption>?) -> Unit, tries: Int) {
        val t = tts
        if (t == null || !ready) {
            if (tries == 0) { gaveUp = false; warmUp() }
            if (gaveUp || tries >= 75) { done(null); return }
            main.postDelayed({ voices(done, tries + 1) }, 400); return
        }
        // Asked again each time the page opens (on the worker, not while driving): a voice downloaded
        // through "Get more voices" then shows up when the driver comes back, without restarting Kite.
        worker.execute {
            voiceList = usable(t).ifEmpty { voiceList }
            pickVoice(t)
            main.post { done(options()) }
        }
    }

    /** [voiceList] as the Settings page lists it. On the main thread. */
    private fun options(): List<VoiceOption> {
        val here = Locale.getDefault()
        val all = voiceList.sortedWith(compareBy<android.speech.tts.Voice>({ if (it.locale == bestVoice?.locale) 0 else 1 }, { it.locale.toLanguageTag() }, { it.name }))
        // Google's voices are only codes ("en-gb-x-gba-local"): those are numbered per country instead,
        // with the country beside the number where only the number is shown ("Voice 2 · UK").
        val count = HashMap<String, Int>()
        val list = all.map { v ->
            val n = count.merge(v.locale.toLanguageTag(), 1, Int::plus)!!
            val coded = Regex("^[a-z]{2,3}[-_].*").matches(v.name) || v.name.contains("#")
            val name = if (coded) app.kite.core.tr("Voice %s", n) else v.name.replaceFirstChar { it.titlecase(here) }
            val country = v.locale.country.takeIf { it.isNotEmpty() }?.let { if (it == "GB") "UK" else if (it == "US") "US" else v.locale.getDisplayCountry(here) }
            VoiceOption(v.name, name, v.locale.getDisplayName(here).replaceFirstChar { it.titlecase(here) },
                label = if (coded && country != null) "$name · $country" else name)
        }
        return list
    }

    actual fun voiceChanged(then: () -> Unit) = voiceChanged(then, 0)

    private fun voiceChanged(then: () -> Unit, tries: Int) {
        val t = tts
        if (t == null || !ready) {
            // Not ready yet: setUp picks the voice itself when it is, and the sample waits in the queue.
            if (tries == 0) { gaveUp = false; warmUp() }
            if (gaveUp || tries >= 25) { then(); return }
            main.postDelayed({ voiceChanged(then, tries + 1) }, 400); return
        }
        worker.execute { pickVoice(t); main.post(then) }
    }

    /** Nothing to speak with: say so on screen, and try again from scratch next time (one may be installed by then). */
    private fun noVoice() {
        main.post {
            Log.i("KiteVoice", "no text-to-speech voice")
            runCatching { tts?.shutdown() }
            tts = null
            ready = false
            pending.clear()
            gaveUp = true
            report(true)
        }
    }

    /** The phone's own page for choosing a text-to-speech voice. */
    actual fun openSettings() {
        val c = AndroidHost.app
        val open = { action: String -> runCatching { c.startActivity(android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
        if (!open("com.android.settings.TTS_SETTINGS")) open(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }

    private fun finished() {
        main.postDelayed({
            speaking = maxOf(0, speaking - 1)
            if (speaking == 0 && tts?.isSpeaking != true) am.abandonAudioFocusRequest(focus)
        }, 300)
    }

    actual val isSpeaking: Boolean get() = tts?.isSpeaking == true

    /** From the list the speech app last gave (no new call to it): null until it has given one. */
    actual fun voiceInstalled(id: String): Boolean? = voiceList.takeIf { it.isNotEmpty() }?.any { it.name == id }

    actual val voiceInUse: String get() = if (!ready) "not ready" else current?.name ?: "none"

    /** Whether the voice speaks Kite's language (not English), so the words are translated first. */
    @Volatile private var translated = false

    actual fun speak(text: String, urgent: Boolean) {
        val said = if (translated) app.kite.core.I18n.spoken(text) else text
        val t = tts
        if (t == null || !ready) { warmUp(); pending.add(said); return }
        am.requestAudioFocus(focus)
        speaking++
        // Refused straight away (no callback will come): hand the music back now.
        if (t.speak(said, if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "kite${System.nanoTime()}") == TextToSpeech.ERROR) finished()
    }

    actual fun stop() {
        pending.clear()
        tts?.stop()
        speaking = 0
        am.abandonAudioFocusRequest(focus)
    }

    /** A phone (or WhatsApp, Signal...) call is going on. */
    actual val onCall: Boolean
        get() = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION || am.mode == AudioManager.MODE_RINGTONE

    private val tone by lazy { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 85) }.getOrNull() }

    /** A short tone before a camera warning, the way Waze does it. */
    actual fun chime() {
        am.requestAudioFocus(focus)
        tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 220)
        // A warning queued just after (the speech app can be slow to start) keeps the music down too.
        main.postDelayed({ if (speaking == 0 && !isSpeaking) am.abandonAudioFocusRequest(focus) }, 600)
    }

    /** A warning buzz, like the iPhone's. */
    actual fun buzz() {
        val v = AndroidHost.app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= 29) v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK))
        else v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 40, 80, 40), -1))
    }
}
