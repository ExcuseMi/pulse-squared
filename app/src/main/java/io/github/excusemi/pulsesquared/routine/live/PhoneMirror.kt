package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.notifications.DndWay
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.services.RoutedNotification
import java.util.concurrent.ConcurrentHashMap
import org.avmedia.gshockapi.AppNotification

/**
 * The phone notifications on the phone now, as the watch would show them, by their status bar key: what the
 * "Forward" step hands to the mirror layer. Kept in memory only (their texts never leave the phone), dropped when
 * removed. [forwarded] tells which a routine took, so the others stay silent on a new link.
 */
object PhoneMirror {
    data class Posted(val n: AppNotification, val shown: AppNotification?, val dnd: DndWay, val at: Long) {
        /** As the delivery takes it: to [watch] (a key; [Routine.ALL]: every connected one) with [pattern]. */
        fun routed(pattern: BuzzPattern, watch: String): RoutedNotification {
            val live = io.github.excusemi.pulsesquared.watch.PerWatch.live().toList()
            val to = if (watch == Routine.ALL) live else live.filter { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) == watch }
            return RoutedNotification(n, to, to.associate { it.uppercase() to pattern }, shown, dnd)
        }
    }

    private val posted = ConcurrentHashMap<String, Posted>()
    private val taken = ConcurrentHashMap.newKeySet<String>()

    fun post(key: String, p: Posted) {
        posted[key] = p
        taken.remove(key)
        // A burst of chats never grows it without end: the oldest go first.
        if (posted.size > MAX) posted.entries.sortedBy { it.value.at }.take(posted.size - MAX).forEach { posted.remove(it.key) }
    }

    fun posted(key: String): Posted? = posted[key]
    fun removed(key: String) { posted.remove(key); taken.remove(key) }
    fun forwarded(key: String) { taken += key }
    fun wasForwarded(key: String): Boolean = key in taken

    private const val MAX = 200
}
