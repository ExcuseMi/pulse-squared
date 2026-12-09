package io.github.excusemi.pulsesquared.plugins.discover

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.ui.design.Space
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.plugin.jsruntime.CatalogState
import io.github.excusemi.pulsesquared.plugin.jsruntime.CatalogTexts
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.ui.design.ButtonKind
import io.github.excusemi.pulsesquared.ui.design.PickItem
import io.github.excusemi.pulsesquared.ui.design.SwButton
import kotlinx.coroutines.launch

/** What a list offers plugins for: notification kinds, conditions of "Only when", triggers of a routine. */
enum class DiscoverRole { SOURCES, CONDITIONS, TRIGGERS }

/**
 * The Pulse Squared plugins where they are useful: the ones not installed, in the app's language, that fill a role.
 * Pure. Listing is not installing: Get installs ([JsRuntimePlugin.getPlugin]), off.
 */
object Discover {
    /** The id of a picker row for a catalog plugin: "get:<plugin id>:<n>". */
    const val PICK_PREFIX = "get:"

    fun available(state: CatalogState, language: String, role: DiscoverRole? = null): List<CatalogTexts> =
        state.available.map { it.texts(language) }.filter { role == null || names(it, role).isNotEmpty() }

    /** What [t] adds for [role]: its notification kinds, conditions or triggers by name. */
    fun names(t: CatalogTexts, role: DiscoverRole): List<String> = when (role) {
        DiscoverRole.SOURCES -> t.sources
        DiscoverRole.CONDITIONS -> t.conditions
        DiscoverRole.TRIGGERS -> t.triggers
    }

    /** The plugin id of a picker row ([PICK_PREFIX]); null for another row. */
    fun pluginOf(itemId: String): String? = itemId.takeIf { it.startsWith(PICK_PREFIX) }?.removePrefix(PICK_PREFIX)?.substringBefore(':')

    /**
     * The picker rows of [list] for [role]: one per name, each plugin its own group under its name, marked
     * [pluginWord] ("Plugin") with what it needs; [trailing] draws the Get button of a plugin id.
     */
    fun pickItems(list: List<CatalogTexts>, role: DiscoverRole, pluginWord: String, needsLine: (CatalogTexts) -> String?,
        trailing: (String) -> (@Composable () -> Unit)? = { null }): List<PickItem> = list.flatMap { t ->
        names(t, role).mapIndexed { i, n ->
            PickItem(PICK_PREFIX + t.id + ":" + i, n, listOfNotNull(pluginWord + " · " + t.name, needsLine(t))
.joinToString("\n"),
                group = PICK_PREFIX + t.id, groupName = t.name, keywords = listOf(pluginWord, t.line).joinToString(" "), trailing = trailing(t.id))
        }
    }
}

/** Opens a JS plugin's page by its id; the tabs provide it, so a Get anywhere continues to the plugin's page. */
val LocalOpenPluginPage = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** Where the lists read the catalog and Get installs: the JS runtime; a test sets its own. */
object CatalogLink {
    @Volatile var state: kotlinx.coroutines.flow.StateFlow<CatalogState> = JsRuntimePlugin.catalog
    @Volatile var refresh: () -> Unit = { JsRuntimePlugin.refreshCatalog() }
    @Volatile var get: suspend (String) -> Boolean = { JsRuntimePlugin.getPlugin(it) }
}

/**
 * The catalog now; a list that shows it reads it again (unless just read) when it opens, when the app comes back to
 * the front while it is open, and when the plugins' runtime starts after it opened: a new plugin shows without a tap.
 */
@Composable
fun rememberCatalog(): CatalogState {
    val state by CatalogLink.state.collectAsState()
    androidx.lifecycle.compose.LifecycleResumeEffect(state.ready) {
        if (state.ready) CatalogLink.refresh()
        onPauseOrDispose {}
    }
    return state
}

/** The app's language ("nl"), for a catalog plugin's texts. */
@Composable
fun catalogLanguage(): String = LocalConfiguration.current.locales[0].language

/** Get: [getting] the plugin being installed; [get] installs it off and opens its page. */
class Getter(val getting: String?, val get: (String) -> Unit)

@Composable
fun rememberGetter(onDone: (String) -> Unit = {}): Getter {
    val scope = rememberCoroutineScope()
    val open = LocalOpenPluginPage.current
    val context = LocalContext.current
    var getting by remember { mutableStateOf<String?>(null) }
    return Getter(getting) { id ->
        if (getting != null) return@Getter
        getting = id
        scope.launch {
            val ok = runCatching { CatalogLink.get(id) }.getOrDefault(false)
            getting = null
            if (ok) { onDone(id); open?.invoke(id) }
            else {
                val name = CatalogLink.state.value.entries.firstOrNull { it.id == id }?.manifest?.name ?: id

                android.widget.Toast.makeText(context, context.getString(R.string.dc_get_failed, name), android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
}

const val GET_TAG = "get:"

/** The Get button of catalog plugin [id]. */
@Composable
fun GetButton(id: String, getter: Getter) {
    SwButton(stringResource(R.string.dc_get), { getter.get(id) }, Modifier.testTag(GET_TAG + id), kind = ButtonKind.OUTLINED,
        busy = getter.getting == id, enabled = getter.getting == null || getter.getting == id)
}

/** "Needs: GitHub token"; null when it needs nothing. */
@Composable
fun needsLine(needs: List<String>): String? = needs.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.dc_needs, it.joinToString(", ")) }

/**
 * A catalog plugin as a row: its name, "Plugin · <what it adds or its one line>", what it needs, and Get. A tap on the
 * row gets it too.
 */
@Composable
fun CatalogRow(t: CatalogTexts, getter: Getter, line: String = t.line, modifier: Modifier = Modifier) {
    val small = MaterialTheme.typography.bodySmall
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    // Like a list row, with room for the whole line: what it does is the reason to get it.
    Row(modifier.fillMaxWidth().clickable { getter.get(t.id) }.testTag("catalog:" + t.id).padding(horizontal = Space.inner, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { io.github.excusemi.pulsesquared.plugins.ui.PluginIconView(null) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            if (!t.beta) Text(t.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                io.github.excusemi.pulsesquared.ui.design.BetaMark()
            }
            Text(stringResource(R.string.dc_plugin_line, line), style = small, color = ink, maxLines = 4, overflow = TextOverflow.Ellipsis)
            needsLine(t.needs)?.let { Text(it, style = small, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        Spacer(Modifier.width(8.dp))
        GetButton(t.id, getter)
    }
}

/** The quiet line of a list whose catalog could not be read (offline, GitHub not answering). */
@Composable
fun UnreachableLine(modifier: Modifier = Modifier) {
    Text(stringResource(R.string.dc_unreachable), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.testTag(UNREACHABLE_TAG))
}

const val UNREACHABLE_TAG = "catalog-unreachable"
