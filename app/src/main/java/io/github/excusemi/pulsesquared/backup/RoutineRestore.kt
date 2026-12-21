package io.github.excusemi.pulsesquared.backup

import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineJson

/**
 * What a backup's routines do on a restore. A backup is the whole set: the routines it reads take the place of the
 * ones here. A file whose routines read as none (another format, no migrations before the first release) never
 * wipes the ones here: they stay. Pure.
 */
object RoutineRestore {
    /**
     * [inFile]: routine entries the file holds (any format); [read]: those that read, their watch moved to the watch
     * linked here; [sensitive]: some hold message recipients or web links with keys (they come along).
     */
    data class Plan(val inFile: Int, val read: List<Routine>, val sensitive: Boolean) {
        /** None of the file's routines reads (another format, or not JSON; an export never writes an empty set): the ones here stay. */
        val keepHere: Boolean get() = read.isEmpty()
        val unread: Int get() = (inFile - read.size).coerceAtLeast(0)
    }

    /** The plan for the file's routines [text] (null: the file has none, nothing changes); [ids] the file's watch ids linked here. */
    fun plan(text: String?, ids: Map<String, String> = emptyMap()): Plan? {
        if (text == null) return null
        // A damaged file ("v" not a number, "routines" not a list, ...) does not read: the routines here stay.
        return runCatching {
            val read = RoutineJson.decode(text).map { r -> ids[r.watch]?.let { r.copy(watch = it) } ?: r }
            Plan(entries(text), read, read.any(::sensitive))
        }.getOrElse { Plan(entries(text), emptyList(), false) }
    }

    /**
     * The entry an export adds to its manifest's left-out list when [routines] hold recipients or keyed links: they are
     * in the file, not left out. Never a secret to enter again ([reenter] leaves it out).
     */
    const val INCLUDED = "routines: message recipients and keyed links included"

    /** Whether [routines] (as the export writes them) hold message recipients or keyed links. */
    fun sensitive(routines: List<Routine>): Boolean = runCatching { routines.any(::sensitive) }.getOrDefault(false)

    /** The left-out entries that are secrets to enter again (without [INCLUDED]). */
    fun reenter(leftOut: List<String>): List<String> = leftOut.filter { it != INCLUDED }

    /** The routine entries of [text] whatever its version; 0 when it does not read as the routines' shape. */
    fun entries(text: String): Int = runCatching {
        JsonParser.parseString(text).asJsonObject.getAsJsonArray("routines")?.size() ?: 0
    }.getOrDefault(0)

    /**
     * A routine that holds what a backup's own rules call personal or secret: a Send a message step with a recipient
     * (a phone number, an e-mail address, a chat id, a web link), or any value [ExportRules.isSecret] flags.
     */
    fun sensitive(r: Routine): Boolean {
        val calls = listOf(r.trigger) + r.conditions.map { it.call } + r.steps.map { it.call }
        if (r.steps.any { it.call.id == AutomationsProvider.SEND && it.call.arg(MessageStep.TO)?.texts.orEmpty().any(String::isNotBlank) }) return true
        return calls.any { c -> c.args.any { (k, a) -> a.texts.any { v -> v.isNotBlank() && ExportRules.isSecret("routine.$k", v) } } }
    }

    /** The App log's words for [p] (English, counts only). */
    fun logLine(p: Plan?): String = when {
        p == null -> "no routines in the file"
        p.keepHere -> "the file's ${p.inFile} routines do not read (another format): the routines here kept"
        else -> "${p.read.size} routines" + (if (p.unread > 0) " (${p.unread} left out: they do not read)" else "") +
            (if (p.sensitive) ", with message recipients or links in them" else "")
    }
}
