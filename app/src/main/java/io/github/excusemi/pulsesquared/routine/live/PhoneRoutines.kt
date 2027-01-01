package io.github.excusemi.pulsesquared.routine.live

import io.github.excusemi.pulsesquared.notifications.AppFilter
import io.github.excusemi.pulsesquared.notifications.AppFilterPolicy
import io.github.excusemi.pulsesquared.notifications.BuzzPattern
import io.github.excusemi.pulsesquared.notifications.Who
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.Fire
import io.github.excusemi.pulsesquared.routine.engine.News
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Routine

/**
 * Phone notifications as the trigger "Notification from [apps]" (a MIRROR: posted, updated, removed). Each app chip
 * carries its own filter (people, groups, words: [AppFilter] as JSON in the chip's `filter` option). The mirror
 * layer (WatchNotifications, its kept list, ResendPlan) stays as it is; the forward step hands the notification to it
 * under its status bar key. Pure.
 */
object PhoneRoutines {
    /** The chip option holding the app's filter. */
    const val FILTER = "filter"

    /** A posted notification as a fire: its key the status bar key, tagged with its app; who and what in its values (phone only). */
    fun fire(sbnKey: String, at: Long, pkg: String, appName: String, title: String, text: String, who: Who, causedBy: String? = null, channel: String? = null,
        news: News? = null, time: Long = 0): Fire = Fire(
        key = sbnKey, at = at, attrs = mapOf(B.APPS to listOf(pkg)),
        values = buildMap {
            put("app", appName); put("title", title); put("text", text); put(PKG, pkg)
            who.sender?.let { put(SENDER, it) }
            if (who.group) put(GROUP, "1")
            who.conversation?.let { put(CONVERSATION, it) }
            if (who.named) put(NAMED, "1")
            put(WORDS, who.text)
            channel?.let { put(CHANNEL, it) }
        },
        causedBy = causedBy, news = news, time = time,
    )

    /** Whether [r]'s chip of the notification's app lets it through its people, groups and words. */
    fun accepts(r: Routine, attrs: Map<String, List<String>>, values: Map<String, String>): Boolean {
        val pkg = attrs[B.APPS]?.firstOrNull() ?: return true
        val chip = (r.trigger.arg(B.APPS) as? Arg.Refs)?.v?.firstOrNull { it.id == pkg } ?: return false
        val filter = filterOf(chip)
        if (values[CHANNEL]?.let { it in filter.off } == true) return false
        return AppFilterPolicy.skipReason(filter, whoOf(values)) == null
    }

    /** Whether a routine that is on starts on the notification [f] (its app, people, words and type; not its conditions). */
    fun taken(routines: List<Routine>, f: Fire): Boolean = pkg(f.values)?.let { p -> routines.any { it.on && startsOn(it, p) && accepts(it, f.attrs, f.values) } } == true

    private fun whoOf(values: Map<String, String>) =
        Who(values[SENDER], values[GROUP] == "1", values[CONVERSATION], values[WORDS].orEmpty(), values[NAMED] == "1")

    /** A ringing call of the phone's own as a fire of "Incoming call": [title] who calls, as the watch shows it (phone only). */
    fun call(key: String, at: Long, pkg: String, appName: String, title: String, text: String, who: Who): Fire =
        fire(key, at, pkg, appName, title, text, who).let { it.copy(attrs = emptyMap(), values = it.values + (B.CALLER to title)) }

    /** Whether [r]'s "Who" lets the call through. */
    fun acceptsCall(r: Routine, values: Map<String, String>): Boolean = AppFilterPolicy.skipReason(callersOf(r.trigger.arg(B.WHO)), whoOf(values)) == null

    /** Whose calls start a routine (its "Who"); nothing set: everyone's. */
    fun callersOf(a: Arg?): AppFilter = AppFilter.decode(Params.text(a))

    /** [f]'s people and words as a "Who"; null: everyone. */
    fun callers(f: AppFilter): Arg? = AppFilter(people = f.people, only = f.only, never = f.never).takeIf { it.filters }?.let { Arg.Scalar(it.encode()) }

    /** Whether the phone's calls start [r]. */
    fun startsOnCalls(r: Routine): Boolean = r.trigger.key == B.CALL

    /** Whether [r] starts on a phone notification: without Android's notification access it never runs. */
    fun readsNotifications(r: Routine): Boolean = r.trigger.key == B.NOTIFICATION

