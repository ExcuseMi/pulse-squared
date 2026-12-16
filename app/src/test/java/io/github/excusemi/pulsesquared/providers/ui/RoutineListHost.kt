package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi

/** The routine list as the Routines tab shows it (one watch, nothing else set), for the tests of its rows. */
@Composable
fun RoutineListHost(ui: WhileListUi, onOpenWhile: (String) -> Unit = {}, onWhileOn: (String, Boolean) -> Unit = { _, _ -> }) =
    RoutinesContent(RoutinesUi(), list = ui, listLinks = RoutineListLinks(openWhile = onOpenWhile, whileOn = onWhileOn))
