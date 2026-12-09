package io.github.excusemi.pulsesquared.update

/**
 * The quiet hint that a new version waits: a dot on App settings (and its About row) until the person has seen the
 * update row once for that version; a newer version brings it back. Pure.
 */
object UpdateHint {
    /** The dot: a downloaded build [readyCode] waits and the last version seen ([seenCode]) is older. */
    fun dot(readyCode: Int?, seenCode: Int?): Boolean = readyCode != null && (seenCode == null || readyCode > seenCode)

    /** What is stored as seen once the row shows [readyCode]: never lower than what was seen before. */
    fun seen(readyCode: Int?, seenCode: Int?): Int? = listOfNotNull(readyCode, seenCode).maxOrNull()

    private const val MAX = 120
    private val HEX = Regex("\\b[0-9a-fA-F]{64}\\b")

    /**
     * One short line of [text] (a release body in Markdown, or update.json's notes): the first paragraph that is not a
     * heading or a checksum, its list mark and emphasis dropped, up to its first sentence; null when there is none.
     */
    fun whatsNew(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val paragraph = text.replace("\r\n", "\n").split(Regex("\n\\s*\n")).asSequence()
            .map { p -> p.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") && !HEX.containsMatchIn(it) } }
            .firstOrNull { it.isNotEmpty() } ?: return null
        val first = paragraph.first()
        val item = first.startsWith("- ") || first.startsWith("* ")
        // A list: its first item only; else the paragraph as one line.
        val line = (if (item) first.drop(2) else paragraph.joinToString(" "))
            .replace("**", "").replace("__", "").replace("`", "").replace(Regex("\\s+"), " ").trim()
        if (line.isEmpty()) return null
        val sentence = Regex("^(.+?[.!?])(\\s|$)").find(line)?.groupValues?.get(1) ?: line
        return if (sentence.length <= MAX) sentence else sentence.take(MAX - 3).trimEnd() + "..."
    }
}
