package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugins.ui.listLine
import io.github.excusemi.pulsesquared.plugins.ui.rowOf
import io.github.excusemi.pulsesquared.plugins.ui.sectionsOf

import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginDependency
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.RequiredApp
import io.github.excusemi.pulsesquared.plugin.api.RequiredApproval
import io.github.excusemi.pulsesquared.plugin.api.RequiredPermission
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.mockk.mockk
import java.io.File
import java.util.ServiceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A plugin's dependencies outside the app: checked generically, unmet = disabled with the reason, lost while on = paused. */
class PluginDependenciesTest {
    private val installed = HashMap<String, Long>()
    private val granted = HashSet<String>()
    private var approved = false
    private val check = DependencyCheck({ installed[it] }, { it in granted }, { approved }, sdk = 33)

    private val companion = RequiredApp("com.example.companion", "Companion for TRMNL", minVersionCode = 5)

    @Test fun aMissingAppIsUnmetWithItsNameAndInstall() = runBlocking {
        val u = check.firstUnmet(listOf(companion))!!
        assertEquals("Needs Companion for TRMNL", u.reason)
        assertEquals("Install", u.action.label)
        assertEquals(DependencyCheck.storeUrl("com.example.companion"), (u.action as DependencyAction.Install).url)
        assertTrue(u.missingApp)
    }

    @Test fun anInstalledAppIsMetAndAnOldOneAsksForAnUpdate() = runBlocking {
        installed["com.example.companion"] = 5
        assertNull(check.firstUnmet(listOf(companion)))
        installed["com.example.companion"] = 4
        val u = check.firstUnmet(listOf(companion))!!
        assertEquals("Needs a newer Companion for TRMNL", u.reason)
        assertEquals("Update", u.action.label)
    }

    @Test fun anAlternativeAppOrTheSystemsOwnCounts() = runBlocking {
        val tasker = RequiredApp("net.dinglisch.android.taskerm", "Tasker, MacroDroid or Automate", alternatives = listOf("com.arlosoft.macrodroid"))
        assertEquals("Needs Tasker, MacroDroid or Automate", check.firstUnmet(listOf(tasker))?.reason)
        installed["com.arlosoft.macrodroid"] = 1
        assertNull(check.firstUnmet(listOf(tasker)))
        val hc = RequiredApp("com.google.android.apps.healthdata", "Health Connect", builtInFromSdk = 34)
        assertEquals("Needs Health Connect", check.firstUnmet(listOf(hc))?.reason)
        assertNull("part of Android 14", DependencyCheck({ null }, { false }, { false }, sdk = 34).firstUnmet(listOf(hc)))
    }

    @Test fun anApprovalAndAPermissionHaveTheirOwnAction() = runBlocking {
        val approval = RequiredApproval("access in Tasker", granted = { true })
        assertEquals("Open", check.firstUnmet(listOf(approval))?.action?.label)
        assertEquals("Needs access in Tasker", check.firstUnmet(listOf(approval))?.reason)
        approved = true
        assertNull(check.firstUnmet(listOf(approval)))
        val perm = RequiredPermission("android.permission.POST_NOTIFICATIONS", "its notifications")
        assertEquals("Needs permission: its notifications", check.firstUnmet(listOf(perm))?.reason)
        assertEquals("Allow", check.firstUnmet(listOf(perm))?.action?.label)
        granted += "android.permission.POST_NOTIFICATIONS"
        assertNull(check.firstUnmet(listOf(perm)))
    }

    @Test fun anApprovalCheckThatThrowsOrHangsIsNotGiven() = runBlocking {
        val throwing = DependencyCheck({ null }, { false }, { error("boom") }, sdk = 33)
        assertEquals("Open", throwing.firstUnmet(listOf(RequiredApproval("x", granted = { true })))?.action?.label)
        val hanging = DependencyCheck({ null }, { false }, { kotlinx.coroutines.delay(60_000); true }, sdk = 33, approvalLimitMs = 50)
        assertEquals("Open", hanging.firstUnmet(listOf(RequiredApproval("x", granted = { true })))?.action?.label)
    }

    // --- The switch and the runtime ---

