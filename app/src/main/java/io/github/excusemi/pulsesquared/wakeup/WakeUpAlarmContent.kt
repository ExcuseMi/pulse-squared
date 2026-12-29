package io.github.excusemi.pulsesquared.wakeup

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.SwButton
import io.github.excusemi.pulsesquared.ui.design.SwFrame
import io.github.excusemi.pulsesquared.ui.design.swBottomInset
import java.time.ZonedDateTime

/** The ringing screen: the clock, the alarm's time, what the proof still needs, and Snooze while there are snoozes left. */
@Composable
fun WakeUpAlarmContent(
    state: WakeState.Ringing,
    time: String,
    watchConnected: Boolean = true,
    now: ZonedDateTime? = null,
    onSum: (Int) -> Unit = {},
    onSnooze: () -> Unit = {},
    onTurnOff: () -> Unit = {},
) {
    // The frame keeps the screen clear of the status bar and the cut-outs; the page ends above the keyboard (the sum's
    // answer) and the navigation bar (the safe drawing bottom holds both), and scrolls.
    SwFrame {
        Column(
            Modifier.fillMaxSize().swBottomInset()
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            WakeUpClock(now)
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(if (state.stillInBed) R.string.wakeup_still_in_bed else R.string.wakeup_title),
                style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface,
            )
            Text(time, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.stillInBed) {
                Text(stringResource(R.string.wakeup_still_in_bed_text), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.large).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { ProofPart(state.proof, watchConnected, onSum) }
            if (!state.stillInBed && state.snoozesLeft > 0) {
                // The count after this snooze: the same number the log gives once it is taken ([CheckLog]).
                val after = snoozesAfterThis(state.snoozesLeft)
                SwButton(
                    if (after == 0) stringResource(R.string.wakeup_snooze_last, WakeUpMachine.SNOOZE.toMinutes())
                    else pluralStringResource(R.plurals.wakeup_snooze_left, after, WakeUpMachine.SNOOZE.toMinutes(), after),
                    onClick = onSnooze, modifier = Modifier.fillMaxWidth().testTag("wakeup:snooze"),
                )
            } else if (!state.stillInBed) {
                Text(stringResource(R.string.wakeup_no_snooze), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(24.dp))
            HoldToTurnOff(onTurnOff)
        }
    }
}

/** How many snoozes are left once the one on the button is taken (the machine counts the one about to be used). */
internal fun snoozesAfterThis(snoozesLeft: Int): Int = (snoozesLeft - 1).coerceAtLeast(0)

/**
 * The awake check's question under the clock: "Are you awake?"; the alarm starts again at [until] without an answer.
 * [alarm]: the question at that alarm's time instead, which can only be answered.
 */
@Composable
fun AwakeAskContent(until: String, alarm: String? = null, now: ZonedDateTime? = null, onAwake: () -> Unit = {}, onNoMoreAsks: () -> Unit = {}) {
    SwFrame {
        // Above the navigation bar, as the ringing screen.
        Column(
            Modifier.fillMaxSize().swBottomInset().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            WakeUpClock(now)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.wakeup_awake_ask), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(if (alarm != null) stringResource(R.string.wakeup_ask_up_text, alarm, until) else stringResource(R.string.wakeup_awake_ask_text, until), style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            SwButton(stringResource(R.string.wakeup_awake_yes), onClick = onAwake, modifier = Modifier.fillMaxWidth().testTag("wakeup:awake"), kind = ButtonKind.FILLED)
            if (alarm == null) SwButton(stringResource(R.string.wakeup_awake_no_more), onClick = onNoMoreAsks, modifier = Modifier.fillMaxWidth().testTag("wakeup:no-more-asks"), kind = ButtonKind.TEXT)
        }
    }
}

/**
 * The watch buzzes, the phone is silent ([WakeState.Buzzing]): the alarm's time, what happens next ([note]) and Stop.
 * [again]: it buzzes again after "Are you awake?" went unanswered; "I'm awake" comes first then (a late answer), and
 * Stop only stops this buzz, the check goes on. Before, the page closed at once in this phase and a tap on its
 * notification opened the settings page: no way to answer or stop on the phone (morning 12-19).
 */
@Composable
fun WakeUpBuzzContent(time: String, note: String, again: Boolean, now: ZonedDateTime? = null, onAwake: () -> Unit = {}, onStop: () -> Unit = {}) {
    SwFrame {
        Column(
            Modifier.fillMaxSize().swBottomInset().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            WakeUpClock(now)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(if (again) R.string.wakeup_awake_ask else R.string.wakeup_title), style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface)
            if (!again) Text(time, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (again) Text(stringResource(R.string.wakeup_buzz_again), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(note, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Stop on the buzz after an unanswered question stops this buzz only: the check asks again later.
            if (again) Text(stringResource(R.string.wakeup_buzz_stop_again), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            if (again) SwButton(stringResource(R.string.wakeup_awake_yes), onClick = onAwake, modifier = Modifier.fillMaxWidth().testTag("wakeup:awake"), kind = ButtonKind.FILLED)
            SwButton(stringResource(R.string.wakeup_stop), onClick = onStop, modifier = Modifier.fillMaxWidth().testTag("wakeup:stop"),
                kind = if (again) ButtonKind.OUTLINED else ButtonKind.FILLED)
        }
    }
}

/** The way out when the proof cannot be done: held for [TURN_OFF_HOLD_MS] (a tap in your sleep does nothing). */
@Composable
private fun HoldToTurnOff(onTurnOff: () -> Unit) {
    var held by remember { mutableStateOf(0f) }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxWidth().testTag("wakeup:turnoff").pointerInput(Unit) {
            detectTapGestures(onPress = {
                val job = scope.launch {
                    val start = System.currentTimeMillis()
                    while (true) {
                        held = ((System.currentTimeMillis() - start) / TURN_OFF_HOLD_MS.toFloat()).coerceAtMost(1f)
                        if (held >= 1f) { onTurnOff(); break }
                        delay(50)
                    }
                }
                tryAwaitRelease()
                job.cancel()
                held = 0f
            })
        }.padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.wakeup_turn_off_hold), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (held > 0f) LinearProgressIndicator(progress = { held }, modifier = Modifier.fillMaxWidth())
    }
}

private const val TURN_OFF_HOLD_MS = 5_000L

@Composable
private fun ProofPart(proof: WakeUpProof, watchConnected: Boolean, onSum: (Int) -> Unit) {
    val body = MaterialTheme.typography.bodyLarge
    when (proof) {
        is WakeUpProof.Steps -> {
            Text(stringResource(R.string.wakeup_proof_steps_do), style = body, textAlign = TextAlign.Center)
            Text(pluralStringResource(R.plurals.wakeup_steps_progress, proof.needed, proof.count, proof.needed), style = MaterialTheme.typography.titleLarge)
            LinearProgressIndicator(progress = { proof.count / proof.needed.toFloat() }, modifier = Modifier.fillMaxWidth())
        }
        is WakeUpProof.Upright -> {
            Text(stringResource(R.string.wakeup_proof_upright_do), style = body, textAlign = TextAlign.Center)
            val held = (proof.heldMs / 1000).toInt()
            val total = WakeUpProof.Upright.HOLD.seconds.toInt()
            Text(stringResource(R.string.wakeup_upright_progress, held, total), style = MaterialTheme.typography.titleLarge)
            LinearProgressIndicator(progress = { held / total.toFloat() }, modifier = Modifier.fillMaxWidth())
        }
        is WakeUpProof.WatchButton -> {
            Text(pluralStringResource(R.plurals.wakeup_proof_watch_do, proof.needed, proof.needed), style = body, textAlign = TextAlign.Center)
            Text(stringResource(R.string.wakeup_watch_progress, proof.count, proof.needed), style = MaterialTheme.typography.titleLarge)
            LinearProgressIndicator(progress = { proof.count / proof.needed.toFloat() }, modifier = Modifier.fillMaxWidth())
            if (!watchConnected) io.github.excusemi.pulsesquared.ui.design.ProblemText(stringResource(R.string.wakeup_watch_lost))
        }
        is WakeUpProof.Sum -> {
            var answer by remember(proof.a, proof.b) { mutableStateOf("") }
            val submit = { answer.toIntOrNull()?.let(onSum); Unit }
            // With the keyboard up the answer and Check stay above it: the first tap on Check is never lost under the keyboard.
            val answerPart = remember { BringIntoViewRequester() }
            // Keyed on the keyboard's height: it grows over several frames, each step brings them up again, after its layout.
            val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
            LaunchedEffect(keyboard) {
                if (keyboard > 0) {
                    androidx.compose.runtime.withFrameNanos { }
                    answerPart.bringIntoView()
                }
            }
            Text(stringResource(R.string.wakeup_sum, proof.a, proof.b), style = MaterialTheme.typography.headlineSmall)
            Column(Modifier.fillMaxWidth().bringIntoViewRequester(answerPart), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = answer,
                onValueChange = { answer = it.filter(Char::isDigit).take(4) },
                label = { Text(stringResource(R.string.wakeup_answer)) },
                isError = proof.wrong,
                supportingText = if (proof.wrong) { { Text(stringResource(R.string.wakeup_sum_wrong)) } } else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("wakeup:answer"),
            )
            SwButton(stringResource(R.string.wakeup_check_answer), onClick = submit, modifier = Modifier.fillMaxWidth().testTag("wakeup:check"), kind = ButtonKind.FILLED)
            }
        }
    }
}
