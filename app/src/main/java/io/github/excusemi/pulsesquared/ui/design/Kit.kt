package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.animation.core.LinearEasing
import io.github.excusemi.pulsesquared.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.theme.Sw
import io.github.excusemi.pulsesquared.theme.SwType

/** Below this width (dp) the top bar's icon buttons sit closer ([SwTopBar]). */
const val NARROW_DP = 400

/** Below this height (dp) the window is short (a phone in landscape): a side rail for the tabs and a one-line top bar. */
val COMPACT_HEIGHT = 480.dp

/** True where the window is short ([COMPACT_HEIGHT]): the top bar puts its title on the action row. The tabs provide it. */
val LocalCompactHeight = androidx.compose.runtime.compositionLocalOf { false }

/** Spacing of every screen: one gutter, one gap between cards, one inside a card. */
object Space {
    val gutter = 16.dp
    val gap = 12.dp
    val inner = 16.dp
    val row = 8.dp
}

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
    content: @Composable ColumnScope.() -> Unit,
) {
    // The header's one indicator says what runs ([Work]): this screen's read and save are two of its operations.
    TrackWork(refreshing, readingLabel ?: stringResource(R.string.load_reading))
    TrackSave(save, saveLabel ?: stringResource(R.string.work_saving_changes), onRetrySave)
    // Inside the tabs the navigation takes the system back itself (predictive back, the slide); elsewhere the screen does.
    if (onBack != null && !LocalHostedBack.current) androidx.activity.compose.BackHandler(onBack = onBack)
    SwFrame(modifier) {
        SwTopBar(title, refreshing, onRefresh, onBack, actions, titleTrailing)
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
fun NextSyncWork(waiting: Boolean) = TrackWork(waiting, stringResource(R.string.classic_work_next_sync))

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
) {
    val status = LocalTopStatus.current.takeIf { onBack == null }
    if (LocalCompactHeight.current) return CompactTopBar(title, onRefresh, onBack, actions, status)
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
            // The status (battery, connected) keeps its own width; the indicator takes what is left and shortens its words.
            Row(verticalAlignment = Alignment.CenterVertically) { status?.invoke(this) }
            // Every button keeps its 48 dp touch target; a small phone fits by fewer actions (MainTopActions' More menu), not smaller ones.
            val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < NARROW_DP
            // One indicator of what the app does: a read or a save by its name, else the sync icon that reads again.
            Box(Modifier.weight(1f).padding(start = if (narrow) 4.dp else 8.dp), contentAlignment = Alignment.CenterEnd) { WorkIndicator(onRefresh) }
            actions()
        }
        val titleModifier = Modifier.padding(horizontal = Space.gutter).padding(top = 4.dp, bottom = Space.row)
        if (titleTrailing == null) Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            modifier = titleModifier.fillMaxWidth().testTag("top_bar_title"),
        ) else TitleRow(title, titleModifier, titleTrailing)
    }
}

/**
 * The top bar of a short window (landscape): one row with the back arrow or the status, the title (up to two lines,
 * smaller), the indicator and the actions, so the page keeps its height. The title's chips are left out.
 */
@Composable
private fun CompactTopBar(title: String, onRefresh: (() -> Unit)?, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit,
    status: (@Composable RowScope.() -> Unit)?) {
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


/**
 * The edge of a card: a hairline in the dark theme only; in the light theme the white fill on the grey page is
 * edge enough.
 */
@Composable
fun swCardBorder(): BorderStroke? =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null

/** Where the rows of a [GroupCard] tell it whether they start with an icon, so the hairline above can start at the text. */
internal class GroupRowSlot {
    var textStart by androidx.compose.runtime.mutableStateOf<Dp?>(null)
}

internal val LocalGroupRow = androidx.compose.runtime.staticCompositionLocalOf<GroupRowSlot?> { null }

/** Where the text of a [SwListRow] with an icon starts: padding, the 36 dp icon square, the gap. */
internal val ListRowTextStart = Space.inner + 36.dp + 14.dp

/**
 * A card: surface colour, a hairline in dark ([swCardBorder]), squared corners. Clickable when [onClick] is given.
 * [reading]: its data is read now, a thin moving line along its top and nothing else (the header names the read).
 * [stale]: the values are kept from an earlier read and not the watch's now: in the lighter stale inks ([StaleInk]).
 */
@Composable
fun SwCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = Space.inner,
    reading: Boolean = false,
    stale: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
            // Text in ink: surfaceContainer is surfaceVariant's color here, so Material's default would be the muted one.
            contentColor = MaterialTheme.colorScheme.onSurface,
        border = swCardBorder(),
    ) {
        Box {
            StaleInk(stale) {
                Column(
                    Modifier
                        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                        .padding(padding),
                    verticalArrangement = Arrangement.spacedBy(Space.row),
                    content = content,
                )
            }
            if (reading) CardReadingLine()
        }
    }
}

/** How many cards of the screen show their reading line now; the pull's circle stays away while any does. */
internal val LocalCardReadingLines = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.MutableIntState?> { null }

