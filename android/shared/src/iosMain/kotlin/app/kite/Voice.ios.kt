package app.kite

import platform.AVFAudio.*
import platform.AudioToolbox.*
import platform.Foundation.*
import platform.UIKit.*
import platform.darwin.NSObject

/** Apple's speech synthesizer: other audio is turned down while it talks, and handed back after. */
actual object Speech {
    private val synth = AVSpeechSynthesizer()
    private var speaking = 0

    private val delegate = object : NSObject(), AVSpeechSynthesizerDelegateProtocol {
        @kotlinx.cinterop.ObjCSignatureOverride
        override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didFinishSpeechUtterance: AVSpeechUtterance) = finished()
        @kotlinx.cinterop.ObjCSignatureOverride
        override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didCancelSpeechUtterance: AVSpeechUtterance) = finished()
    }

    init { synth.delegate = delegate }

    /** Whether the voice speaks Kite's language (not English), so the words are translated first. */
    private var translated = false

    private fun language(): String {
        val prefs = NSLocale.preferredLanguages.mapNotNull { it as? String }
        // Kite's own language first (0.9.0), in the phone's variety of it ("es-ES", "pt-PT"), when a voice is installed.
        val own = app.kite.core.I18n.lang
        if (own != "en") {
            val voices = AVSpeechSynthesisVoice.speechVoices().mapNotNull { (it as? AVSpeechSynthesisVoice)?.language }
            val pick = prefs.firstOrNull { it.startsWith(own) && it in voices } ?: voices.firstOrNull { it.startsWith("$own-") }
            translated = pick != null
            if (pick != null) return pick
        }
        val pref = prefs.firstOrNull() ?: "en-GB"
        // Plain "en" (no country) or an English the phone has no voice for: the phone's country decides,
        // so a British iPhone gets Daniel rather than America's Samantha.
        val country = systemCountry()
        val voices = AVSpeechSynthesisVoice.speechVoices().mapNotNull { (it as? AVSpeechSynthesisVoice)?.language }
        if (pref.startsWith("en") && pref.contains('-') && pref in voices) return pref
        if (pref.startsWith("en") && country.isNotEmpty() && "en-$country" in voices) return "en-$country"
        return if (Fmt.yards) "en-GB" else "en-US"
    }

    private fun voice(): AVSpeechSynthesisVoice? {
        val lang = language()
        // The one picked in Settings (0.9.1), while it's still installed and speaks the words' language
        // (any country of it: an Australian voice reads English words fine).
        picked(lang)?.let { return it }
        // The best-sounding voice installed for that language.
        val all = AVSpeechSynthesisVoice.speechVoices().mapNotNull { it as? AVSpeechSynthesisVoice }.filter { it.language == lang }
        return all.maxByOrNull { it.quality } ?: AVSpeechSynthesisVoice.voiceWithLanguage(lang)
    }

    private fun base(lang: String) = lang.substringBefore('-').lowercase()

    private fun picked(lang: String): AVSpeechSynthesisVoice? {
        val id = AppSettings.voiceId.takeIf { it.isNotEmpty() } ?: return null
        return AVSpeechSynthesisVoice.voiceWithIdentifier(id)?.takeIf { base(it.language) == base(lang) }
    }

    /**
     * Apple's joke voices (Bubbles, Zarvox, Bad News...), the old Mac ones, and the Eloquence set (Grandma,
     * Rocko, Eddy...: eight more for every country, made for screen readers): not for directions.
     */
    private fun novelty(v: AVSpeechSynthesisVoice) = "speech.synthesis.voice." in v.identifier || ".eloquence." in v.identifier

    actual fun voices(done: (List<VoiceOption>?) -> Unit) {
        val lang = language()
        val here = NSLocale.currentLocale
        val list = AVSpeechSynthesisVoice.speechVoices().mapNotNull { it as? AVSpeechSynthesisVoice }
            .filter { base(it.language) == base(lang) && !novelty(it) }
            // The words' own country first ("en-GB" for a UK phone), then the nicest, then by name.
            .sortedWith(compareBy<AVSpeechSynthesisVoice>({ if (it.language == lang) 0 else 1 }, { it.language }, { -qual(it) }, { it.name }))
            .map { v ->
                VoiceOption(v.identifier, v.name, here.localizedStringForLocaleIdentifier(v.language) ?: v.language, qual(v))
            }
        done(list)
    }

    private fun qual(v: AVSpeechSynthesisVoice) = when (v.quality) {
        AVSpeechSynthesisVoiceQualityPremium -> 2
        AVSpeechSynthesisVoiceQualityEnhanced -> 1
        else -> 0
    }

    /** Apple's voice is chosen afresh for each sentence, so there's nothing to set up. */
    actual fun voiceChanged(then: () -> Unit) = then()

    actual fun voiceInstalled(id: String): Boolean? =
        AVSpeechSynthesisVoice.voiceWithIdentifier(id)?.let { base(it.language) == base(language()) } ?: false

    actual val voiceInUse: String get() = voice()?.identifier ?: "none"

    actual fun warmUp(voiceMissing: (Boolean) -> Unit) {
        voiceMissing(AVSpeechSynthesisVoice.speechVoices().none { (it as? AVSpeechSynthesisVoice)?.language?.let { l -> l.startsWith("en") || l.startsWith(app.kite.core.I18n.lang) } == true })
    }

    private fun session(active: Boolean) {
        val s = AVAudioSession.sharedInstance()
        runCatching {
            if (active) {
                s.setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeVoicePrompt,
                    AVAudioSessionCategoryOptionDuckOthers or AVAudioSessionCategoryOptionInterruptSpokenAudioAndMixWithOthers, null)
                s.setActive(true, null)
            } else s.setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null)
        }
    }

    actual fun speak(text: String, urgent: Boolean) {
        if (urgent) {
            synth.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
            // Lines still queued are dropped without a word back from iOS: start the count again,
            // or it never gets back to 0 and the music stays turned down for the rest of the drive.
            speaking = 0
        }
        session(true)
        speaking++
        val v = voice()
        val u = AVSpeechUtterance.speechUtteranceWithString(if (translated) app.kite.core.I18n.spoken(text) else text)
        u.voice = v
        u.rate = AVSpeechUtteranceDefaultSpeechRate * 0.97f
        synth.speakUtterance(u)
    }

    private fun finished() {
        speaking = maxOf(0, speaking - 1)
        if (speaking == 0) NSOperationQueue.mainQueue.addOperationWithBlock {
            if (!synth.speaking) session(false)
        }
    }

    actual fun stop() {
        synth.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        speaking = 0
        session(false)
    }

    actual val isSpeaking: Boolean get() = synth.speaking

    actual val onCall: Boolean
        get() = AVAudioSession.sharedInstance().secondaryAudioShouldBeSilencedHint &&
            AVAudioSession.sharedInstance().currentRoute.outputs.any { (it as? AVAudioSessionPortDescription)?.portType == AVAudioSessionPortBuiltInReceiver }

    actual fun chime() {
        session(true)
        AudioServicesPlaySystemSound(1057u)
        // A chime with no words after it (a repeat camera, or voice set to alerts only) must still give the
        // music back: once the chime is over, end the ducking unless Kite has started speaking meanwhile.
        NSOperationQueue.mainQueue.addOperationWithBlock {
            NSTimer.scheduledTimerWithTimeInterval(1.5, repeats = false) { _ ->
                if (speaking == 0 && !synth.speaking) session(false)
            }
        }
    }

    actual fun buzz() {
        UINotificationFeedbackGenerator().notificationOccurred(UINotificationFeedbackType.UINotificationFeedbackTypeWarning)
    }

    actual fun openSettings() {
        NSURL.URLWithString(UIApplicationOpenSettingsURLString)?.let { UIApplication.sharedApplication.openURL(it, emptyMap<Any?, Any>(), null) }
    }
}
