package io.github.excusemi.pulsesquared.i18n

import io.github.excusemi.pulsesquared.i18n.StringTable.Companion.dutch
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Names the watch itself shows (in English) stay as the watch shows them in every language, so the person finds
 * them on the watch: the Custom face is "Custom", and a Dutch text about it says "Custom-wijzerplaat".
 */
class WatchNamesTest {
    /** Key, and the watch's own word the text must hold. */
    private val watchNames = mapOf(
        "catalog_opt_watch_face_custom" to "Custom",
        "catalog_set_custom_slot_title" to "Custom-wijzerplaat",
        "catalog_set_custom_slot_subtitle" to "Custom-wijzerplaat",
        "catalog_reason_shown_on_the_custom_face_pick_it_first" to "Custom-wijzerplaat",
    )

    @Test fun dutchKeepsTheWatchsOwnNames() {
        assertEquals(emptyList<String>(), watchNames.filter { (k, name) -> name !in dutch.strings[k].orEmpty() }.map { (k, _) -> "$k: ${dutch.strings[k]}" })
    }

    @Test fun noDutchTextRenamesTheCustomFace() {
        assertEquals(emptyList<String>(), dutch.strings.filterValues { it.contains("eigen wijzerplaat", ignoreCase = true) }.keys.toList())
    }
}
