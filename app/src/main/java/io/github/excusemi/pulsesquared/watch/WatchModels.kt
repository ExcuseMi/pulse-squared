package io.github.excusemi.pulsesquared.watch

import io.github.excusemi.pulsesquared.catalog.FamilyProfile
import io.github.excusemi.pulsesquared.catalog.FamilyProfiles
import io.github.excusemi.pulsesquared.catalog.WatchVariant

/**
 * The exact model of one watch. The watch reports only its family ("CASIO GBX-H5600"); the person picks the variant
 * ([variant]) or says it is not listed. [name] is what every screen and plugin shows as the model: the picked code,
 * else the family's name without "CASIO". The person's own name for the watch (rename) is separate.
 */
data class WatchModel(val name: String, val family: FamilyProfile?, val variant: WatchVariant?, val answered: Boolean) {
    /** The family has variants and the person has not answered yet: the picker is offered. */
    val needsPick: Boolean get() = !answered && !family?.variants.isNullOrEmpty()
}

/** Resolving a stored choice against the definitions. Android-free. */
object WatchModels {
    /** Stored for "not listed": answered, no variant. */
    const val NOT_LISTED = "-"

    /** "GBX-H5600" from "CASIO GBX-H5600". */
    fun familyName(bleName: String): String = bleName.removePrefix("CASIO").trim().ifEmpty { bleName }

    /**
     * The model of a watch named [bleName] with the stored [chosen] code. A code the definitions no longer list (an
     * older or a user layer that went) falls back to the family, as answered: no crash, no new question.
     */
    fun resolve(profiles: List<FamilyProfile>, bleName: String, chosen: String?): WatchModel {
        val family = FamilyProfiles.family(profiles, bleName)
        val code = chosen?.takeIf { it.isNotBlank() && it != NOT_LISTED }
        val variant = code?.let { c -> family?.variants?.firstOrNull { it.code.equals(c, ignoreCase = true) } }
        return WatchModel(variant?.code ?: familyName(bleName), family, variant, answered = chosen != null)
    }
}

/** The picked model of each watch, in its [WatchStore] (it moves with the watch when it is paired again). */
class WatchModelStore(private val store: WatchStore) {
    fun chosen(watch: String): String? = store.get(watch, KEY)?.value

    /** [code] null: "not listed". */
    fun choose(watch: String, code: String?) = store.put(watch, KEY, code?.takeIf { it.isNotBlank() } ?: WatchModels.NOT_LISTED)

    fun forget(watch: String) = store.delete(watch, KEY)

    companion object {
        const val KEY = "watch.variant"
    }
}