    private class Mem : io.github.excusemi.pulsesquared.watch.KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private class P(override val dependencies: List<PluginDependency>) : WatchPlugin {
        override val id = "trmnl"
        override val name = "TRMNL"
        override val apiVersion = PluginApi.VERSION
        override val version = "1"
        override val access = io.github.excusemi.pulsesquared.plugin.api.PluginAccess()
        var starts = 0
        override suspend fun activate(host: PluginHost) { starts++ }
        override suspend fun deactivate() {}
        override suspend fun onEvent(event: WatchEvent) {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private class Setup(deps: List<PluginDependency>, scope: CoroutineScope, check: DependencyCheck) {
        val kv = Mem()
        val toggles = PluginToggles(kv)
        val plugin = P(deps)
        val runtime = PluginRuntime(scope, hostFor = { mockk(relaxed = true) }, log = { _, _ -> }).also { it.register(listOf(plugin)) }
        val cache = PluginDependencyCache({ plugin.dependencies }, check)
        val paused = mutableListOf<String>()
        val resumed = mutableListOf<String>()
        val board = PluginSwitchboard(toggles, runtime, unmet = { cache.of(it)?.reason }, onPaused = { _, why -> paused += why }, onResumed = { resumed += it })
    }

    @Test fun anUnmetDependencyKeepsTheSwitchFromTurningOn() = runBlocking {
        val s = Setup(listOf(companion), scope, check)
        s.cache.refresh(listOf("trmnl"))
        assertFalse("refused", s.board.set("trmnl", true))
        assertFalse(s.toggles.isOn("trmnl", default = false))
        assertEquals(PluginState.Off, s.runtime.state("trmnl"))
        // Installed: it can be switched on.
        installed["com.example.companion"] = 9
        s.cache.refresh(listOf("trmnl"))
        assertTrue(s.board.set("trmnl", true))
        assertEquals(PluginState.Active, s.runtime.state("trmnl"))
    }

    @Test fun removedWhileOnItPausesWithTheReasonKeepsItsSettingsAndStartsAgainWhenBack() = runBlocking {
        installed["com.example.companion"] = 9
        val s = Setup(listOf(companion), scope, check)
        s.cache.refresh(listOf("trmnl"))
        s.board.set("trmnl", true)
        s.kv.put("plugin.trmnl.url", "kept")
        assertEquals(PluginState.Active, s.runtime.state("trmnl"))

        installed.remove("com.example.companion")
        assertTrue("the answer changed", s.cache.refresh(listOf("trmnl")))
        s.board.dependenciesChanged()
        assertEquals(PluginState.Off, s.runtime.state("trmnl"))
        assertTrue("paused", s.board.isPaused("trmnl"))
        assertTrue("still switched on", s.toggles.isOn("trmnl", default = false))
        assertEquals("kept", s.kv.get("plugin.trmnl.url"))
        assertEquals(listOf("Needs Companion for TRMNL"), s.paused)
        // Checked again without a change: no second event.
        s.board.dependenciesChanged()
        assertEquals(1, s.paused.size)

        installed["com.example.companion"] = 9
        s.cache.refresh(listOf("trmnl"))
        s.board.dependenciesChanged()
        assertEquals(PluginState.Active, s.runtime.state("trmnl"))
        assertFalse(s.board.isPaused("trmnl"))
        assertEquals(listOf("trmnl"), s.resumed)
    }

    @Test fun atStartAPluginWhoseAppIsGoneIsPausedNotStarted() = runBlocking {
        val s = Setup(listOf(companion), scope, check)
        s.toggles.set("trmnl", true)
        s.cache.refresh(listOf("trmnl"))
        s.board.startAll()
        assertEquals(0, s.plugin.starts)
        assertTrue(s.board.isPaused("trmnl"))
    }

    // --- The list and the page ---

    private val p = FakePlugin(id = "trmnl", name = "TRMNL")
    private val missing = Unmet("Needs Companion for TRMNL", DependencyAction.Install("https://x"))

    @Test fun aPluginWhoseAppIsMissingIsUnderOtherAppsUnlessItWasOn() {
        val off = rowOf("trmnl", p, PluginState.Off, null, emptyList(), missing, paused = false)
        assertEquals("Needs Companion for TRMNL", off.status)
        assertEquals(listOf("trmnl"), sectionsOf(listOf(off)).otherApps.map { it.id })
        assertTrue(sectionsOf(listOf(off)).official.isEmpty())
        val paused = rowOf("trmnl", p, PluginState.Off, null, emptyList(), missing, paused = true)
        assertTrue(paused.on)
        assertEquals("Paused: Needs Companion for TRMNL", paused.status)
        assertEquals(listOf("trmnl"), sectionsOf(listOf(paused)).official.map { it.id })
        val ok = rowOf("trmnl", p, PluginState.Active, PluginHealth(okText = "Sent 14:05"), emptyList(), null, paused = false)
        assertEquals("On, sent 14:05", ok.status)
        assertEquals(listOf("trmnl"), sectionsOf(listOf(ok)).official.map { it.id })
    }

    @Test fun theLastErrorIsTheLineOfAPluginThatIsOn() {
        assertEquals("On, not connected: Login refused", listLine(PluginState.Active, PluginHealth("Not connected: Login refused", 1, 1, "Connected")))
        assertEquals("Off", listLine(PluginState.Off, PluginHealth(okText = "Connected")))
        assertEquals("On", listLine(PluginState.Active, null))
    }

    /** Android 11 and newer hide another app from the host unless the plugin's manifest names it under queries. */
    @Test fun everyRequiredAppOfABundledPluginIsInItsManifestsQueries() {
        val plugins = ServiceLoader.load(WatchPlugin::class.java, WatchPlugin::class.java.classLoader).toList()
        val manifests = File("../plugins").listFiles()!!.mapNotNull { File(it, "src/main/AndroidManifest.xml").takeIf(File::isFile) }
        val queried = manifests.flatMap { f -> Regex("""<package android:name="([^"]+)"""").findAll(f.readText()).map { it.groupValues[1] }.toList() }.toSet()
        val required = plugins.flatMap { it.dependencies }.filterIsInstance<RequiredApp>().flatMap { listOf(it.packageName) + it.alternatives }
        assertTrue("some bundled plugin declares an app", required.isNotEmpty())
        assertEquals("packages missing under <queries>", emptyList<String>(), required.filter { it !in queried })
    }
}
