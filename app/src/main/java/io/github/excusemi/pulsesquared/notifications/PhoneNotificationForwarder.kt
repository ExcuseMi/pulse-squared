package io.github.excusemi.pulsesquared.notifications

/**
 * The decision for each posted phone notification, with one App log line each (the app's name, sent or skipped and
 * why, never the text). A watch that cannot show notifications gets nothing, said once per watch session instead of
 * once per notification. The same skip of the same app within [quietMs] is not repeated (ongoing ones update often).
 */
class PhoneNotificationForwarder(
    private val settings: PhoneNotificationSettings,
    /** True when the connected watch shows app notifications (the library's model check). */
    private val supported: () -> Boolean,
    private val watch: () -> String,
    /** Android's notification access is granted; without it nothing is sent. */
    private val access: () -> Boolean,
    private val log: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val quietMs: Long = 60_000L,
    /** Each decision: the app's name and why it was skipped (null: sent). The app makes it an event ([decisionEvent]). */
    private val decided: (appName: String, skipped: String?) -> Unit = { app, why ->
        log(if (why == null) "Phone notification from $app: sent" else "Phone notification from $app: skipped ($why)")
    },
    /** The phone's time zone: the weekend is by its wall clock. */
    private val zone: () -> java.time.ZoneId = { java.time.ZoneId.systemDefault() },
    /** Each decision for one named watch (several watches): the app makes it that watch's event. Null: [decided]. */
    private val decidedFor: ((appName: String, skipped: String?, watch: String) -> Unit)? = null,
    /**
     * The phone apps' "Only when" rule of a watch key ([io.github.excusemi.pulsesquared.conditions.WhenFeature.NOTIFICATIONS]):
     * why it holds them back now ("not when Do Not Disturb"), null while it lets them through.
     */
    private val rule: (watch: String) -> String? = { null },
    /** The chosen app's own "Only when" rule on a watch: why it holds the app back now, null while it lets it through. */
    private val appRule: (watch: String, packageName: String) -> String? = { _, _ -> null },
    /** The phone is in use now: its screen is on and unlocked. */
    private val inUse: () -> Boolean = { false },
) {
    /** The watches told "cannot show them" this session (keys): each is told once. */
    private val toldUnsupported = HashSet<String>()
    private val lastSkip = HashMap<String, Long>()

    /** True when [n] from [appName] goes to the watch now (one watch at a time: the connected one). */
    @Synchronized
    fun decide(n: PostedNotification, appName: String, ownPackage: String): Boolean =
        decideFor(n, appName, ownPackage, watch(), supported(), label = null)

    /**
     * Several watches: the watches of [live] (addresses) that take [n] now, each by its own setting ([keyOf] its key)
     * and whether it shows notifications on its own link ([shows]). Which watch the screens show plays no part.
     */
    fun route(
        n: PostedNotification, appName: String, ownPackage: String, live: Collection<String>,
        keyOf: (String) -> String, shows: (String) -> Boolean, label: (String) -> String = { it },
    ): List<String> = live.filter { a -> decideFor(n, appName, ownPackage, keyOf(a), shows(a), label(a)) }

    /**
     * True when [n] from [appName] goes to the watch with key [w] (named [label] in the lines; null one watch at a
     * time) now: that watch's own setting decides, and [shows] is whether that watch shows notifications on its link.
     */
    @Synchronized
    fun decideFor(n: PostedNotification, appName: String, ownPackage: String, w: String, shows: Boolean, label: String?): Boolean {
        val one = this.decided
        val decided: (String, String?) -> Unit = { app, why ->
            val each = decidedFor
            if (label != null && each != null) each(app, why, w) else one(app, why)
        }
        if (!shows) {
            if (toldUnsupported.add(w)) {
                log("Phone notifications: ${label ?: "the connected watch"} cannot show them, none are sent to it")
            }
            return false
        }
        toldUnsupported.remove(w)
        val now = clock()
        val local = java.time.Instant.ofEpochMilli(now).atZone(zone()).toLocalDateTime()
        val why = skipReasonNow(n, ownPackage, w)
        if (why == null) {
            decided(appName, null)
            return true
        }
        if (why == PhoneNotificationPolicy.QUIET_WEEKEND || why == PhoneNotificationPolicy.QUIET_HOLIDAY) {
            // One line per app and weekend or holiday, not per message; the notification itself stays on the phone.
            val weekend = settings.quietAt(w, local)?.window.orEmpty()
            if (settings.quietTold(w, n.packageName) != weekend) {
                settings.setQuietTold(w, n.packageName, weekend)
                decided(appName, why)
            }
            return false
        }
        val key = "$w|${n.packageName}|$why"
        val last = lastSkip[key]
        if (last == null || now - last >= quietMs) {
            lastSkip[key] = now
            decided(appName, why)
        }
        return false
    }

    /**
     * Why the watch with key [w] leaves [n] out now (its setting, filters and rules); null: it takes it. No log line.
     * [useInUse] false: "Not while I use the phone" plays no part (the silent sending again after a new link).
     */
    fun skipReasonNow(n: PostedNotification, ownPackage: String, w: String, useInUse: Boolean = true): String? {
        val local = java.time.Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDateTime()
        return settings.skipReason(w, n, ownPackage, access(), local, useInUse && runCatching { inUse() }.getOrDefault(false))
            // Paused from Watch controls: not sent, also not when the pause ends; the notification stays on the phone.
            ?: NotificationPause.reason()
            ?: runCatching { rule(w) }.getOrNull()?.let { "${PhoneNotificationPolicy.RULE}: $it" }
            ?: runCatching { appRule(w, n.packageName) }.getOrNull()?.let { "${PhoneNotificationPolicy.APP_RULE}: $it" }
    }

    /** True when [n]'s buzz pattern on the watch with key [w] is Silent. Not counted in the app's limit. */
    fun silentFor(n: PostedNotification, w: String): Boolean =
        settings.patterns.get(settings.filter(w, n.packageName).styleFor(n.channel, n.who.sender)).silent

    private val limiter = BuzzLimiter(clock)

    /**
     * How the watch with key [w] buzzes for [n], which it takes: its buzz pattern (Silent past the app's "at most N per
     * X minutes"). One App log line for each that goes silently by the limit, without its text. Call once per notification.
     */
    @Synchronized
    fun pattern(n: PostedNotification, appName: String, w: String, label: String? = null): BuzzPattern {
        val f = settings.filter(w, n.packageName)
        // The person's pattern, else the type's, else the app's, else Normal.
        val p = settings.patterns.get(f.styleFor(n.channel, n.who.sender))
        // A silent one never buzzes: not counted in the limit.
        if (p.silent) return p
        if (!limiter.allow("$w|${n.packageName}", f)) {
            log("Phone notification from $appName: sent silently (at most ${f.limitCount} buzzing per ${f.limitMinutes} min)${label?.let { " [$it]" }.orEmpty()}")
            return p.copy(count = 0)
        }
        return p
    }

    /** A new session of the watch [address] (null: any): a watch without notifications is told about once more. */
    @Synchronized
    fun newSession(address: String? = null) {
        // No watch named: every watch is told again.
        if (address.isNullOrBlank()) toldUnsupported.clear()
        else toldUnsupported.remove(io.github.excusemi.pulsesquared.watch.WatchIds.of(address))
    }

    companion object {
        /** A decision as the phone's event: which app (never the text), sent or skipped and why. Its words are the App log line. */
        fun decisionEvent(appName: String, skipped: String?) = decisionEvent(appName, skipped, null)

        /** [decisionEvent] of the watch with key [watch] (several watches: one decision per watch). */
        fun decisionEvent(appName: String, skipped: String?, watch: String?) {
            val f = LinkedHashMap<String, io.github.excusemi.pulsesquared.events.EventField>()
            f[io.github.excusemi.pulsesquared.log.EventText.APP] = io.github.excusemi.pulsesquared.events.EventField(appName)
            f[io.github.excusemi.pulsesquared.log.EventText.ROUTED] = io.github.excusemi.pulsesquared.events.EventField(
                if (skipped == null) io.github.excusemi.pulsesquared.log.EventText.SENT else io.github.excusemi.pulsesquared.log.EventText.SKIPPED,
            )
            skipped?.let { f[io.github.excusemi.pulsesquared.log.EventText.SKIP_REASON] = io.github.excusemi.pulsesquared.events.EventField(it) }
            io.github.excusemi.pulsesquared.events.Events.emit(
                io.github.excusemi.pulsesquared.events.EventKind.PHONE_NOTIFICATION_RECEIVED, io.github.excusemi.pulsesquared.events.Actor.phone(), f,
                watch = watch,
            )
        }

        /**
         * The connected watch shows phone notifications: its model has them and [serviceFound] (it lists the notification
         * characteristic, which an OCW-S7000 does without showing any). Null [serviceFound] (the link's characteristics
         * not discovered yet, a reconnect) leaves it to the model: a GBX-H5600 was told "cannot show them" in that gap.
         */
        fun watchShows(serviceFound: Boolean?): Boolean =
            io.github.excusemi.pulsesquared.data.repository.Watches.current()?.showsAppNotifications(serviceFound) == true
    }
}

/**
 * Android's notification access for the app. With it off (often lost with the old companion association after a
 * re-pair) no phone notification reaches the app, so the watch list and Settings warn, and the App log says it once.
 */
class NotificationAccessCheck(private val granted: () -> Boolean, private val log: (String) -> Unit) {
    @Volatile private var told = false

    /** The warning to show, or null when access is on or phone notifications are off. */
    fun warning(on: Boolean): String? {
        if (!on || granted()) {
            told = false
            return null
        }
        if (!told) {
            told = true
            log("Phone notifications: Android's notification access for this app is off, no phone notification reaches the watch")
        }
        return WARNING
    }

    companion object {
        const val WARNING = "Notification access is off: phone notifications cannot reach the watch. Turn it on for this app in Android settings."
    }
}
