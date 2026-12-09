package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.runtime.Composable
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi

/** The routine list as the Routines tab shows it (one watch, nothing else set), for the tests of its rows. */
@Composable
fun RoutineListHost(ui: BindingsUi, onButton: () -> Unit = {}, onOpen: (String) -> Unit = {}, onNew: () -> Unit = {},
    onOpenWhile: (String) -> Unit = {}, onWhileOn: (String, Boolean) -> Unit = { _, _ -> }, onBindingOn: (String, Boolean) -> Unit = { _, _ -> }) =
    RoutinesContent(RoutinesUi(), list = ui, listLinks = RoutineListLinks(button = onButton, open = onOpen, newRoutine = onNew, openWhile = onOpenWhile,
        whileOn = onWhileOn, bindingOn = onBindingOn))
