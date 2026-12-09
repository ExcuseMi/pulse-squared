package io.github.excusemi.pulsesquared.search

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The row a search result opened: its page scrolls it into view and marks it for a moment ([searchTarget]); a closed
 * block it sits in opens by itself ([opens]). Cleared once the row was shown, or when it never shows (another watch).
 */
object SearchFocus {
    data class Target(val key: String, val block: String?, val at: Long)

    private val _target = MutableStateFlow<Target?>(null)
    val target: StateFlow<Target?> = _target

    /** How long a page has to show the row before the mark is given up. */
    const val KEEP_MS = 6_000L

    @Volatile var clock: () -> Long = System::currentTimeMillis

    fun go(e: SearchEntry) { _target.value = Target(e.key, e.block, clock()) }

    /** A link to a setting's one home: its row [key] is brought into view and marked there, as a search result is. */
    fun go(key: String) { _target.value = Target(key, null, clock()) }

    /** The row [key] was shown and marked. */
    fun done(key: String) { if (_target.value?.key == key) _target.value = null }

    fun clear() { _target.value = null }

    /** The target now, unless it is too old. */
    fun now(): Target? = _target.value?.takeIf { clock() - it.at <= KEEP_MS }
}

/** True on a row while it is marked as the one a search opened (tests look for it). */
val SearchHighlighted = SemanticsPropertyKey<Boolean>("SearchHighlighted")
var SemanticsPropertyReceiver.searchHighlighted by SearchHighlighted

/** How long the mark stays, fading in and out. */
const val MARK_MS = 1_400L

/**
 * The row [key] that a search result can open: when it is the target, it is brought into view and marked for a
 * moment (a soft tint of the brand colour behind it). Every page row that search finds carries it.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.searchTarget(key: String): Modifier = composed {
    val target by SearchFocus.target.collectAsState()
    val mine = target?.key == key && SearchFocus.now() != null
    val requester = remember { BringIntoViewRequester() }
    val mark = remember { Animatable(0f) }
    val tint = MaterialTheme.colorScheme.primary
    LaunchedEffect(mine) {
        if (!mine) return@LaunchedEffect
        // After the page has slid in and laid out.
        delay(300)
        runCatching { requester.bringIntoView() }
        mark.animateTo(1f, tween(200))
        delay(MARK_MS)
        mark.animateTo(0f, tween(600))
        SearchFocus.done(key)
    }
    this.bringIntoViewRequester(requester)
        .semantics { searchHighlighted = mine || mark.value > 0f }
        .drawBehind { if (mark.value > 0f) drawRect(tint.copy(alpha = 0.18f * mark.value)) }
}
