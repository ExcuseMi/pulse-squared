package io.github.excusemi.pulsesquared.notifications

/**
 * Android can bind the notification listener twice when the app is updated, and then hands over every post twice until the
 * phone or the app restarts: one alert, its delete and a silent copy on the watch. The same post (key, post time and words)
 * shortly after itself is that second copy. An app's own update carries a new post time and always passes.
 */
class PostOnce(private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    private data class Post(val postTime: Long, val words: Int, val at: Long)

    private val seen = LinkedHashMap<String, Post>()

    /** Whether the post of [key] at [postTime] with [words] (a hash, no text is kept) was handed over just before. */
    @Synchronized
    fun again(key: String, postTime: Long, words: Int): Boolean {
        val at = now()
        val old = seen.remove(key)
        seen[key] = Post(postTime, words, at)
        while (seen.size > KEPT) seen.remove(seen.keys.first())
        return old != null && old.postTime == postTime && old.words == words && at - old.at in 0..WITHIN_MS
    }

    companion object {
        const val WITHIN_MS = 2_000L
        private const val KEPT = 50

        /** A hash of what [n] says: equal for two copies of one post, which Android hands over as two objects. */
        fun words(n: android.app.Notification): Int = listOf(android.app.Notification.EXTRA_TITLE, android.app.Notification.EXTRA_TEXT,
            android.app.Notification.EXTRA_SUB_TEXT, android.app.Notification.EXTRA_BIG_TEXT).map { n.extras?.getCharSequence(it)?.toString() }.hashCode()

        /** One for the process: a second listener object sees what the first one got. */
        val shared = PostOnce()
    }
}