    /** Whether the notifications of the app [pkg] start [r]. */
    fun startsOn(r: Routine, pkg: String): Boolean = readsNotifications(r) && (r.trigger.arg(B.APPS) as? Arg.Refs)?.v.orEmpty().any { it.id == pkg }

    /** The routines that are on and forward phone notifications to [watch] (a key): the trigger and a forward step. */
    fun forwarding(routines: List<Routine>, watch: String): List<Routine> = routines.filter { r ->
        r.on && r.trigger.key == B.NOTIFICATION && r.isFor(watch) && r.steps.any { it.call.key == B.FORWARD }
    }

    /** The apps a routine that is on forwards from, on any watch. */
    fun chosenApps(routines: List<Routine>): Set<String> = routines.filter { r ->
        r.on && r.trigger.key == B.NOTIFICATION && r.steps.any { it.call.key == B.FORWARD }
    }.flatMapTo(HashSet()) { r -> (r.trigger.arg(B.APPS) as? Arg.Refs)?.v.orEmpty().map { it.id } }

    /**
     * The new link's resend as the routines decide (their conditions aside): why [pkg]'s notification with [who] stays
     * off [watch] (null: a routine forwards it), whether every routine that forwards it does so silently ([strength] of a
     * pattern id: 0), and whether it starts with the app's name: as the step with the strongest pattern says, the first
     * of equals, the one [ForwardGuard] lets through to the watch.
     */
    fun resend(routines: List<Routine>, watch: String, pkg: String, who: Who, channel: String? = null, strength: (String) -> Int): Resend {
        val f = fire("", 0, pkg, "", "", "", who, channel = channel)
        val taking = forwarding(routines, watch).filter { r ->
            (r.trigger.arg(B.APPS) as? Arg.Refs)?.v.orEmpty().any { it.id == pkg } && accepts(r, f.attrs, f.values)
        }
        if (taking.isEmpty()) return Resend(NO_ROUTINE)
        val steps = taking.flatMap { r -> r.steps.filter { it.call.key == B.FORWARD } }.map { it.call }
        fun buzzes(c: Call) = strength((c.arg(B.PATTERN) as? Arg.Scalar)?.v ?: "normal")
        val sent = steps.maxBy(::buzzes)
        return Resend(null, silent = buzzes(sent) == 0, appName = Params.switch(sent.arg(B.APP_NAME)))
    }

    /**
     * How the forward step [c] alerts (a pattern id): a call that rings ([ringing]) by its own choice ([B.CALLS]), all
     * else by [B.PATTERN]. A step from before that choice: [callsOf].
     */
    fun alertOf(c: Call, ringing: Boolean): String =
        if (ringing) Params.text(c.arg(B.CALLS)) ?: callsOf(Params.text(c.arg(B.PATTERN))) else Params.text(c.arg(B.PATTERN)) ?: BuzzPattern.NORMAL

    /** What a call did with the one choice [pattern] of before 0.1.530: it rang, and only Only in the list kept it silent. */
    fun callsOf(pattern: String?): String = if (pattern == BuzzPattern.LIST) BuzzPattern.LIST else BuzzPattern.RING

    /** What [resend] says: why not ([skip]; null: it goes), [silent] and with the app's name ([appName]). */
    data class Resend(val skip: String?, val silent: Boolean = false, val appName: Boolean = false)

    /** Why a notification stays off a watch on its new link: no routine forwards it there. */
    const val NO_ROUTINE = "no routine forwards it"

    /** The filter an app chip carries (none: everything of the app). */
    fun filterOf(chip: io.github.excusemi.pulsesquared.routine.model.Ref): AppFilter = chip.opts[FILTER]?.let(AppFilter::decode) ?: AppFilter()

    /** [chip] with [f] as its filter; an empty one is no option at all. Only people, groups, words and types are kept. */
    fun withFilter(chip: io.github.excusemi.pulsesquared.routine.model.Ref, f: AppFilter): io.github.excusemi.pulsesquared.routine.model.Ref {
        val kept = AppFilter(people = f.people, groupMode = f.groupMode, groups = f.groups, only = f.only, never = f.never, off = f.off)
        return chip.copy(opts = if (!kept.filters && kept.off.isEmpty()) chip.opts - FILTER else chip.opts + (FILTER to kept.encode()))
    }

    private const val PKG = "package"
    private const val CHANNEL = "channel"
    private const val SENDER = "sender"
    private const val GROUP = "group"
    private const val CONVERSATION = "conversation"
    private const val NAMED = "named"
    private const val WORDS = "words"

    /** The package of a fire's values. */
    fun pkg(values: Map<String, String>): String? = values[PKG]
}
