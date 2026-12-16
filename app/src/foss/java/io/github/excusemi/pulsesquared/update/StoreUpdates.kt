package io.github.excusemi.pulsesquared.update

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.flavor.AppUpdates
import io.github.excusemi.pulsesquared.ui.design.InfoNote
import io.github.excusemi.pulsesquared.ui.design.Space

/** The foss build has no updater: the store it came from updates it. About shows only where updates come from. */
object StoreUpdates : AppUpdates {
    override fun start(context: Context) {}
    override fun onUpdated(context: Context) {}

    @Composable
    override fun aboutRows(): List<@Composable () -> Unit> = storeRows()
}

/** About's note in the foss build: updates come from the store. */
fun storeRows(): List<@Composable () -> Unit> = listOf({
    InfoNote(stringResource(R.string.update_from), Modifier.padding(horizontal = Space.inner - 4.dp, vertical = 12.dp).testTag(STORE_UPDATES_TAG))
})

const val STORE_UPDATES_TAG = "about-update-from"