/** The one sign on a card whose data is read now: a thin moving line along its top edge, over the content, no words. */
@Composable
internal fun CardReadingLine() {
    val lines = LocalCardReadingLines.current
    androidx.compose.runtime.DisposableEffect(lines) {
        lines?.let { it.intValue++ }
        onDispose { lines?.let { it.intValue-- } }
    }
    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).testTag("card-reading"))
}

/**
 * Text inside in the stale ink ([io.github.excusemi.pulsesquared.theme.SwPalette.stale]) while [stale]: values kept
 * from an earlier read. Marks (rings, bars, switches) keep their colours. The ink fades back to normal once fresh.
 * A [Metric] inside adds the [StaleMark] beside its number ([LocalStale]).
 */
@Composable
fun StaleInk(stale: Boolean, content: @Composable () -> Unit) {
    val p = Sw.colors
    val scheme = MaterialTheme.colorScheme
    val spec = androidx.compose.animation.core.tween<Color>(STALE_FADE_MS)
    val fg by androidx.compose.animation.animateColorAsState(if (stale) p.stale else scheme.onSurface, spec, label = "stale-fg")
    val muted by androidx.compose.animation.animateColorAsState(if (stale) p.stale else scheme.onSurfaceVariant, spec, label = "stale-muted")
    val contentColor = androidx.compose.material3.LocalContentColor.current
    MaterialTheme(colorScheme = scheme.copy(onSurface = fg, onSurfaceVariant = muted, onBackground = fg)) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides when (contentColor) { scheme.onSurface -> fg; scheme.onSurfaceVariant -> muted; else -> contentColor },
            LocalStale provides stale,
        ) {
            Box(if (stale) Modifier.testTag("stale") else Modifier) { content() }
        }
    }
}

/** True inside a [StaleInk] that is stale: a [Metric] there shows the [StaleMark]. */
val LocalStale = androidx.compose.runtime.compositionLocalOf { false }

/** The small clock beside a value kept from an earlier read ("Not read yet"), in the stale ink. Fresh values have none. */
@Composable
fun StaleMark(modifier: Modifier = Modifier) {
    Icon(
        androidx.compose.material.icons.Icons.Outlined.Schedule,
        contentDescription = stringResource(R.string.stale_not_read_yet),
        tint = Sw.colors.stale,
        modifier = modifier.size(14.dp).testTag("stale-mark"),
    )
}

/** How long stale values take to turn back to the normal ink. */
internal const val STALE_FADE_MS = 300

/**
 * A small label above a group: caps, always in the muted text ink, with an optional action on the right ("All", "Week").
 * A card about one measure marks it with an 8dp [dot] in the measure's colour before the label: the colour is on a mark,
 * never on the text.
 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, dot: Color? = null, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(8.dp))
        }
        // Two lines at a large font size rather than a label cut short.
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

/** A text action in a label row. */
@Composable
fun LabelAction(text: String, onClick: () -> Unit, selected: Boolean = true) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** A number with its unit: the number in the text ink ([color] only for a warning tone), the unit muted. */
@Composable
fun Metric(value: String, unit: String = "", color: Color = MaterialTheme.colorScheme.onSurface, style: TextStyle = SwType.big, modifier: Modifier = Modifier) {
    // The unit goes under the value where both do not fit on one line ("stappen" on a small phone), never cut.
    androidx.compose.foundation.layout.FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.Bottom) {
        Text(value, style = style, color = color, maxLines = 1)
        if (unit.isNotEmpty()) {
            Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                modifier = Modifier.padding(bottom = 3.dp))
        }
        // A number kept from an earlier read: the clock beside it.
        if (LocalStale.current) StaleMark(Modifier.padding(bottom = 4.dp))
    }
}

/** One line: the label left (muted), the value right (mono). A dot in [dot] marks the measure. */
@Composable
fun StatRow(label: String, value: String, dot: Color? = null, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(value, style = SwType.value, color = valueColor, maxLines = 1)
    }
}

/**
 * A list row: icon, title and one short line under it, then [trailing] (a value, a switch) or an arrow when it opens
 * something. Texts stay on one line; the trailing part never runs over them.
 */
