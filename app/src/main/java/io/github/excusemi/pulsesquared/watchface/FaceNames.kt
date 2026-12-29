package io.github.excusemi.pulsesquared.watchface

/**
 * A watch face's name as every screen says it: the face's word, and for the Custom face what it shows, its items in
 * the watch's order ("Custom (Steps, heart rate)"). Items not read yet: the bare word ("Custom"), never a guess.
 * Pure: the words come from the caller in the app's language; [WITH_ITEMS] is the English of [WITH_ITEMS_KEY]
 * (strings_recent.xml), the one pattern for both.
 */
object FaceNames {
    const val FACE = "watch_face"
    const val ITEM = "custom_slot"
    const val CUSTOM = "custom"

    const val WITH_ITEMS_KEY = "recent_face_with_items"
    const val WITH_ITEMS = "%1\$s (%2\$s)"

    /**
     * The name of [face] (a watch_face value) said as [faceWord]; on the Custom face with [itemWords] (in the watch's
     * order, each as its choice says it) in [withItems] (the pattern of [WITH_ITEMS_KEY] in the app's language). The
     * items after the first start lower case, as in a sentence.
     */
    fun name(face: String?, faceWord: String, itemWords: List<String>, withItems: String = WITH_ITEMS, locale: java.util.Locale = java.util.Locale.ENGLISH): String {
        val items = itemWords.filter { it.isNotBlank() }
        if (face != CUSTOM || items.isEmpty()) return faceWord
        val said = items.mapIndexed { i, w -> if (i == 0) w else io.github.excusemi.pulsesquared.i18n.MidSentence.first(w, locale) }.joinToString(", ")
        return String.format(withItems, faceWord, said)
    }
}
