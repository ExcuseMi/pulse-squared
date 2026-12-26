package io.github.excusemi.pulsesquared.ui.today

/** Layouts of Today for tests. */
object TestLayouts {
    /** Each card Today has by itself alone in its row, so big. */
    val BIG = TodayLayout(TodayCards.ALL.map { listOf(it) }, TodayCards.EXTRA.toSet())
}
