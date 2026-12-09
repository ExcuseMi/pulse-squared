package io.github.excusemi.pulsesquared.search

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.Bolt
import io.github.excusemi.pulsesquared.ui.routines.vector
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.di.appEntry
import io.github.excusemi.pulsesquared.theme.SwType
import io.github.excusemi.pulsesquared.ui.design.EmptyLine
import io.github.excusemi.pulsesquared.ui.design.GroupCard
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.ListRowTextStart
import io.github.excusemi.pulsesquared.ui.design.Space
import io.github.excusemi.pulsesquared.ui.design.SwCard
import io.github.excusemi.pulsesquared.ui.design.SwListRow
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Search as the pages have it: the index of the watch shown ([entries], null while it is read) and what a result does
 * ([open]: the page at the row). The tabs provide it; it reads nothing more and turns nothing on.
 */
class SearchHost(val entries: () -> List<SearchEntry>?, val open: (SearchEntry) -> Unit)

val LocalSearch = staticCompositionLocalOf<SearchHost?> { null }

const val SEARCH_TAG = "search"
const val SEARCH_FIELD_TAG = "search-field"
fun searchResultTag(e: SearchEntry) = "search-result:" + e.key

/** The dynamic part of the index, read off the main thread: notification kinds, routines, conditions, plugins, places, slots. */
object SearchDataLoader {
    fun load(c: Context, watch: String, name: String): SearchData {
        val reg = io.github.excusemi.pulsesquared.providers.core.ProviderRegistry.app
        val providers = runCatching { reg.refresh() }.getOrDefault(emptyList())
        val sources = providers.filter { it.id != io.github.excusemi.pulsesquared.providers.core.ProviderId.PHONE }.flatMap { p ->
            p.sources.map { s -> SearchSource(s.key(p.id), s.name, p.name, p.id.value, calendar = p.id == io.github.excusemi.pulsesquared.providers.core.ProviderId.CALENDAR) }
        }
        val icons = mutableMapOf<String, io.github.excusemi.pulsesquared.routines.RoutineIcon>()
        val routines = runCatching {
            io.github.excusemi.pulsesquared.providers.builtin.automations.LiveBindings.store(c).all()
                .filter { it.id != io.github.excusemi.pulsesquared.providers.core.Binding.BUTTON && it.isFor(watch) }
                .map {
                    icons[SearchKeys.routine(it.id)] = io.github.excusemi.pulsesquared.routines.RoutineIcons.ofTrigger(it.trigger)
                    it.id to io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords.of(c.resources, it.trigger)
                }
        }.getOrDefault(emptyList())
        val whiles = runCatching {
            val t = io.github.excusemi.pulsesquared.ui.catalog.CatalogStrings(c)
            io.github.excusemi.pulsesquared.routines.WhileRunner.store(c).all(watch).map { r ->
                icons[SearchKeys.whileRoutine(r.id)] = io.github.excusemi.pulsesquared.routines.RoutineIcons.ofWhile(r.sets)
                Triple(r.id, io.github.excusemi.pulsesquared.routines.RoutineNames.shown(r, c.resources), r.sets.mapNotNull { io.github.excusemi.pulsesquared.catalog.SettingsCatalog.find(it)?.let(t::title) })
            }
        }.getOrDefault(emptyList())
        val conditions = runCatching { reg.conditions().map { SearchCondition(it.key, it.spec.name, it.spec.group ?: it.provider.name, it.provider.id.value) } }.getOrDefault(emptyList())
        val plugins = runCatching {
            val hub = c.appEntry().pluginHub()
            hub.runtime.ids().filterNot(io.github.excusemi.pulsesquared.plugins.CorePlugins::isCore).mapNotNull { id -> hub.runtime.plugin(id)?.let { id to it } }.flatMap { (id, p) ->
                val js = p as? io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
                if (runCatching { p.isRuntime }.getOrDefault(false)) {
                    runCatching { p.ui?.userPlugins().orEmpty() }.getOrDefault(emptyList()).map { u ->
                        SearchPlugin(u.id, u.name, js?.settingNames(u.id).orEmpty(), connection = false, host = id)
                    }
                } else listOf(SearchPlugin(id, p.name, connection = true))
            }
        }.getOrDefault(emptyList())
        val places = runCatching { io.github.excusemi.pulsesquared.phoneevents.PhonePlaces.of(c).all().map { it.id to it.name } }.getOrDefault(emptyList())
        val slots = runCatching {
            io.github.excusemi.pulsesquared.providers.builtin.content.LiveContent.rows(watch, name).map { it.slot.id to io.github.excusemi.pulsesquared.providers.ui.slotTitle(c.resources, it.slot) }
        }.getOrDefault(emptyList())
        val available = runCatching {
            val language = c.resources.configuration.locales[0].language
            io.github.excusemi.pulsesquared.plugins.discover.Discover.available(io.github.excusemi.pulsesquared.plugins.discover.CatalogLink.state.value, language).map { t ->
                SearchAvailable(t.id, t.name, t.line, t.sources + t.conditions + t.triggers + t.line)
            }
        }.getOrDefault(emptyList())
        // Found only by someone who uses them: some saved, or the button of this watch saves them.
        val waypoints = runCatching {
            val plan = io.github.excusemi.pulsesquared.watchbutton.ButtonPlan.decode(io.github.excusemi.pulsesquared.watch.AppStores.watchStore(c).get(watch, io.github.excusemi.pulsesquared.watchbutton.WatchButton.KEY)?.value)
            io.github.excusemi.pulsesquared.waypoints.WaypointsSection.visible(io.github.excusemi.pulsesquared.waypoints.WaypointsAndroid.store(c).count(),
                io.github.excusemi.pulsesquared.watchbutton.ButtonStep.Waypoint in plan.steps)
        }.getOrDefault(false)
        return SearchData(sources, routines, whiles, conditions, plugins, places, slots, available, icons, waypoints)
    }
}

