package io.github.excusemi.pulsesquared.multiwatch

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The guard: code outside ui/ names its watch. A read of the focus (the focused session, the library's single-watch
 * link, the opened-or-connected key) or a call without a watch is allowed only where it is today ([ALLOWED]: file,
 * kind and count). The list may only shrink: a new use, or more uses in a file, fails; a use that went away fails too
 * until its line here is lowered or removed, so the list stays the true inventory.
 *
 * Watches.kt resolves a call that names no watch (the acting watch, then the opened one, then the only one); it is
 * excluded by name, with each of its functions listed ([ADAPTERS]): a new one must be added there on purpose. Its
 * resolving calls elsewhere are in the inventory (kind "Watches").
 */
class FocusGuardTest {
    /** The app's code: main and the testing build's own folder. */
    private val roots = listOf("main", "testing").map { File("src/$it/java/io/github/excusemi/pulsesquared") }

    /** What counts as reading the focus or calling without a watch, by kind. */
    private val kinds = linkedMapOf(
        "CurrentWatch" to Regex("""\bCurrentWatch\.(?:key|keyOrLast)\("""),
        "WatchInfo" to Regex("""(?<![\w.])(?:org\.avmedia\.gshockapi\.)?WatchInfo\.[a-z]"""),
        "serviceFound" to Regex("""\bConnection\.serviceFound"""),
        "currentSession" to Regex("""\bcurrentSession\b"""),
        "activeSession" to Regex("""\bactiveSession\b"""),
        "sessionState" to Regex("""\bsessionState\b"""),
        "isReady" to Regex("""\bsessionManager\.isReady\b"""),
        "connectedAddress" to Regex("""\bconnectedAddress\(\)"""),
        "disconnect()" to Regex("""\.disconnect\(\)"""),
        "Watches" to Regex("""\bWatches\.(?:only|acting|actingAddress|actingTransfer|current|name|address)\("""),
        "singleLink" to Regex("""\bcasio\.WatchLink\.(?:single|api|watchInfo)\b"""),
    )

    /** The functions of data/repository/Watches.kt, by name. */
    private val ADAPTERS = listOf(
        "install", "eachWatch", "events", "all", "transferOf", "anyTransfer", "actingTransfer", "of", "only", "actingAddress",
        "acting", "info", "current", "nameOf", "name", "address", "runActionsWatch", "reset",
    )

    /** The known uses (merged with the per-link library), "file|kind|count", paths under the app's package. */
    private val ALLOWED = listOf(
        "AppNavigationHost.kt|sessionState|5",
        "AppNavigationViewModel.kt|activeSession|1",
        "AppNavigationViewModel.kt|sessionState|2",
        "AppScreenState.kt|activeSession|1",
        "AppScreenState.kt|sessionState|4",
        "BottomNavigationBarWithPermissions.kt|disconnect()|1",
        "BottomNavigationBarWithPermissions.kt|sessionState|9", // +1: the watch picker falls back to the one session without per-watch cards
        "GShockApplication.kt|CurrentWatch|1",
        "MainEventHandler.kt|CurrentWatch|1",
        "catalog/CatalogStore.kt|CurrentWatch|3",
        "catalog/CatalogStore.kt|Watches|1",
        "conditions/LiveConditions.kt|CurrentWatch|3",
        "conditions/WhenRunner.kt|CurrentWatch|2",
        "data/repository/GShockRepository.kt|Watches|3",
        "data/repository/GShockRepository.kt|disconnect()|1",
        "history/HistoryDb.kt|CurrentWatch|1",
        "history/HistoryStore.kt|CurrentWatch|1",
        "history/LastReadStore.kt|CurrentWatch|3",
        "history/StoredHealth.kt|Watches|1",
        "history/WorkoutStore.kt|CurrentWatch|1",
        "logupload/LogUpload.kt|Watches|1",
        "logupload/WatchData.kt|Watches|1",
        "notifications/NotificationAccess.kt|CurrentWatch|1",
        "plugins/PluginHub.kt|CurrentWatch|1",
        "plugins/PluginHub.kt|Watches|1",
        "plugins/PluginHub.kt|currentSession|1",
        "plugins/PluginHubDelivery.kt|Watches|1",
        "plugins/PluginHubWatchIdentity.kt|Watches|1",
        "remotehelp/RemoteSetup.kt|CurrentWatch|1",
        // A routine for every watch runs its phone-only steps as the watch shown.
        "routine/live/LiveRoutines.kt|CurrentWatch|1",
        // Permissions are phone-wide: the page asks whether the shown watch sends phone notifications or uses steps actions.
        "permissions/AppPermissions.kt|CurrentWatch|1",
        "remotehelp/RemoteState.kt|CurrentWatch|1",
        "remotehelp/RemoteState.kt|currentSession|3",
        "remotehelp/RemoteState.kt|sessionState|1",
        "services/DeviceManager.kt|sessionState|1",
        "session/ScreenWatch.kt|CurrentWatch|1",
        "session/ScreenWatch.kt|Watches|2",
        "session/Session.kt|disconnect()|1",
        "session/SessionEventBridge.kt|connectedAddress|1",
        "session/SessionManager.kt|activeSession|9",
        "session/SessionManager.kt|connectedAddress|1",
        "session/SessionManager.kt|currentSession|1",
        "session/SessionManager.kt|sessionState|2",
        "session/WatchRoles.kt|WatchInfo|2",
        "smartalarm/SmartAlarmRunner.kt|CurrentWatch|2",
        // +1: the alarm write asks the short interval of the link the repository writes on, found the same way.
        "smartalarm/SmartAlarmRunner.kt|Watches|2",
        "time/WatchTime.kt|CurrentWatch|1",
        "utils/NightGuard.kt|CurrentWatch|1",
        "watch/AppStores.kt|CurrentWatch|1",
        "watch/CurrentWatch.kt|Watches|1",
        "watch/PerWatch.kt|CurrentWatch|1",
        "watchkept/ClassicRead.kt|WatchInfo|1",
        "watchvalues/RawSettings.kt|CurrentWatch|2",
        "watchvalues/RawSettings.kt|Watches|1",
        "watchvalues/RawWatchRequest.kt|Watches|1",
        "watchvalues/WatchCaps.kt|Watches|1",
        "watchvalues/WatchVariables.kt|CurrentWatch|2",
        "watchvalues/WatchVariables.kt|Watches|4",
        // The home screen widget is a screen: the watch Today shows, else the last one connected.
        "widget/HomeWidget.kt|CurrentWatch|1",
    )

