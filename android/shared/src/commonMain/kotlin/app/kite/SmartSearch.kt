package app.kite

/**
 * The phone's own AI, where it has one. On iPhone that is Apple's on-device model (Apple
 * Intelligence), which only Swift can reach: the small Swift part of the app implements this and
 * hands it over at launch. Nothing typed leaves the phone this way. Android has no such part, so
 * there the wish is read by simple word rules instead.
 */
interface PhoneAiBridge {
    /** Whether the model is on this phone and ready. */
    fun available(): Boolean
    /** Asks the model; [done] gets its answer on the main thread, or null when it couldn't answer. */
    fun ask(instructions: String, prompt: String, done: (String?) -> Unit)
}

object PhoneAi {
    /** Set by the iPhone app's Swift side at launch. */
    var bridge: PhoneAiBridge? = null
    val available: Boolean get() = runCatching { bridge?.available() == true }.getOrDefault(false)
}
