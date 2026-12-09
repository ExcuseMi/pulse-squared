package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.ui.catalog.LocalOpenRoutine
import io.github.excusemi.pulsesquared.ui.routines.LocalRoutineButton
import io.github.excusemi.pulsesquared.ui.routines.RoutineButtonContent
import io.github.excusemi.pulsesquared.ui.routines.RoutineSectionUi
import io.github.excusemi.pulsesquared.ui.routines.RoutineSubject

/** The setting rows' routine buttons as the app gives them, from fixed routines ([owners] per subject); [opened] gets a routine's id. */
@Composable
fun WithRoutineButtons(owners: Map<RoutineSubject, WhileRoutine?> = emptyMap(), opened: (String) -> Unit = {}, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalRoutineButton provides { s -> RoutineButtonContent(RoutineSectionUi(s, true, owners[s]), opened) },
        LocalOpenRoutine provides opened,
    ) { content() }
}
