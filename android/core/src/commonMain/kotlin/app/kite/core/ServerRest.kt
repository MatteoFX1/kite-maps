package app.kite.core

/**
 * Leaves a free map server alone for a while after it says "too many requests" (HTTP 429) or
 * "busy" (502 to 504). Asking again right after busy answers made one of them shut Kite out for the
 * best part of an hour; the other mirrors answer meanwhile.
 */
class ServerRest(private val now: () -> Long = ::nowMillis) {
    private class State(var until: Long, var times: Int)
    private val lock = KLock()
    private val states = mutableMapOf<String, State>()

    fun resting(server: String): Boolean = lock.locked { (states[server]?.until ?: 0L) > now() }

    /** How long until [server] may be asked again, in milliseconds (0: now). */
    fun wait(server: String): Long = lock.locked { maxOf(0L, (states[server]?.until ?: 0L) - now()) }

    /** Notes a server's answer: [retryAfter] is its own Retry-After header, in seconds, when it sent one. */
    fun answered(server: String, code: Int, retryAfter: String? = null) = lock.locked {
        val s = states[server]
        when {
            code == 429 || code in 502..504 -> {
                val t = now()
                // Several requests out at once all come back refused: that is one refusal, not several.
                val first = s == null || s.until <= t
                val times = if (first) (s?.times ?: 0) + 1 else s!!.times
                val said = retryAfter?.trim()?.toLongOrNull()?.takeIf { it > 0 }
                // Often only "both your places are taken" for a few seconds: short at first, longer each time.
                val seconds = (said ?: (15L shl minOf(times - 1, 5))).coerceAtMost(3600)
                states[server] = State(maxOf(s?.until ?: 0L, t + seconds * 1000), times)
            }
            code in 200..299 -> states.remove(server)
        }
        Unit
    }
}
