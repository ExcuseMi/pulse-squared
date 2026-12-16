package io.github.excusemi.pulsesquared.ui.routine

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.routine.model.SuggestionDef
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A routine to open from a page outside the Routines tab (a plugin's page): the tabs follow [requests]. */
object RoutineNav {
    private val _requests = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val requests: SharedFlow<String> = _requests
    fun open(id: String) { _requests.tryEmit(id) }
}

const val PLUGIN_IDEAS_TAG = "plugin-routine-ideas"

/**
 * On a plugin's page: "What <plugin> can do for you", its suggestions in a sheet; a tap makes the routine, off, and
 * opens it on the Routines tab. Nothing when it suggests none. [provider]: "js:weather", "plugin:x".
 */
@Composable
fun PluginRoutineIdeas(provider: String) {
    val c = LocalContext.current
    val read by produceState<Triple<RoutinePageEnv, List<SuggestionDef>, Set<String>>?>(null, provider) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                io.github.excusemi.pulsesquared.routine.live.LiveRoutines.install(c)
                val env = RoutineData.env(c)
                val (list, taken) = RoutineData.suggestions(c, provider)
                Triple(env, list, taken)
            }.getOrNull()
        }
    }
    val (env, list, taken) = read ?: return
    if (list.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val name = env.providerName(provider) ?: provider.substringAfter(':')
    val title = stringResource(R.string.rp_ideas_for, name)
    GroupCard(Modifier.testTag(PLUGIN_IDEAS_TAG), rows = listOf {
        SwListRow(title, subtitle = pluralStringResource(R.plurals.rp_ideas_n, list.size, list.size), icon = Icons.Filled.Lightbulb, onClick = { open = true })
    })
    if (open) SuggestionsSheet(title, list, taken, rememberSay(env), { s ->
        open = false
        scope.launch { RoutineNav.open(withContext(Dispatchers.IO) { RoutineData.take(c, s, env) }) }
    }) { open = false }
}