/** The index of the watch shown, built once per watch and language off the main thread; null while it is built. */
@Composable
fun rememberSearchIndex(watchKey: String, watchName: String, watch: SearchWatch): List<SearchEntry>? {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    // Built again when the Pulse Squared plugins are read (they are found by search too).
    val catalog = io.github.excusemi.pulsesquared.plugins.discover.CatalogLink.state.collectAsState().value.entries.map { it.id + it.manifest.version }
    val index by produceState<List<SearchEntry>?>(null, watchKey, watchName, watch, config, catalog) {

        value = withContext(Dispatchers.IO) {
            runCatching { SearchRegistry.build(SearchContext(context, watch, SearchDataLoader.load(context, watchKey, watchName))) }.getOrDefault(emptyList())
        }
    }
    return index
}

/** The Search page (the search icon in the top bar of every tab): a field and the results as they look on their page. */
@Composable
fun SearchScreen(onBack: () -> Unit) {
    val host = LocalSearch.current
    SearchContent(host?.entries?.invoke(), onBack, onOpen = { host?.open?.invoke(it) })
}

@Composable
fun SearchContent(entries: List<SearchEntry>?, onBack: () -> Unit = {}, onOpen: (SearchEntry) -> Unit = {}, initial: String = "", focus: Boolean = true) {
    var query by rememberSaveable { mutableStateOf(initial) }
    SwScreen(stringResource(R.string.sr_title), onBack = onBack, modifier = Modifier.testTag(SEARCH_TAG)) {
        val focusRequester = remember { FocusRequester() }
        SearchField(query, { query = it }, Modifier.focusRequester(focusRequester))
        if (focus) LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
        if (query.isBlank()) InfoNote(stringResource(R.string.sr_hint))
        else SearchResults(entries, query, onOpen)
    }
}

/** The field: the same on the Search page, App settings and Notifications. */
@Composable
fun SearchField(query: String, onQuery: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(query, onQuery, singleLine = true, modifier = modifier.fillMaxWidth().testTag(SEARCH_FIELD_TAG),
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        placeholder = { Text(stringResource(R.string.sr_field)) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
}

/** The results of [query] in [entries]: each row as on its page, its path under it; nothing found says so. */
@Composable
fun SearchResults(entries: List<SearchEntry>?, query: String, onOpen: (SearchEntry) -> Unit) {
    if (entries == null) { io.github.excusemi.pulsesquared.ui.design.StoredLoadLine(true); return }
    // A plugin got since the index was built is not offered again.
    val installed = io.github.excusemi.pulsesquared.plugins.discover.CatalogLink.state.collectAsState().value.installed
    val found = remember(entries, query, installed) { SearchIndex.search(entries, query).filter { it.get == null || it.get !in installed } }
    if (found.isEmpty()) { SwCard { EmptyLine(stringResource(R.string.sr_none, query.trim())) }; return }
    val getter = io.github.excusemi.pulsesquared.plugins.discover.rememberGetter()
    GroupCard(rows = found.map { e -> @Composable { ResultRow(e, getter) { onOpen(e) } } })
}

@Composable
private fun ResultRow(e: SearchEntry, getter: io.github.excusemi.pulsesquared.plugins.discover.Getter? = null, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).testTag(searchResultTag(e))) {
        SwListRow(e.title, subtitle = e.subtitle, icon = e.routineIcon?.vector ?: iconOf(e.icon),
            trailing = e.get?.takeIf { getter != null }?.let { id -> { io.github.excusemi.pulsesquared.plugins.discover.GetButton(id, getter!!) } })

        if (e.path.isNotEmpty()) Text(e.path.joinToString(" > "), style = SwType.small, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = ListRowTextStart, end = Space.inner, bottom = 10.dp))
    }
}

private fun iconOf(i: SearchIcon): ImageVector = when (i) {
    SearchIcon.SETTING -> Icons.Filled.Tune
    SearchIcon.NOTIFICATION -> Icons.Filled.Notifications
    SearchIcon.ROUTINE -> Icons.Filled.Bolt
    SearchIcon.CONDITION -> Icons.Filled.Rule
    SearchIcon.PLUGIN -> Icons.Filled.Extension
    SearchIcon.CONNECTION -> Icons.Filled.Hub
    SearchIcon.PLACE -> Icons.Filled.Place
    SearchIcon.WATCH -> Icons.Filled.Watch
    SearchIcon.PAGE -> Icons.AutoMirrored.Filled.Article
}

/**
 * The search field at the top of a page (App settings, Notifications): typing shows the same results as the Search
 * page in place of the page's rows; empty, the page shows itself. [page] is the page's own content.
 */
@Composable
fun PageSearch(page: @Composable () -> Unit) {
    val host = LocalSearch.current
    if (host == null) { page(); return }
    var query by rememberSaveable { mutableStateOf("") }
    SearchField(query, { query = it })
    if (query.isBlank()) page() else SearchResults(host.entries(), query, host.open)
}
