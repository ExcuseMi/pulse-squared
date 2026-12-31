package io.github.excusemi.pulsesquared.ui.sleep

import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.insights.InsightText
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.Metric
import io.github.excusemi.pulsesquared.ui.design.SectionLabel
import io.github.excusemi.pulsesquared.ui.design.SwCard

/**
 * "Recovery" under the night: one verdict ([VerdictModel]: the watch's status or the app's readiness) with the readiness's why, the nervous system's charge on its -10 to +10 scale, the
 * night's values against their usual ones, the sleep feedback, and the day's three tips. Each part only with a valid value;
 * nothing at all while the watch has sent none ([RecoveryModel.of]).
 */
@Composable
fun RecoveryCard(n: NightRow, isLast: Boolean, readiness: ReadinessLoad = ReadinessLoad.Done(null),
    /** Today's form: the verdict, the nervous system and the heart rate variability; a tap opens the night. */
    onOpen: (() -> Unit)? = null,
    /** The day's three tips under the values. */
    tips: Boolean = true) {
    val r = RecoveryModel.of(n)
    val ready = (readiness as? ReadinessLoad.Done)?.result?.takeIf { it !is ReadinessResult.NoNight }
    val verdict = VerdictModel.of(r, ready)
    androidx.compose.runtime.LaunchedEffect(n.date, verdict) { verdict?.let { VerdictModel.logChoice(n.date, it, r, ready) } }
    // Nothing of the watch and the readiness still being read: the card holds its place with the reading line.
    if (r == null && readiness !is ReadinessLoad.Loading && ready == null) return
    val locale = LocalConfiguration.current.locales[0]
    val c = Sw.colors.sleep
    val text = InsightText(io.github.excusemi.pulsesquared.ui.recent.recentWords(), locale)
    SwCard(Modifier.testTag("sleep-recovery"), onClick = onOpen) {
        SectionLabel(stringResource(R.string.recovery_title), dot = c, icon = Icons.Filled.SelfImprovement.takeIf { onOpen != null })
        // One verdict of the night: the watch's status or the app's readiness, whichever is based on more data.
        val step = verdict?.let { RecoverySteps.of(it, n) }
        val label: @Composable (VerdictSource) -> Unit = { source ->
            Text(stringResource(if (source == VerdictSource.WATCH) R.string.recovery_status_label else R.string.recovery_verdict_app),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = if (step != null) TextAlign.Center else null,
                modifier = Modifier.testTag("sleep-verdict-label"))
        }
        // The charge and the sleep's feedback stand beside the ring, as on the watch; under it with a large font.
        val beside = step != null && LocalDensity.current.fontScale <= LARGE_FONT
        val ans: @Composable () -> Unit = {
            if (r != null && (r.charge != null || r.ansFeedback != null)) {
                Compare(stringResource(R.string.recovery_ans), r.charge?.let { RecoveryModel.chargeText(it, locale) }, RecoveryModel.feedback(r.ansFeedback)?.let { stringResource(it) }, narrow = beside)
                r.charge?.let { ChargeScale(it, RecoveryModel.chargeText(it, locale)) }
            }
        }
        val sleep: @Composable () -> Unit = { RecoveryModel.feedback(r?.sleepFeedback)?.let { Compare(stringResource(R.string.recovery_sleep), null, stringResource(it), narrow = beside) } }
        verdict?.let { v ->
            val word = RecoveryModel.status(v.status)?.let { stringResource(it) }
            // The watch's level is the place inside its status: the watch's ring of 16 steps, never a percentage.
            if (step != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(if (beside) Modifier.testTag("sleep-verdict") else Modifier.weight(1f).testTag("sleep-verdict"), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RecoveryRing(step, 124.dp, word = word)
                    label(v.source)
                }
                if (beside) {
                    Spacer(Modifier.width(20.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { ans(); if (onOpen == null) sleep() }
                }
            }
            else Column(Modifier.testTag("sleep-verdict")) {
                word?.let { Metric(it, v.score?.let { "$it / 100" } ?: "", style = SwType.medium) }
                label(v.source)
            }
        }
        // The readiness's why: the time asleep against the usual and the resting heart rate; or how many nights it still needs.
        when (ready) {
            is ReadinessResult.Score -> Text(text.readinessWhy(ready), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("sleep-readiness-why"))
            is ReadinessResult.NotEnough -> io.github.excusemi.pulsesquared.ui.design.EmptyLine(text.notEnough(ready))
            else -> if (readiness is ReadinessLoad.Loading && verdict == null) {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                Text(stringResource(R.string.recovery_reading), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        r ?: return@SwCard
        if (!beside) ans()
        fun usual(v: Any?, unit: String) = v?.let { "$it $unit" }
        if (r.hrv != null) Compare(stringResource(R.string.recovery_hrv), "${r.hrv} ms", usual(r.hrvUsual, "ms"), usual = true)
        if (onOpen != null) return@SwCard
        if (r.beat != null) Compare(stringResource(R.string.recovery_beat), "${r.beat} ms", usual(r.beatUsual, "ms"), usual = true)
        if (r.breathing != null) Compare(
            stringResource(R.string.recovery_breathing), String.format(locale, "%.1f /min", r.breathing),
            r.breathingUsual?.let { String.format(locale, "%.1f /min", it) }, usual = true,
        )
        if (r.heart != null) Compare(stringResource(R.string.recovery_heart), "${r.heart} bpm", usual(r.heartUsual, "bpm"), usual = true)
        if (!beside) sleep()
        if (tips && r.hasTips) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            // The tips, after the night's values.
            SectionLabel(stringResource(if (isLast) R.string.recovery_advice_today else R.string.recovery_advice_that_day), Modifier.testTag("sleep-advice"))
            RecoveryModel.sleepTip(r.tipSleep)?.let { Tip(stringResource(R.string.recovery_tip_sleep), stringResource(it), "sleep-tip-sleep") }
            RecoveryModel.exerciseTip(r.tipExercise)?.let { Tip(stringResource(R.string.recovery_tip_exercise), stringResource(it), "sleep-tip-exercise") }
            RecoveryModel.energyTip(r.tipEnergy)?.let { Tip(stringResource(R.string.recovery_tip_energy), stringResource(it), "sleep-tip-energy") }
        }
    }
}

/** Above this font scale the values go under the ring. */
private const val LARGE_FONT = 1.3f

/**
 * One value of the night: the label left (two lines at most, never cut), the value right, and under the value the usual
 * one ("usual 38 ms") or a feedback word. [narrow]: beside the ring, the label over the value and the word.
 */
@Composable
internal fun Compare(label: String, value: String?, under: String?, usual: Boolean = false, narrow: Boolean = false) {
    if (narrow) Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            value?.let { Text(it, style = SwType.value, color = MaterialTheme.colorScheme.onSurface, maxLines = 1) }
            under?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    else io.github.excusemi.pulsesquared.ui.design.NameAndValue(Modifier.fillMaxWidth(), Alignment.Top,
        name = { Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }) {
        Column(horizontalAlignment = Alignment.End) {
            value?.let { Text(it, style = SwType.value, color = MaterialTheme.colorScheme.onSurface, maxLines = 1) }
            under?.let {
                Text(if (usual) stringResource(R.string.recovery_usual, it) else it, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
            }
        }
    }
}

/** The charge on its scale: a track from -10 to +10, the part from 0 to the charge filled, a dot on the charge. */
@Composable
private fun ChargeScale(charge: Float, text: String) {
    val track = MaterialTheme.colorScheme.outline
    val fill = Sw.colors.sleep
    val card = MaterialTheme.colorScheme.surfaceContainer
    val description = stringResource(R.string.recovery_ans_scale, text)
    Column(Modifier.fillMaxWidth().testTag("sleep-ans-scale").semantics { contentDescription = description }) {
        Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            val y = size.height / 2
            val stroke = 6.dp.toPx()
            val left = stroke / 2
            val w = size.width - stroke
            fun x(v: Float) = left + (v - RecoveryModel.CHARGE_MIN) / (RecoveryModel.CHARGE_MAX - RecoveryModel.CHARGE_MIN) * w
            drawLine(track, Offset(left, y), Offset(left + w, y), stroke, StrokeCap.Round)
            drawLine(fill, Offset(x(0f), y), Offset(x(charge), y), stroke, StrokeCap.Round)
            drawLine(card, Offset(x(0f), 0f), Offset(x(0f), size.height), 2.dp.toPx())
            drawCircle(card, 7.dp.toPx(), Offset(x(charge), y))
            drawCircle(fill, 5.dp.toPx(), Offset(x(charge), y))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("-10", "0", "+10").forEach { Text(it, style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** One tip: what it is about, small, and the advice under it. */
@Composable
private fun Tip(about: String, text: String, tag: String) {
    Column(Modifier.fillMaxWidth().testTag(tag)) {
        Text(about, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
