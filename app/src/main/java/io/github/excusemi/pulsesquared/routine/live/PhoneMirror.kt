package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.notifications.DndWay
import io.github.excusemi.pulsesquared.notifications.PhoneNotificationDelivery
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.services.RoutedNotification
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Deferred
import org.avmedia.gshockapi.AppNotification

/**
 * The phone notifications on the phone now, as the watch would show them, by their status bar key: what the
 * "Forward" step hands to the mirror layer. Kept in memory only (their texts never leave the phone), dropped when
 * removed. [forwarded] tells which a routine took and how far it got ([Way]), so the others stay silent on a new link.
 */
object PhoneMirror {
    /** [named]: [shown] with the app's name in front, for a forward step that asks for it. */
    data class Posted(val n: AppNotification, val shown: AppNotification?, val dnd: DndWay, val at: Long, val named: AppNotification? = shown) {
        /** As the delivery takes it: to [watch] (a key; [Routine.ALL]: every connected one) with [pattern], with the app's name when [appName]. */
        fun routed(pattern: BuzzPattern, watch: String, appName: Boolean = false): RoutedNotification {
            val live = io.github.excusemi.pulsesquared.watch.PerWatch.live().toList()
            val to = if (watch == Routine.ALL) live else live.filter { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) == watch }
            return RoutedNotification(n, to, to.associate { it.uppercase() to pattern }, if (appName) named else shown, dnd)
        }
    }

    /** How far a forwarded notification got, the least first. */
    enum class Way {
        /** A call with no watch connected: it is over by the next link and never sent. */
        NOT_SENT,
        /** No watch connected: the next link sends it if it is still on the phone ([io.github.excusemi.pulsesquared.notifications.ResendPlan]). */
        WAITS,
        /** Handed to the connected watches. */
        SENT;

        companion object {
            /** The way of [n] forwarded to [watches] connected watches. Pure. */
            fun of(n: AppNotification, watches: Int): Way = when {
                watches > 0 -> SENT
                io.github.excusemi.pulsesquared.notifications.WatchNotificationRules.kept(n) -> WAITS
                else -> NOT_SENT
            }
        }
    }

    private val posted = ConcurrentHashMap<String, Posted>()
    /** [way] and the post it is of ([Posted.at]); [silentUpdate]: only the entry on the watch was updated, without an alert; [ends]: how its sends end. */
    private data class Taken(val way: Way, val at: Long?, val silentUpdate: Boolean,
        val ends: List<Deferred<PhoneNotificationDelivery.End>> = emptyList())

    private val taken = ConcurrentHashMap<String, Taken>()

    fun post(key: String, p: Posted) {
        posted[key] = p
        taken.remove(key)
        // A burst of chats never grows it without end: the oldest go first.
        if (posted.size > MAX) posted.entries.sortedBy { it.value.at }.take(posted.size - MAX).forEach { posted.remove(it.key) }
    }

    fun posted(key: String): Posted? = posted[key]
    fun removed(key: String) { posted.remove(key); taken.remove(key) }
    /**
     * A routine forwarded [key]; of two routines (one for a watch that is away) the one that got further counts. A new
     * post of the same key (a chat's next message) starts over: the last one's way says nothing of it.
     */
    fun forwarded(key: String, way: Way, silentUpdate: Boolean = false, end: Deferred<PhoneNotificationDelivery.End>? = null) {
        taken.merge(key, Taken(way, posted[key]?.at, silentUpdate, listOfNotNull(end))) { a, b ->
            if (a.at == b.at) Taken(maxOf(a.way, b.way), b.at, a.silentUpdate && b.silentUpdate, a.ends + b.ends) else b
        }
    }
    /** How far [key] got; null: no routine took it. */
    fun wayOf(key: String): Way? = taken[key]?.way
    /** How the sends of [key]'s last post end, one of each routine that handed it to a watch. */
    fun endsOf(key: String): List<Deferred<PhoneNotificationDelivery.End>> = taken[key]?.ends.orEmpty()
    /** [key] reached a watch. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun reached(key: String): Boolean = endsOf(key).any { it.isCompleted && it.getCompletionExceptionOrNull() == null && it.getCompleted() == PhoneNotificationDelivery.End.SENT }
    /** Every routine that took [key]'s last post only updated its entry on the watch, without an alert. */
    fun silentUpdateOnly(key: String): Boolean = taken[key]?.silentUpdate == true

    private const val MAX = 200
}
