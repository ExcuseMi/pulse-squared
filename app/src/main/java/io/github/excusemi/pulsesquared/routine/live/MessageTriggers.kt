package io.github.excusemi.pulsesquared.routine.live

import android.content.Context
import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.engine.Fire
import io.github.excusemi.pulsesquared.routine.model.Params
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.store.RoutineStore

/**
 * Messages from outside as routine triggers: an ntfy message, a new email, a Kotlin plugin's notify (Home
 * Assistant's notify action). Each fires once, keyed by the message, with its words as values.
 */
object MessageTriggers {
    /** An ntfy message of the subscription [subId]. */
    fun ntfy(c: Context, subId: String, m: BuiltinMessage, keepMs: Long) {
        val now = System.currentTimeMillis()
        LiveRoutines.submit(c, "ntfy") { LiveRoutines.fire(B.NTFY, ntfyFire(subId, m, now, keepMs)) }
    }

    fun ntfyFire(subId: String, m: BuiltinMessage, now: Long, keepMs: Long) = Fire(
        "ntfy:${m.key}", now,
        mapOf(B.TOPICS to listOf(subId), B.PRIORITY to priority(m.priority)),
        mapOf("title" to m.title, "text" to m.text, "topic" to m.app),
        until = m.deadlineMs ?: (now + keepMs),
    )

    /** ntfy's priority as attrs: "high" from 4, "urgent" too at 5. */
    fun priority(p: Int): List<String> = when {
        p >= 5 -> listOf(B.HIGH, B.URGENT)
        p >= 4 -> listOf(B.HIGH)
        else -> listOf("normal")
    }

    /** A new mail of the account [accountId]: from (the sender), subject, account. */
    fun email(c: Context, accountId: String, m: BuiltinMessage, keepMs: Long) {
        val now = System.currentTimeMillis()
        LiveRoutines.submit(c, "email") { LiveRoutines.fire(B.EMAIL, emailFire(accountId, m, now, keepMs)) }
    }

    fun emailFire(accountId: String, m: BuiltinMessage, now: Long, keepMs: Long) = Fire(
        m.key, now, mapOf(B.ACCOUNTS to listOf(accountId)),
        mapOf("from" to m.title, "subject" to m.text, "account" to m.app), until = m.deadlineMs ?: (now + keepMs),
    )

    /** A Kotlin plugin's message ([provider] "plugin:<id>") for [watch]. */
    fun plugin(c: Context, provider: String, watch: String, title: String, text: String, until: Long?, causedBy: String?) {
        val now = System.currentTimeMillis()
        LiveRoutines.submit(c, provider) {
            LiveRoutines.fire(
                "$provider/${B.PLUGIN_MESSAGE}",
                Fire("$provider:$watch:$now", now, emptyMap(), mapOf("title" to title, "text" to text), until = until?.takeIf { it > now }, watch = watch, causedBy = causedBy),
            )
        }
    }

    /** Whether a routine that is on has [trigger] with [id] in its [param] (or none chosen: all). */
    fun wants(c: Context, trigger: String, param: String, id: String): Boolean = wants(RoutineStore.of(c).all.value, trigger, param, id)

    fun wants(routines: List<Routine>, trigger: String, param: String, id: String): Boolean = routines.any { r ->
        r.on && r.trigger.key == trigger && r.trigger.arg(param).let { a -> a == null || Params.ids(a).let { it.isEmpty() || id in it } }
    }
}
