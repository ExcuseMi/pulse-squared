package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugin.api.AndroidPermission
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A tap on Allow checks now: a check that cannot tell is unknown (all asked), never "nothing missing"; nothing missing
 * says so; a plugin that cannot be used now is said, not asked. Every step is logged.
 */
class PermissionAskerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() = scope.cancel()

    private val steps = AndroidPermission("android.permission.health.WRITE_STEPS", "writing to Health Connect")
    private val sleep = AndroidPermission("android.permission.health.WRITE_SLEEP", "writing to Health Connect")
    private val access = PluginAccess(androidPermissions = listOf(steps, sleep))

    private val asked: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
    private val logs: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val already: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val unusable: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private fun asker(cache: PluginPermissionCache, status: AskStatus? = null) = PermissionAsker(
        scope, check = { cache.checkNow(it) }, required = cache::required, request = { _, m -> m.map { it.name } }, emit = { asked += it },
        status = { status }, log = { _, l -> logs += l }, already = { already += it }, unusable = { id, _ -> unusable += id },
    )

    private fun cache(own: suspend () -> Set<String>?, timeoutMs: Long = 5_000) =
        PluginPermissionCache(scope, access = { access }, granted = { false }, ownCheck = { own() }, timeoutMs = timeoutMs)


    @Test fun aFailedCheckIsUnknownAndAsksForAll() = runBlocking {
        val c = cache({ throw IllegalStateException("Health Connect not_installed") })
        assertNull(c.checkNow("hc").missing)
        assertEquals("unknown is not kept as nothing missing", emptyList<AndroidPermission>(), c.of("hc"))
        asker(c).ask("hc").join()
        assertEquals(listOf(listOf(steps.name, sleep.name)), asked.toList())
        assertEquals(listOf("permission asked: status unknown (check failed: IllegalStateException: Health Connect not_installed), asking 2: WRITE_STEPS, WRITE_SLEEP"), logs.toList())
    }

    @Test fun aCheckOverTheLimitIsUnknownAndKeepsTheAnswerBefore() = runBlocking {
        var slow = false
        val c = cache({ if (slow) delay(10_000); setOf(steps.name) }, timeoutMs = 200)
        assertEquals(listOf(steps), c.check("hc"))
        slow = true
        val now = c.checkNow("hc")
        assertNull(now.missing)
        assertTrue(now.why!!.startsWith("no answer"))
        assertEquals(listOf(steps), c.of("hc"))
    }

    @Test fun onlyWhatIsMissingIsAsked() = runBlocking {
        asker(cache({ setOf(sleep.name) }), AskStatus("available", true)).ask("hc").join()
        assertEquals(listOf(listOf(sleep.name)), asked.toList())
        assertEquals(listOf("permission asked: status available, asking 1: WRITE_SLEEP"), logs.toList())
    }

    @Test fun nothingMissingIsSaidAndNothingAsked() = runBlocking {
        asker(cache({ emptySet() }), AskStatus("available", true)).ask("hc").join()
        assertTrue(asked.isEmpty())
        assertEquals(listOf("hc"), already.toList())
        assertEquals(listOf("permission asked: status available, nothing missing"), logs.toList())
    }

    @Test fun aPluginThatCannotBeUsedNowIsSaidNotAsked() = runBlocking {
        asker(cache({ setOf(steps.name) }), AskStatus("update_required", false)).ask("hc").join()
        assertTrue(asked.isEmpty())
        assertEquals(listOf("hc"), unusable.toList())
        assertEquals(listOf("permission asked: status update_required, not asked (cannot be used now)"), logs.toList())
    }
}
