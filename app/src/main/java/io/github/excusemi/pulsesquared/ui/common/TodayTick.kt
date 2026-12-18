package io.github.excusemi.pulsesquared.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import java.time.LocalDate
import kotlinx.coroutines.delay

/** The clock of [rememberToday] (a test seam). */
object TodayTick {
    @Volatile var today: () -> LocalDate = LocalDate::now

    /** How often the date is looked at: a page left open over midnight moves on within this. */
    const val CHECK_MS = 60_000L
}

/**
 * Today's date that moves on at midnight while the page stays open (a view model made yesterday keeps its own "today"
 * otherwise: Sleep showed the night before last as "Last night" until the next read).
 */
@Composable
fun rememberToday(): LocalDate = produceState(TodayTick.today()) {
    while (true) {
        delay(TodayTick.CHECK_MS)
        value = TodayTick.today()
    }
}.value