    private fun scan(): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (root in roots) root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val path = f.relativeTo(root).invariantSeparatorsPath
            if (path.startsWith("ui/") || path == "data/repository/Watches.kt") return@forEach
            f.readLines().forEach { line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")) return@forEach
                val code = line.replace(Regex("//.*$"), "")
                kinds.forEach { (kind, re) ->
                    val n = re.findAll(code).count()
                    if (n > 0) out.merge("$path|$kind", n, Int::plus)
                }
            }
        }
        return out
    }

    @Test fun noNewFocusReadOrWatchlessCallOutsideTheScreens() {
        val allowed = ALLOWED.associate { it.substringBeforeLast('|') to it.substringAfterLast('|').toInt() }
        val grown = scan().filter { (k, n) -> n > (allowed[k] ?: 0) }.map { (k, n) -> "$k: $n (allowed ${allowed[k] ?: 0})" }
        assertEquals("a new read of the focus or a call without its watch: name the watch instead", emptyList<String>(), grown.sorted())
    }

    @Test fun theAllowListOnlyShrinks() {
        val found = scan()
        val stale = ALLOWED.filter { e -> (found[e.substringBeforeLast('|')] ?: 0) < e.substringAfterLast('|').toInt() }
        assertEquals("fewer uses now: lower or remove these lines of ALLOWED", emptyList<String>(), stale)
    }

    @Test fun theAdaptersAreListedByName() {
        val src = File(roots[0], "data/repository/Watches.kt").readText()
        val funs = Regex("""(?m)^\s*(?:internal |private )?fun\s+(\w+)\(""").findAll(src).map { it.groupValues[1] }.toList()
        assertEquals("every function of Watches.kt is listed, and only those", ADAPTERS.sorted(), funs.sorted())
        assertTrue("the app never reaches the library's single-watch link", "casio.WatchLink" !in src)
        assertTrue("LinkFocus.kt is gone", !File(roots[0], "data/repository/LinkFocus.kt").exists())
    }

    @Test fun theGuardSeesWhatItLooksFor() {
        val probe = "val k = CurrentWatch.key(); WatchInfo.getName(); sessionManager.currentSession.value; repository.disconnect()"
        assertEquals(setOf("CurrentWatch", "WatchInfo", "currentSession", "disconnect()"), kinds.filterValues { it.containsMatchIn(probe) }.keys)
        assertTrue("the per-link lookup is not a focus read", kinds.values.none { it.containsMatchIn("Watches.of(a); LinkWatchInfo.x") })
    }
}
