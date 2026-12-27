package io.github.excusemi.pulsesquared.ui.design

import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * The frame of a screen: the top bar (title, the refresh indicator top right, [actions]) and the scrolling content with
 * the same gutter and gap everywhere. [onBack] shows a back arrow (screens opened from another one) and is what the
 * system back does on this screen.
 */
@Composable
fun SwScreen(
    title: String,
    modifier: Modifier = Modifier,
    refreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    scroll: Boolean = true,
    /** The content's scroll, for a screen that moves it itself (back to the top on a pick further down). */
    scrollState: androidx.compose.foundation.ScrollState? = null,
    /** Small chips on the title's line, right ([TitleRow]); compact: only their icons. */
    titleTrailing: (@Composable (compact: Boolean) -> Unit)? = null,
    /** What [refreshing] reads, for the header's indicator ("Reading alarms…"); null: "Reading from the watch…". */
    readingLabel: String? = null,
    /** The screen's own save, shown by the header's indicator ([TrackSave]) with [saveLabel] and [onRetrySave]. */
    save: SaveState = SaveState.Idle,
    saveLabel: String? = null,
    onRetrySave: (() -> Unit)? = null,
    /** One quiet line under the title (Today's date under its greeting); none in a short window. */
    subtitle: String? = null,
    /** Small buttons on the subtitle's line, right (Today's day arrows); a short window has them beside its title. */
    subtitleTrailing: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // The header's one indicator says what runs ([Work]): this screen's read and save are two of its operations.
    TrackWork(refreshing, readingLabel ?: stringResource(R.string.load_reading))
    TrackSave(save, saveLabel ?: stringResource(R.string.work_saving_changes), onRetrySave)
    // Inside the tabs the navigation takes the system back itself (predictive back, the slide); elsewhere the screen does.
    if (onBack != null && !LocalHostedBack.current) androidx.activity.compose.BackHandler(onBack = onBack)
    SwFrame(modifier) {
        SwTopBar(title, refreshing, onRefresh, onBack, actions, titleTrailing, subtitle, subtitleTrailing)
        val plainBody = @Composable { m: Modifier ->
            Column(
                m
                    .fillMaxWidth()
                    .then(if (scroll) Modifier.verticalScroll(scrollState ?: rememberScrollState()) else Modifier)
                    .padding(horizontal = Space.gutter)
                    .padding(bottom = Space.gutter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
                verticalArrangement = Arrangement.spacedBy(Space.gap),
                content = content,
            )
        }
        // A screen that can refresh does it on a pull down too, the same as the icon top right.
        val cardLines = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
        val body = @Composable { m: Modifier ->
            androidx.compose.runtime.CompositionLocalProvider(LocalCardReadingLines provides cardLines) { plainBody(m) }
        }
        if (onRefresh != null) {
            // The pull's own indicator only while the person's own pull runs; any other read shows in the header only.
            val gate = androidx.compose.runtime.remember { PullGate() }
            androidx.compose.runtime.LaunchedEffect(refreshing) { gate.update(refreshing) }
            androidx.compose.runtime.LaunchedEffect(gate.pulled) {
                if (gate.pulled) { kotlinx.coroutines.delay(PullGate.START_MS); gate.expire() }
            }
            // A card's own reading line already shows the pulled read: then no circle on top of it.
            val showing = gate.pulled && refreshing && cardLines.intValue == 0
            @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
            val state = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
            @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
            androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                isRefreshing = showing, onRefresh = { gate.pull(refreshing); onRefresh() },
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("pull-to-refresh"),
                state = state,
                indicator = {
                    // Drawn only while the finger pulls or the pulled read runs: never for a read the app started.
                    if (showing || state.distanceFraction > 0f) androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator(
                        state = state, isRefreshing = showing, modifier = Modifier.align(Alignment.TopCenter).testTag("pull-indicator"))
                },
            ) { body(Modifier.fillMaxSize()) }
        } else body(Modifier.weight(1f))
    }
}

/**
 * Whether the pull's own indicator may show: only for the read the person pulled for. A pull during a read the app
 * runs already, or one whose read does not start within [START_MS], shows nothing more; so a later read the app starts
 * by itself never shows the pull's spinner.
 */
internal class PullGate {
    var pulled by androidx.compose.runtime.mutableStateOf(false)
        private set
    private var started = false

    fun pull(refreshing: Boolean) { pulled = !refreshing; started = false }

    fun update(refreshing: Boolean) {
        if (!pulled) return
        if (refreshing) started = true else if (started) { pulled = false; started = false }
    }

    fun expire() { if (pulled && !started) pulled = false }

    companion object { const val START_MS = 1_500L }
}

/**
 * True inside the tab scaffold: its navigation handles the system back of every page (with the predictive back
 * animation), so a page does not add its own handler.
 */
val LocalHostedBack = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * The one place that keeps a screen out of the system bars: the status bar and a display cutout at the top, the
 * sides in landscape. Every screen is drawn in it ([SwScreen], a plugin's screen, the run-actions screen); a screen
 * never applies the insets itself (ScreenInsetsTest). Insets taken already (the link bar, the tab bar) are not
 * applied twice.
 */
@Composable
fun SwFrame(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
            content = content,
        )
    }
}

/** A full screen page's bottom panel inside [SwFrame] (the camera's shutter row): kept above the navigation bar. */
@Composable
fun Modifier.swBottomInset(): Modifier = windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))

