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
    private val FORGET = 600_000L

    fun resting(server: String): Boolean = lock.locked { (states[server]?.until ?: 0L) > now() }

    /** How long until [server] may be asked again, in milliseconds (0: now). */
    fun wait(server: String): Long = lock.locked { maxOf(0L, (states[server]?.until ?: 0L) - now()) }

    /** How long until the first of the resting [servers] may be asked again, in milliseconds (0: none rest). */
    fun soonest(servers: List<String>): Long = servers.map(::wait).filter { it > 0 }.minOrNull() ?: 0L

    /** Notes a server's answer: [retryAfter] is its own Retry-After header, in seconds, when it sent one. */
    fun answered(server: String, code: Int, retryAfter: String? = null) = lock.locked {
        val s = states[server]
        when {
            code == 429 || code in 502..504 -> {
                val t = now()
                // Several requests out at once all come back refused: that is one refusal, not several.
                val first = s == null || s.until <= t
                // Refused a good while ago: that busy spell is over, so it counts from the start again.
                val before = s?.times?.takeIf { t - s.until < FORGET } ?: 0
                val times = if (first) before + 1 else s!!.times
                val said = retryAfter?.trim()?.toLongOrNull()?.takeIf { it > 0 }
                // Often only "both your places are taken" for a few seconds: short at first, longer each time,
                // but never long on Kite's own guess: every road question waits on these few servers.
                val seconds = (said ?: (15L shl minOf(times - 1, 3))).coerceAtMost(3600)
                states[server] = State(maxOf(s?.until ?: 0L, t + seconds * 1000), times)
            }
            code in 200..299 -> states.remove(server)
        }
        Unit
    }
}
