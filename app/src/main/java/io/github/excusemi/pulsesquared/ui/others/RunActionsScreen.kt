package io.github.excusemi.pulsesquared.ui.others

import androidx.compose.material.icons.filled.PhoneAndroid
import AppTextExtraLarge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R

import org.avmedia.gshockapi.EventAction
import org.avmedia.gshockapi.ProgressEvents

object ActionNameHandler {
    private val actionNames = mutableStateListOf<String>()
    var actionNamesText = mutableStateOf("")

    init {
        val format: (String) -> String = { input ->
            input.replace("\\s+".toRegex(), " ").trim()
        }

        val eventActions = arrayOf(
            EventAction("ActionNames") {
                val actionNamesResult = ProgressEvents.getPayload("ActionNames") as? ArrayList<*> ?: return@EventAction
                val cleanedNames = actionNamesResult.filterIsInstance<String>().map { "\u2192 " + format(it) }
                actionNames.clear()
                actionNames.addAll(cleanedNames)
                actionNamesText.value = actionNames.joinToString(separator = "\n")
            }
        )

        ProgressEvents.subscribe(eventActions)
    }
}

@Composable
fun RunActionsScreen() {
    val scrollState = rememberScrollState()
    var actionNamesText by remember { mutableStateOf("") }

    val derivedActionNamesText by remember {
        derivedStateOf { ActionNameHandler.actionNamesText.value }
    }

    LaunchedEffect(derivedActionNamesText) {
        actionNamesText = derivedActionNamesText
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    io.github.excusemi.pulsesquared.ui.design.SwFrame { Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            AppTextExtraLarge(
                text = stringResource(
                    id = R.string.running_actions
                ),
                fontWeight = FontWeight.Bold
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                    .padding(8.dp)
            ) {
                Text(
                    text = actionNamesText,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState),
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }
    } }
}

@Composable
fun RunFindPhoneScreen(onBack: () -> Unit = {}) {
    val title = stringResource(R.string.find_phone)
    val context = LocalContext.current
    val ringing by io.github.excusemi.pulsesquared.ui.actions.PhoneFinder.ringing.collectAsState()
    // Once it rang here and stopped, the screen says so (the session moves on to the main screens meanwhile).
    var rang by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(ringing) { if (ringing) rang = true }
    // The back gesture leaves the screen too, ringing or not (the ring goes on: lifting the phone or its 30 seconds end it).
    androidx.activity.compose.BackHandler(onBack = onBack)
    FindPhoneContent(
        title,
        stringResource(R.string.when_found_lift_phone_to_stop_ringing),
        onStop = { io.github.excusemi.pulsesquared.ui.actions.PhoneFinder.stop(context) }.takeIf { ringing },
        stopped = rang && !ringing,
        onBack = onBack.takeIf { !ringing },
    )
}

const val FIND_PHONE_STOP_TAG = "find-phone-stop"
const val FIND_PHONE_BACK_TAG = "find-phone-back"
const val FIND_PHONE_STOPPED_TAG = "find-phone-stopped"

/**
 * The screen while the watch makes the phone ring: a large phone mark, the title, what to do, and Stop while it rings.
 * [stopped]: the ring ended, the screen says Stopped instead of what to do. [onBack]: a Back button (not while it rings).
 */
@Composable
fun FindPhoneContent(title: String, instruction: String, onStop: (() -> Unit)? = null, stopped: Boolean = false, onBack: (() -> Unit)? = null) {
    io.github.excusemi.pulsesquared.ui.design.SwScreen(title, scroll = false) {
        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            // The mark in color while it rings; stopped, it is in ink and the ring is empty.
            val mark = if (stopped) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
            io.github.excusemi.pulsesquared.ui.design.ProgressRing(if (stopped) 0f else 1f, mark, size = 168.dp, stroke = 6.dp) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.PhoneAndroid, contentDescription = null,
                    tint = mark, modifier = Modifier.size(72.dp))
            }
        }
        androidx.compose.material3.Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
        androidx.compose.material3.Text(if (stopped) stringResource(R.string.find_phone_stopped) else instruction,
            style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().then(if (stopped) Modifier.testTag(FIND_PHONE_STOPPED_TAG) else Modifier))
        if (onStop != null) Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
            io.github.excusemi.pulsesquared.ui.design.SwButton(stringResource(R.string.find_phone_stop), onStop,
                Modifier.testTag(FIND_PHONE_STOP_TAG), kind = io.github.excusemi.pulsesquared.ui.design.ButtonKind.FILLED)
        }
        if (onBack != null) Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
            io.github.excusemi.pulsesquared.ui.design.SwButton(stringResource(R.string.back), onBack,
                Modifier.testTag(FIND_PHONE_BACK_TAG), kind = io.github.excusemi.pulsesquared.ui.design.ButtonKind.OUTLINED)
        }
        androidx.compose.foundation.layout.Spacer(Modifier.weight(1.4f))
    }
}
