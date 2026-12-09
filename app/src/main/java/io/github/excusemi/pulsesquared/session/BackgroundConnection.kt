package io.github.excusemi.pulsesquared.session

/**
 * True while a background connection window is in progress. While it is, connecting and closing do not
 * change the screen, and refused attempts show no error. Each window is its own watch's: with several watches a
 * window of one watch never marks another watch's connection, and its end never clears another's window.
 */
object BackgroundConnection {
    /** The open background windows, by watch address (upper case; "" for a window of no named watch), with their count. */
    private val windows = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Whether any background window is open (the screens' view). Tests set it directly. */
    var active: Boolean
        get() = windows.isNotEmpty()
        set(value) {
            if (value) windows[""] = (windows[""] ?: 0) + 1 else windows.clear()
        }

    /**
     * Whether a background window of [watch] is open; null [watch]: any. A window of no named watch counts for every
     * watch, as before.
     */
    fun activeFor(watch: String?): Boolean {
        if (watch.isNullOrBlank()) return active
        return windows.containsKey(watch.uppercase()) || windows.containsKey("")
    }

    /**
     * Runs the attempts of one connection window of [watch], marked when it is a [background] one. The mark ends with
     * them, also when they end with an error or are cancelled: left on, it made every later connection a "background
     * read" (no screen, no message for the person). Only this window's own mark ends.
     */
    suspend fun <T> during(background: Boolean, watch: String? = null, attempts: suspend () -> T): T {
        val key = watch?.uppercase().orEmpty()
        if (background) windows.merge(key, 1, Int::plus)
        try {
            return attempts()
        } finally {
            if (background) windows.computeIfPresent(key) { _, n -> if (n <= 1) null else n - 1 }
        }
    }
}
