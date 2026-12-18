package io.github.excusemi.pulsesquared.ui.devices

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.watch.WatchModelAndroid
import io.github.excusemi.pulsesquared.watch.WatchModels
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** A watch whose exact model is to be asked: its id and its Bluetooth name. */
data class ModelQuestion(val watch: String, val bleName: String)

/** The model question after a pairing, shown over whichever screen is open by [ModelAskHost]. */
object ModelAsk {
    private val _asking = MutableStateFlow<ModelQuestion?>(null)
    val asking: StateFlow<ModelQuestion?> = _asking

    fun ask(watch: String, bleName: String) { if (watch.isNotBlank()) _asking.value = ModelQuestion(watch, bleName) }

    fun done() { _asking.value = null }
}

/** Picking a model: stored, logged, and the plugins told ([PluginHub.modelChanged]). */
@HiltViewModel
class WatchModelViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val hub: PluginHub,
) : ViewModel() {
    fun pick(q: ModelQuestion, code: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            val m = WatchModelAndroid.choose(context, q.watch, q.bleName, code)
            hub.modelChanged(q.watch, m.name)
        }
    }
}

/** What the picker offers for [q]; null when the family has no variants. */
fun choiceFor(context: Context, q: ModelQuestion): ModelChoice? {
    val m = WatchModelAndroid.of(context, q.watch, q.bleName)
    val variants = m.family?.variants.orEmpty().ifEmpty { return null }
    return ModelChoice(WatchModels.familyName(q.bleName), variants, m.variant?.code)
}

/** The picker sheet for [q]; [onClose] after an answer or "Later". */
@Composable
fun ModelPickerFor(q: ModelQuestion, onClose: () -> Unit, vm: WatchModelViewModel = hiltViewModel()) {
    // No variants to pick: closed after the frame, never while it is composed.
    val choice = choiceFor(LocalContext.current, q) ?: run { androidx.compose.runtime.LaunchedEffect(q) { onClose() }; return }
    ModelPickerSheet(choice, onPick = { vm.pick(q, it); onClose() }, onDismiss = onClose)
}

/** Shows the question after a pairing once, over whichever screen is open. */
@Composable
fun ModelAskHost() {
    val q by ModelAsk.asking.collectAsState()
    q?.let { ModelPickerFor(it, onClose = ModelAsk::done) }
}

/**
 * "Same watch as X?" after a pairing, over whichever screen is open: a pairing opens the new watch's screens at once,
 * so the Devices page is gone before the question comes. The view model is the activity's, the one the Devices page
 * paired with.
 */
@Composable
fun RePairHost(vm: DevicesViewModel = hiltViewModel()) {
    val context = LocalContext.current
    RePairHost(vm.rePair, onSame = { vm.replaceOld(context, it) }, onKeepBoth = vm::keepBoth)
}

/** The question while [ask] holds one; it goes with the answer. */
@Composable
fun RePairHost(ask: StateFlow<DevicesViewModel.RePairAsk?>, onSame: (RePairCandidate) -> Unit, onKeepBoth: () -> Unit) {
    val q by ask.collectAsState()
    q?.let { RePairDialog(it.candidates, onSame = onSame, onKeepBoth = onKeepBoth) }
}
