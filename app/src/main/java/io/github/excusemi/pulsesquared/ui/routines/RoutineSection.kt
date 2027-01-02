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
import io.github.excusemi.pulsesquared.ui.catalog.watchCapabilities
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which setting a routine button speaks of: the light, the face (Watch settings), the hourly signal, ... */
enum class RoutineSubject(val subject: SubjectRoutines.Subject? = null) {
    LIGHT,
    FACE,
    /** The hourly signal (Sound and notifications > Other sounds). */
    HOURLY(SubjectRoutines.Subject.HOURLY),
    /** The step reminder (Profile and goals > Steps). */
    STEP(SubjectRoutines.Subject.STEP),
    /** The watch's sound and vibration (Sound and notifications > Quiet). */
    SOUND(SubjectRoutines.Subject.SOUND),
    /** The heart rate sensor (Watch settings > Heart rate). */
    HR(SubjectRoutines.Subject.HR);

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

/** What a section says of its setting's routine: whether one sets it on this watch ([owner], null: none) and what it sets. */
data class RoutineSectionUi(
    val subject: RoutineSubject = RoutineSubject.LIGHT,
    val available: Boolean = false,
    val owner: WhileRoutine? = null,
    val sets: List<String> = emptyList(),
)

/** The routine button of [s]'s setting row. */
fun routineButtonTag(s: RoutineSubject) = "routine-button:" + s.name

/** The small routine button on a setting's row: there only while a routine that is on sets the setting; it opens that routine. */
@Composable
fun RoutineButtonContent(ui: RoutineSectionUi, onOpen: (String) -> Unit = {}) {
    val owner = ui.owner
    if (!ui.available || owner == null || !owner.on) return
    IconButton(onClick = { onOpen(owner.id) }, modifier = Modifier.testTag(routineButtonTag(ui.subject))) {
        Icon(Icons.Filled.AutoMode, contentDescription = stringResource(R.string.wr_routine_button), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
        val all = WhileRunner.store(context).all(w)
        return when (subject) {
            RoutineSubject.LIGHT -> {
                val c = AutoLightControls.of(caps) ?: return RoutineSectionUi(subject)
                RoutineSectionUi(subject, true, LightRoutine.owner(all, c), LightRoutine.sets(c))
            }
            RoutineSubject.FACE -> RoutineSectionUi(subject, true, FaceRoutine.owner(all), FaceRoutine.SETS)
            RoutineSubject.HOURLY, RoutineSubject.STEP, RoutineSubject.SOUND, RoutineSubject.HR -> {
                val sub = subject.subject!!
                RoutineSectionUi(subject, true, SubjectRoutines.owner(all, sub), sub.sets)
            }
        }
    }
}

/** The routine button of [subject]'s setting row, with its routine read for the watch shown. */
@Composable
fun RoutineButton(subject: RoutineSubject, onOpen: (String) -> Unit, vm: RoutineSectionViewModel = hiltViewModel(key = "routine-section-" + subject.name)) {
    RoutineButtonContent(routineSectionUi(subject, vm), onOpen)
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
