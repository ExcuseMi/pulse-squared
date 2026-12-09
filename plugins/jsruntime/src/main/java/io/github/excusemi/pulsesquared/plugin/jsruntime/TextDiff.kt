package io.github.excusemi.pulsesquared.plugin.jsruntime

/** One file's change: [lines] in unified style ("+ added", "- removed", "  same"), only the changed parts with 2 lines around them. */
data class FileDiff(val file: String, val added: Int, val removed: Int, val lines: List<String>)

/** A line diff (longest common subsequence) of two texts. Files are small ([PluginTree.MAX_PLUGIN_BYTES]). */
object TextDiff {
    private const val CONTEXT = 2
    private const val MAX_LINES = 1_200

    fun diff(file: String, old: String?, new: String?): FileDiff? {
        if (old == new) return null
        val a = old?.lines().orEmpty()
        val b = new?.lines().orEmpty()
        if (a.size > MAX_LINES || b.size > MAX_LINES) return FileDiff(file, b.size, a.size, listOf("(too long to compare line by line: ${b.size} lines)"))
        // lcs[i][j]: the common length of a[i..] and b[j..].
        val lcs = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) lcs[i][j] = if (a[i] == b[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        val all = mutableListOf<Pair<Char, String>>()
        var i = 0; var j = 0
        while (i < a.size || j < b.size) {
            when {
                i < a.size && j < b.size && a[i] == b[j] -> { all += ' ' to a[i]; i++; j++ }
                j < b.size && (i == a.size || lcs[i][j + 1] >= lcs[i + 1][j]) -> { all += '+' to b[j]; j++ }
                else -> { all += '-' to a[i]; i++ }
            }
        }
        val keep = BooleanArray(all.size)
        all.forEachIndexed { k, (c, _) -> if (c != ' ') for (x in maxOf(0, k - CONTEXT)..minOf(all.size - 1, k + CONTEXT)) keep[x] = true }
        val out = mutableListOf<String>()
        var gap = false
        all.forEachIndexed { k, (c, l) ->
            if (keep[k]) { if (gap && out.isNotEmpty()) out += "  ..."; gap = false; out += "$c $l" } else gap = true
        }
        return FileDiff(file, all.count { it.first == '+' }, all.count { it.first == '-' }, out)
    }
}
