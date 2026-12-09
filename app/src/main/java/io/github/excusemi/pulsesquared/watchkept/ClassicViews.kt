package io.github.excusemi.pulsesquared.watchkept

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.hour24
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import java.time.ZoneId

/** A kept value of a watch's page: the value as last read ([value] null: never read), and when ([atMs]). */
data class Kept<T>(val value: T?, val atMs: Long = 0L)

/** "Read at 06:31." (with [text], another line that names the time): when the values above or below were read. */
@Composable
fun ReadAtNote(atMs: Long, text: Int = R.string.classic_read_at, nowMs: Long = System.currentTimeMillis()) {
    InfoNote(stringResource(text, readAt(atMs, nowMs)), modifier = Modifier.testTag("read-at"))
}

/** "06:31", "Mon 06:31", "3 Nov": when a value was read, in the reader's language and clock. */
@Composable
fun readAt(atMs: Long, nowMs: Long = System.currentTimeMillis()): String =
    ReadAt.text(atMs, nowMs, ZoneId.systemDefault(), LocalConfiguration.current.locales[0], hour24())
