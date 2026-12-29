package io.github.excusemi.pulsesquared.flavor

import android.content.Context
import androidx.compose.runtime.Composable

/**
 * The app's own updates: the built-in updater (app/src/updater: a check at the start, every 6 hours and when the app
 * comes to the front, the download, its checksum and the install), in both builds. The app reaches the updater only through [Flavor.updates].
 */
interface AppUpdates {
    /** At the app's start: a waiting download looked at again, the first check and the periodic one. */
    fun start(context: Context)

    /** The app came to the front: a check, unless one finished a short while ago (none where the build has no updater). */
    fun onForeground(context: Context) {}

    /** The app was just replaced by a newer version: what the updater left for the install goes. */
    fun onUpdated(context: Context)

    /**
     * Settings > About: the update rows and the note where updates come from, inside the Version group between the
     * App version and Details (none where the build has no updater).
     */
    @Composable
    fun aboutRows(): List<@Composable () -> Unit> = emptyList()

    /**
     * The Devices page's view of the updater, so a person whose watch is not supported (yet) can still update: the
     * waiting build and the last check's line. Null where the build has no updater (no row, no menu entry).
     */
    @Composable
    fun devicesUpdate(): DevicesUpdate? = null

    /** "Check for updates" from the Devices page's menu. */
    fun checkNow(context: Context) {}

    /** Install on the Devices page: only a tap installs, as in About. */
    fun install(context: Context) {}

    /**
     * A downloaded build waits whose update row the person has not seen yet: the quiet dot on App settings and its
     * About row. Gone once the row showed for that version ([markSeen]); a newer version brings it back.
     */
    @Composable
    fun newUpdate(): Boolean = false

    /** The update row showed (About, the Devices page): no dot for the waiting version any more. */
    fun markSeen(context: Context) {}
}

/**
 * What the Devices page shows of the updater: [readyVersion] the waiting build's version (null: none), [status] the
 * last check's line, [whatsNew] one line of the release's notes (null: none), [installing] what the tapped install does now (null: none runs).
 */
data class DevicesUpdate(val readyVersion: String?, val status: String, val whatsNew: String? = null, val installing: String? = null)
