package io.github.excusemi.pulsesquared.ui.routines

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.autolight.AutoLightControls
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.routines.FaceRoutine
import io.github.excusemi.pulsesquared.routines.LightRoutine
import io.github.excusemi.pulsesquared.routines.SubjectRoutines
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.routines.WhileRunner
import io.github.excusemi.pulsesquared.suggestions.Suggestion
import io.github.excusemi.pulsesquared.suggestions.Suggestions
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities
import io.github.excusemi.pulsesquared.watch.AppStores
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which setting a routine button speaks of: the light, the face (Watch settings), the hourly signal, ... */
enum class RoutineSubject(val suggestions: List<Suggestion>, val subject: SubjectRoutines.Subject? = null) {
    LIGHT(listOf(Suggestion.LIGHT_USEFUL)),
    FACE(listOf(Suggestion.FACE_DRIVING, Suggestion.FACE_HR_HIGH, Suggestion.FACE_TIDE, Suggestion.FACE_NIGHT, Suggestion.FACE_WAKING)),
    /** The hourly signal (Sound and notifications > Other sounds). */
    HOURLY(listOf(Suggestion.HOURLY_OFF_ASLEEP), SubjectRoutines.Subject.HOURLY),
    /** The step reminder (Profile and goals > Steps). */
    STEP(listOf(Suggestion.STEP_WORK_HOURS), SubjectRoutines.Subject.STEP),
    /** The watch's sound and vibration (Sound and notifications > Quiet); here the Do Not Disturb idea is its quiet way. */
    SOUND(listOf(Suggestion.QUIET_DND, Suggestion.SOUND_QUIET_ASLEEP), SubjectRoutines.Subject.SOUND),
    /** The heart rate sensor (Profile and goals > Heart rate). */
    HR(listOf(Suggestion.HR_NIGHT), SubjectRoutines.Subject.HR);

    companion object {
        /** The setting that carries the routine button of a subject on its row (the light's switch, the face, ...); null: none. */
        fun forSetting(id: String): RoutineSubject? = when {
            id.endsWith("auto_light") -> RoutineSubject.LIGHT
            id == FaceRoutine.FACE -> RoutineSubject.FACE
            id == "hourly_signal" -> RoutineSubject.HOURLY
            id == "step_reminder" -> RoutineSubject.STEP
            id == io.github.excusemi.pulsesquared.hrsensor.HrSensor.SETTING_ID -> RoutineSubject.HR
            else -> null
        }
    }
}

/**
 * What a section says of its setting's routine: whether a routine can set it on this watch, the routine that sets it
 * (null: none), the ready-made ones not there yet, and the settings a new one sets.
 */
data class RoutineSectionUi(
    val subject: RoutineSubject = RoutineSubject.LIGHT,
    val available: Boolean = false,
    val owner: WhileRoutine? = null,
    val templates: List<Suggestion> = subject.suggestions,
    val sets: List<String> = emptyList(),
    /** The face's: its ideas ask for the face of the rest of the time first ([Suggestions.asksFallbackFace]). */
    val asksFace: Boolean = false,
)

/** The routine button of [s]'s setting row. */
fun routineButtonTag(s: RoutineSubject) = "routine-button:" + s.name

/**
 * The small routine button on a setting's row: with a routine that sets the setting it opens that routine; without
 * one "Let a routine set this" ([onLet]: the New routine page for this setting). Nothing where no routine can set it.
 */
@Composable
fun RoutineButtonContent(ui: RoutineSectionUi, onOpen: (String) -> Unit = {}, onLet: () -> Unit = {}) {
    if (!ui.available) return
    IconButton(onClick = { ui.owner?.let { onOpen(it.id) } ?: onLet() }, modifier = Modifier.testTag(routineButtonTag(ui.subject))) {
        Icon(Icons.Filled.AutoMode, contentDescription = stringResource(if (ui.owner != null) R.string.wr_routine_button else R.string.wr_let_routine),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@HiltViewModel
class RoutineSectionViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow(RoutineSectionUi())
    val ui: StateFlow<RoutineSectionUi> = _ui
    private var subject = RoutineSubject.LIGHT
    private val watch get() = io.github.excusemi.pulsesquared.session.ScreenWatch.key()

    fun refresh(subject: RoutineSubject) {
        this.subject = subject
        viewModelScope.launch { _ui.value = withContext(Dispatchers.IO) { runCatching { read() }.getOrDefault(_ui.value) } }
    }

    private suspend fun read(): RoutineSectionUi {
        val caps = watchCapabilities(context.appEntry().features())
        val w = watch
        val store = AppStores.watchStore(context)
        val facts = LiveSuggestions.facts(context, w, io.github.excusemi.pulsesquared.session.ScreenWatch.name())
        return when (subject) {
            RoutineSubject.LIGHT -> {
                val c = AutoLightControls.of(caps) ?: return RoutineSectionUi(subject)
                val all = WhileRunner.store(context).all(w)
                RoutineSectionUi(subject, true, LightRoutine.owner(all, c), subject.suggestions.filter { !Suggestions.done(it, store, w, c) }, LightRoutine.sets(c))
            }
            RoutineSubject.FACE -> {
                if (!facts.face) return RoutineSectionUi(subject)
                val all = WhileRunner.store(context).all(w)
                RoutineSectionUi(subject, true, FaceRoutine.owner(all),
                    subject.suggestions.filter { Suggestions.fits(it, facts) && !Suggestions.done(it, store, w) }, FaceRoutine.SETS, Suggestions.asksFallbackFace(store, w, facts))
            }
            RoutineSubject.HOURLY, RoutineSubject.STEP, RoutineSubject.SOUND, RoutineSubject.HR -> {
                val sub = subject.subject!!
                if (sub.id !in facts.subjects) return RoutineSectionUi(subject)
                val all = WhileRunner.store(context).all(w)
                RoutineSectionUi(subject, true, SubjectRoutines.owner(all, sub),
                    subject.suggestions.filter { Suggestions.fits(it, facts) && !Suggestions.done(it, store, w) }, sub.sets)
            }
        }
    }
}

/** The routine button of [subject]'s setting row, with its routine and templates read for the watch shown. */
@Composable
fun RoutineButton(subject: RoutineSubject, onOpen: (String) -> Unit, onLet: () -> Unit, vm: RoutineSectionViewModel = hiltViewModel(key = "routine-section-" + subject.name)) {
    RoutineButtonContent(routineSectionUi(subject, vm), onOpen, onLet)
}

/** What [subject]'s routine is now (read again when the page comes back). */
@Composable
fun routineSectionUi(subject: RoutineSubject, vm: RoutineSectionViewModel = hiltViewModel(key = "routine-section-" + subject.name)): RoutineSectionUi {
    LaunchedEffect(subject) { vm.refresh(subject) }
    androidx.lifecycle.compose.LifecycleResumeEffect(subject) { vm.refresh(subject); onPauseOrDispose { } }
    return vm.ui.collectAsState().value
}

/**
 * The routine button for a setting row, given by the app (the real routines) or by a test; null: no button. The rows
 * of [io.github.excusemi.pulsesquared.ui.catalog.SettingRow] ask it for their subject ([RoutineSubject.forSetting]).
 */
val LocalRoutineButton = androidx.compose.runtime.staticCompositionLocalOf<(@Composable (RoutineSubject) -> Unit)?> { null }