@Composable
fun SwListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
    /** Drawn in place of [icon] (a plugin's own icon). */
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** The subtitle's most lines (a card that says what it needs below what it does takes more). */
    subtitleLines: Int = 2,
    /** A quiet word after the title ("Off"), in the subtitle's ink. */
    titleNote: String? = null,
    /** A long press (start choosing several); with [onClick] only. */
    onLongClick: (() -> Unit)? = null,
    /** Shown in place of [title] when that takes more than two lines at the row's own width (measured in layout). */
    shortTitle: String? = null,
    /** Something turned off: the title in the subtitle's ink and the icon faded. */
    muted: Boolean = false,
    /** Drawn under the subtitle (a workout's effort bar). */
    below: (@Composable () -> Unit)? = null,
    /** At the end of the title's line, over the text column's width (a workout's date). */
    titleEnd: (@Composable () -> Unit)? = null,
    /** Right after the title, on its line ([BetaMark]). */
    titleMark: (@Composable () -> Unit)? = null,
) {
    LocalGroupRow.current?.let { slot ->
        val start = if (leading != null || icon != null) ListRowTextStart else null
        androidx.compose.runtime.SideEffect { slot.textStart = start }
    }
    Row(
        modifier
            .fillMaxWidth()
            .then(
                if (onClick != null && onLongClick != null) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                else if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
            )
            .padding(horizontal = Space.inner, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { leading() }
            Spacer(Modifier.width(14.dp))
        } else if (icon != null) {
            Box(
                Modifier.size(36.dp).alpha(if (muted) 0.5f else 1f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.tertiaryContainer),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(14.dp))
        }
        val titleInk = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else androidx.compose.ui.graphics.Color.Unspecified
        Column(Modifier.weight(1f)) {
            val titleLine: @Composable () -> Unit = {
            if (titleMark != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = titleInk,
                    modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                titleMark()
            }
            else if (titleNote == null && shortTitle != null) FitTitle(title, shortTitle)
            else if (titleNote == null) Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = titleInk)
            else Row {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = titleInk,
                    modifier = Modifier.weight(1f, fill = false).alignByBaseline())
                Text(titleNote, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    modifier = Modifier.padding(start = 8.dp).alignByBaseline())
            }
            }
            if (titleEnd == null) titleLine()
            else Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { titleLine() }
                Spacer(Modifier.width(8.dp))
                titleEnd()
            }
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = subtitleLines, overflow = TextOverflow.Ellipsis)
            }
            below?.invoke()
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        } else if (onClick != null) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "Beta" after a plugin's name: a quiet outlined label in ink, no colour. */
@Composable
fun BetaMark(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.plugin_beta), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
        modifier = modifier.testTag("beta-mark").border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline), MaterialTheme.shapes.extraSmall).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** The quiet "something new here" mark: an 8dp dot in the accent (a new version waits, on App settings and its About row). */
@Composable
fun NewDot(modifier: Modifier = Modifier) {
    Box(modifier.testTag(NEW_DOT_TAG).size(8.dp).clip(CircleShape).background(Sw.colors.accent))
}

const val NEW_DOT_TAG = "new-dot"

/** A ring from 0 to [fraction] (capped at 1) in [color] over a faint track; [content] sits in the middle. */
@Composable
fun ProgressRing(fraction: Float, color: Color, modifier: Modifier = Modifier, size: Dp = 112.dp, stroke: Dp = 10.dp, content: @Composable () -> Unit = {}) {
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = stroke.toPx()
            val arc = Size(this.size.width - w, this.size.height - w)
            val tl = Offset(w / 2, w / 2)
            drawArc(track, 0f, 360f, false, tl, arc, style = Stroke(w))
            val sweep = 360f * fraction.coerceIn(0f, 1f)
            if (sweep > 0f) drawArc(color, -90f, sweep, false, tl, arc, style = Stroke(w, cap = StrokeCap.Butt))
        }
        content()
    }
}

/** A thin bar from 0 to [fraction] in [color]. */
@Composable
fun ProgressBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(6.dp).clip(MaterialTheme.shapes.extraSmall).background(color.copy(alpha = 0.16f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp).background(color))
    }
}

/** A status line for problems only (waiting, failed): a signal-coloured dot, the text in ink on as many lines as it needs. */
@Composable
fun SignalLine(text: String, modifier: Modifier = Modifier) {
    // The whole text, wrapped: a problem cut to one line cannot be read (a Dutch one never fits a phone's width).
    val style = MaterialTheme.typography.bodySmall
    val dotTop = with(androidx.compose.ui.platform.LocalDensity.current) { ((style.lineHeight.toDp() - 8.dp) / 2).coerceAtLeast(0.dp) }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = dotTop).size(8.dp).clip(CircleShape).background(Sw.colors.signal))
        Spacer(Modifier.width(8.dp))
        Text(text, style = style, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * A problem in words (a value not accepted, a permission off, the watch lost): an error icon in the status colour,
 * the text in ink on as many lines as it needs. Text carries no colour; the icon does.
 */
@Composable
fun ProblemText(
    text: String,
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodySmall,
    tint: Color = MaterialTheme.colorScheme.error,
) {
    val icon = with(androidx.compose.ui.platform.LocalDensity.current) { (style.lineHeight.toDp()).coerceIn(14.dp, 20.dp) }
    Row(modifier, verticalAlignment = Alignment.Top) {
        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = tint, modifier = Modifier.size(icon))
        Spacer(Modifier.width(6.dp))
        Text(text, style = style, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Muted short text for an empty card ("No workouts yet"), three lines at most. */
@Composable
fun EmptyLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
}

/**
 * [title], or [short] when [title] takes more than two lines at the width this row really has. The width is the
 * layout's (BoxWithConstraints), never the screen's: the screen's width less a guessed inset is not what the row gets.
 */
@Composable
private fun FitTitle(title: String, short: String) {
    val style = MaterialTheme.typography.bodyLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = constraints.maxWidth
        val fits = w == androidx.compose.ui.unit.Constraints.Infinity ||
            (w > 0 && measurer.measure(title, style, constraints = androidx.compose.ui.unit.Constraints(maxWidth = w)).lineCount <= 2)
        Text(if (fits) title else short, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