/**
 * The status that leads the action row of a tab's own page (no back arrow): the opened watch's connection. The tabs
 * provide it; elsewhere there is none.
 */
val LocalTopStatus = androidx.compose.runtime.staticCompositionLocalOf<(@Composable RowScope.() -> Unit)?> { null }

/**
 * True for a watch that connects only now and then (all but the H5600 family): its pages show the values last read
 * with when, and a change says in the header's one indicator that it reaches the watch at its next sync
 * ([NextSyncWork]). The tabs provide it.
 */
val LocalShortLink = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * The header's one indicator while changes wait for a watch that connects only now and then: they reach it at its next
 * sync. Nothing while [waiting] is false.
 */
@Composable
fun NextSyncWork(waiting: Boolean) = TrackWork(waiting, stringResource(R.string.classic_work_next_sync), way = Work.Way.WAIT)

/**
 * A large top bar: a slim action row (back arrow or the [LocalTopStatus], then the refresh indicator and the
 * actions on the right), the title on its own line under it. The title wraps rather than being cut, at any width and
 * font size (TopBarFitTest).
 */
@Composable
fun SwTopBar(
    title: String,
    refreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    titleTrailing: (@Composable (compact: Boolean) -> Unit)? = null,
    subtitle: String? = null,
    subtitleTrailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val status = LocalTopStatus.current.takeIf { onBack == null }
    if (LocalCompactHeight.current) return CompactTopBar(title, onRefresh, onBack, actions, status, subtitleTrailing)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(start = if (onBack == null) Space.gutter - 8.dp else 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back)) }
            }
            // The status (battery, connected) keeps its own width; the indicator takes what is left, without its words where they do not fit.
            Row(verticalAlignment = Alignment.CenterVertically) { status?.invoke(this) }
            // Every button keeps its 48 dp touch target; a small phone fits by fewer actions (MainTopActions' More menu), not smaller ones.
            val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < NARROW_DP
            // One indicator of what the app does: a read or a save by its name, else the sync icon that reads again.
            Box(Modifier.weight(1f).padding(start = if (narrow) 4.dp else 8.dp), contentAlignment = Alignment.CenterEnd) { WorkIndicator(onRefresh) }
            actions()
        }
        val titleModifier = Modifier.padding(horizontal = Space.gutter).padding(top = 4.dp, bottom = if (subtitle == null) Space.row else 0.dp)
        if (titleTrailing == null) Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            modifier = titleModifier.fillMaxWidth().testTag("top_bar_title"),
        ) else TitleRow(title, titleModifier, titleTrailing)
        if (subtitle != null && subtitleTrailing == null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.gap).testTag("top_bar_subtitle"))
        // The buttons at the right end stay where they are, whatever the length of the text.
        else if (subtitle != null) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = Space.gutter, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }.testTag("top_bar_subtitle"))
            subtitleTrailing!!()
        }
    }
}

/**
 * The top bar of a short window (landscape): one row with the back arrow or the status, the title (up to two lines,
 * smaller), the indicator and the actions, so the page keeps its height. The title's chips are left out.
 */
@Composable
private fun CompactTopBar(title: String, onRefresh: (() -> Unit)?, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit,
    status: (@Composable RowScope.() -> Unit)?, buttons: (@Composable RowScope.() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = if (onBack == null) Space.gutter - 8.dp else 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back)) }
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = if (onBack == null) 8.dp else 4.dp, end = 8.dp).weight(1f, fill = false).testTag("top_bar_title"))
        buttons?.invoke(this)
        Row(verticalAlignment = Alignment.CenterVertically) { status?.invoke(this) }
        Box(Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.CenterEnd) { WorkIndicator(onRefresh) }
        actions()
    }
}

/**
 * The title with small chips on its right. The chips never push the title onto a second line: where they do not fit
 * beside it in full, they show only their icons; where even that does not fit, they are left out.
 */
@Composable
private fun TitleRow(title: String, modifier: Modifier, trailing: @Composable (compact: Boolean) -> Unit) {
    val gap = 8.dp
    androidx.compose.ui.layout.SubcomposeLayout(modifier.fillMaxWidth()) { c ->
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val titleM = subcompose("title") {
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.testTag("top_bar_title"))
        }.first()
        val titleW = titleM.maxIntrinsicWidth(c.maxHeight.coerceAtMost(10_000))
        val room = c.maxWidth - titleW - gap.roundToPx()
        // At their own width, not squeezed into what is left: a chip that does not fit is shown as an icon, never cut.
        fun chips(key: String, compact: Boolean) = subcompose(key) { Row(verticalAlignment = Alignment.CenterVertically) { trailing(compact) } }
            .map { it.measure(loose.copy(maxWidth = androidx.compose.ui.unit.Constraints.Infinity)) }
        val chosen = chips("full", false).takeIf { p -> p.sumOf { it.width } <= room }
            ?: chips("compact", true).takeIf { p -> p.sumOf { it.width } <= room }
            ?: emptyList()
        val chipsW = chosen.sumOf { it.width }
        val titleP = titleM.measure(loose.copy(maxWidth = (c.maxWidth - if (chipsW > 0) chipsW + gap.roundToPx() else 0).coerceAtLeast(0)))
        val h = maxOf(titleP.height, chosen.maxOfOrNull { it.height } ?: 0)
        layout(c.maxWidth, h) {
            titleP.place(0, (h - titleP.height) / 2)
            var x = c.maxWidth - chipsW
            chosen.forEach { it.place(x, (h - it.height) / 2); x += it.width }
        }
    }
}
