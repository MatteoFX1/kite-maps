package app.kite

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.SpokenText

/**
 * The phone's speech engine (Android's text-to-speech, Apple's speech synthesizer), turning other
 * audio down while it talks and handing it back after.
 */
expect object Speech {
    /** Gets the engine ready; [voiceMissing] says whether the phone has an English voice to speak with. */
    fun warmUp(voiceMissing: (Boolean) -> Unit)
    fun speak(text: String, urgent: Boolean)
    fun stop()
    val isSpeaking: Boolean
    /** A phone (or WhatsApp, Signal...) call is going on. */
    val onCall: Boolean
    /** A short tone before a camera warning, the way Waze does it. */
    fun chime()
    /** A warning buzz. */
    fun buzz()
    /** The phone's own page for choosing a voice. */
    fun openSettings()
    /**
     * The voices installed on the phone that speak the language Kite speaks in now, nicest first, for
     * Settings › Driving › Voice. [done] comes on the main thread; null when the phone's speech app didn't
     * start (none installed, or it took too long).
     */
    fun voices(done: (List<VoiceOption>?) -> Unit)
    /** The picked voice ([AppSettings.voiceId]) changed: use it from now on; [then] comes once it's in place. */
    fun voiceChanged(then: () -> Unit)
    /** The voice the next words would be said in (its id), for the test logs. */
    val voiceInUse: String
    /**
     * Whether the voice [id] is on the phone and speaks Kite's language now: false when it's gone (removed
     * from the phone, or a backup from another phone brought its id), null when the phone can't say yet.
     */
    fun voiceInstalled(id: String): Boolean?
}

/** One voice on the phone, for the voice list. */
data class VoiceOption(
    /** What's kept in [AppSettings.voiceId]. */
    val id: String,
    /** "Daniel", "Serena", or "Voice 2" when the speech app gives only a code. */
    val name: String,
    /** The voice's language and country in the phone's language: "English (United Kingdom)". */
    val accent: String,
    /** 0 normal, 1 enhanced, 2 premium (Apple's words; Android doesn't say). */
    val quality: Int = 0,
    /** How the Driving page names it once picked: the name, with the country when the name is just a number. */
    val label: String = name,
)

/** Kite's voice, in the driver's English. */
object Voice {
    /** Screenshot runs: never a sound. */
    var silent = false
    /**
     * The phone has nothing to speak with: no text-to-speech app, or none with an English voice.
     * GrapheneOS can come like that. The drive screen says so, instead of a drive in silence.
     */
    var missing by mutableStateOf(false)

    fun warmUp() = Speech.warmUp { missing = it }

    /** Says [text]; [urgent] cuts off whatever is being said first. */
    fun say(text: String, urgent: Boolean = false) {
        val said = SpokenText.forVoice(text)
        // Logged even when silent, so a test drive can be checked afterwards.
        // Test drives (always silent) also log which voice it would be said in; real drives skip that look-up.
        // Never on a real drive: what's said names the roads you're on.
        if (silent || DemoScript.active) klog("KiteVoice", "say: $said" + (if (app.kite.core.I18n.lang == "en") "" else " | ${app.kite.core.I18n.lang}: ${app.kite.core.I18n.spoken(said)}") +
            if (silent) " | voice: ${runCatching { Speech.voiceInUse }.getOrDefault("?")}" else "")
        if (silent) return
        Speech.speak(said, urgent)
    }

    fun stop() = Speech.stop()
    val isSpeaking: Boolean get() = Speech.isSpeaking
    val onCall: Boolean get() = Speech.onCall
    fun chime() { if (!silent) Speech.chime() }
    fun buzz() { if (!silent) Speech.buzz() }
    fun openSettings() = Speech.openSettings()

    fun installed(id: String): Boolean? = runCatching { Speech.voiceInstalled(id) }.getOrNull()

    /** The voice list for Settings. */
    fun voices(done: (List<VoiceOption>?) -> Unit) = Speech.voices(done)

    /**
     * Picks [id] (empty = Automatic) and lets it say a short sample, so the driver hears what they chose.
     * Screenshot runs stay silent: the sample is only logged.
     */
    fun pick(id: String, label: String = "") {
        AppSettings.voiceId = id
        // Kept with the language it's written in: after a language change the old name isn't shown.
        AppSettings.voiceName = if (id.isEmpty()) "" else "${app.kite.core.I18n.lang}|$label"
        Speech.voiceChanged { say("In ${Fmt.spokenDistance(300.0)}, turn left.", urgent = true) }
    }
}
