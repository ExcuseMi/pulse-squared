package io.github.excusemi.pulsesquared.providers.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.conditions.WhenRunner
import io.github.excusemi.pulsesquared.conditions.WhenSection
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarProvider
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetupScreen
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.providers.core.SourceKeys
import io.github.excusemi.pulsesquared.providers.core.SourceRef
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.core.SourceStore
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.watch.AppStores
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A source's page by its key: a calendar's (its own fields), the phone's (its own page, [onOpenPhone]), any other the
 * generic template with the provider's [FieldRows].
 */
@Composable
fun SourceRoute(key: String, onBack: () -> Unit, onOpenPhone: () -> Unit, onOpenCalendars: () -> Unit, onOpen: (String) -> Unit = {}) {
    when (SourceKeys.provider(key)) {
        ProviderId.CALENDAR -> CalendarSetupScreen(SourceKeys.source(key), onBack, onOpenCalendars)
        ProviderId.PHONE -> LaunchedEffect(key) { onOpenPhone() }
        io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfySupplier.ID -> io.github.excusemi.pulsesquared.providers.builtin.ntfy.NtfyRoute(key, onBack)
        io.github.excusemi.pulsesquared.providers.builtin.email.EmailSupplier.ID -> io.github.excusemi.pulsesquared.providers.builtin.email.EmailRoute(key, onBack, onOpen)
        else -> GenericSourceScreen(key, onBack)
    }
}

data class GenericSourceUi(val ref: SourceRef? = null, val page: SourcePageUi? = null)

@HiltViewModel
class GenericSourceViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _ui = MutableStateFlow(GenericSourceUi())
    val ui: StateFlow<GenericSourceUi> = _ui
    private val store get() = SourceStore(AppStores.watchStore(context))
    private fun watch() = SmartAlarmRunner.watchKey(context)

    /** The watch's name for the App log, its key when it has none. */
    private fun watchName(w: String): String =
        runCatching { context.appEntry().pluginHub().watchName(io.github.excusemi.pulsesquared.plugin.api.WatchId(w)) }.getOrNull()?.takeIf { it.isNotBlank() } ?: w

    fun open(key: String) {
        viewModelScope.launch {
            _ui.value = withContext(Dispatchers.IO) {
                runCatching {
                    val ref = ProviderRegistry.app.source(key) ?: return@runCatching GenericSourceUi()
                    val w = watch()
                    val shows = runCatching { io.github.excusemi.pulsesquared.TabCaps.of(context.appEntry().pluginHub().watchName(io.github.excusemi.pulsesquared.plugin.api.WatchId(w)).orEmpty()).notifications }.getOrDefault(true)
                    GenericSourceUi(ref, SourcePageUi(ref.spec.name, store.setup(key, w, ref.spec, shows), ref.spec.urgent, store.shared(key),
                        WhenRunner.watches(context).size, store.state(key, w).outcomes, ref.spec.phoneCapable, ref.spec.followsUse,
                        io.github.excusemi.pulsesquared.providers.core.FieldRules.missing(ref.spec.fields, store.saved(key, w)?.fields.orEmpty())?.let { it.id to it.name }, key = key,
                        patterns = AppStores.buzzPatterns(context).all()))
                }.getOrDefault(_ui.value)
            }
        }
    }

    fun setup(s: SourceSetup) {
        val ref = _ui.value.ref ?: return
        // A required field emptied: the source stops and says why; filled again, its switch can be used.
        val missing = io.github.excusemi.pulsesquared.providers.core.FieldRules.missing(ref.spec.fields, s.fields)
        val kept = s.copy(on = s.on && missing == null)
        _ui.value = _ui.value.copy(page = _ui.value.page?.copy(setup = kept.copy(isDefault = false), missing = missing?.let { it.id to it.name }))
        viewModelScope.launch(Dispatchers.IO) {
            if (missing != null && s.on) AppLog.log(LogSource.App, "${ref.label(watchName(watch()))}: off, ${missing.name} is required")
            store.save(ref.key, watch(), kept)
            AppLog.log(LogSource.App, "${ref.label(watchName(watch()))}: " + describe(s))
        }
    }

    fun shared(on: Boolean) {
        val ref = _ui.value.ref ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val w = watch()
            val rules = WhenRunner.store(context)
            val f = ref.whenRef
            store.setShared(ref.key, on, w, WhenRunner.watches(context)) { a, b -> rules.saved(a, f.feature, f.scope)?.let { rules.saveChoice(b, f.feature, it, f.scope) } }
            AppLog.log(LogSource.App, "${ref.label(watchName(w))}: " + if (on) "the same on all watches, as on ${watchName(w)}" else "each watch its own, from the shared setup")
            open(ref.key)
        }
    }

    companion object {
        /** A source's setup in the App log's words. */
        fun describe(s: SourceSetup) = if (!s.on) "off" else
            "on, ${s.remindOn.log}, waits " + (if (s.waitMinutes == SourceSetup.UNTIL_DEADLINE) "until its deadline" else "${s.waitMinutes} min") +
                ", skip words: ${io.github.excusemi.pulsesquared.providers.core.SourcePipeline.words(s.skipWords).size}, fields: ${s.fields.size}"
    }
}

@Composable
fun GenericSourceScreen(key: String, onBack: () -> Unit, providerLink: Pair<String, () -> Unit>? = null,
    viewModel: GenericSourceViewModel = hiltViewModel(key = "source-$key")) {
    LaunchedEffect(key) { viewModel.open(key) }
    val ui by viewModel.ui.collectAsState()
    val ref = ui.ref
    val page = ui.page
    if (ref == null || page == null) { SwScreen("", onBack = onBack) {}; return }
    val f = ref.whenRef
    SourcePage(
        page, onBack, viewModel::setup, viewModel::shared,
        onAbout = ref.spec.description,
        whenCard = { note ->
            WhenSection(f.feature, f.scope, ref.spec.name, note, watch = if (page.shared) SourceStore.ALL else null,
                fallback = WhenChoice(on = true, preset = SourceSetup.defaultWhen(ref.spec)))
        },
        providerRows = FieldRows(ref.spec.fields, page.setup.fields) { id, v -> viewModel.setup(page.setup.copy(fields = page.setup.fields + (id to v))) },
        providerLink = providerLink,
    )
}
