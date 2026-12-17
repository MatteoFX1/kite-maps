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
        return if (pref.startsWith("en")) pref else if (Fmt.yards) "en-GB" else "en-US"
    }

    private fun voice(): AVSpeechSynthesisVoice? {
        val lang = language()
        // The best-sounding voice installed for that language.
        val all = AVSpeechSynthesisVoice.speechVoices().mapNotNull { it as? AVSpeechSynthesisVoice }.filter { it.language == lang }
        return all.maxByOrNull { it.quality } ?: AVSpeechSynthesisVoice.voiceWithLanguage(lang)
    }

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
        if (urgent) synth.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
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
