package io.github.excusemi.pulsesquared.i18n

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.events.Actor
import io.github.excusemi.pulsesquared.events.Event
import io.github.excusemi.pulsesquared.events.EventField
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.github.excusemi.pulsesquared.log.EventText
import io.github.excusemi.pulsesquared.plugin.api.PluginAccess
import io.github.excusemi.pulsesquared.plugin.api.PluginApi
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginLocale
import io.github.excusemi.pulsesquared.plugin.api.PluginStatus
import io.github.excusemi.pulsesquared.plugin.api.WatchEvent
import io.github.excusemi.pulsesquared.plugin.api.WatchPlugin
import io.github.excusemi.pulsesquared.plugins.AppPluginHost
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.mockk.mockk
import java.util.Locale
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The App log is English only: with the app in Dutch the lines made of shown texts are still written in English. */
@RunWith(RobolectricTestRunner::class)
class LogEnglishTest {
    @Before fun setUp() {
        Events.install(null, Executor { it.run() })
        Events.clear()
        Events.sink = {}
        AppLocale.current = PluginLocale(listOf("nl", "en"), appLanguage = "nl")
    }

    @After fun tearDown() {
        AppLocale.current = PluginLocale.DEFAULT
        Events.clear()
    }

    private val plugin = object : WatchPlugin {
        override val id = "p"
        override val name = "P"
        override val version = "1"
        override val apiVersion = PluginApi.VERSION
        override val access = PluginAccess()
        override val strings = mapOf(
            "en" to mapOf("not_connected" to "Not connected: {why}", "login" to "Login refused", "connected" to "Connected to {host}"),
            "nl" to mapOf("not_connected" to "Niet verbonden: {why}", "login" to "Aanmelden geweigerd", "connected" to "Verbonden met {host}"),
        )
        override suspend fun activate(host: PluginHost) {}
        override suspend fun deactivate() {}
        override suspend fun onEvent(event: WatchEvent) {}
    }

    @Test fun aPluginsStatusInDutchIsLoggedInEnglish() {
        val host = AppPluginHost(mockk(relaxed = true), plugin)
        // A text filled into another one, as the plugins build their lines.
        host.status(PluginStatus.Error(host.t("not_connected", mapOf("why" to host.t("login")))))
        host.status(PluginStatus.Ok(host.t("connected", mapOf("host" to "broker.local"))))
        // Only this plugin's two lines: a stray event of an earlier test in the same JVM may come in between.
        val error = Events.events.value.first { it.kind == EventKind.PLUGIN_ERROR_RECEIVED }
        val ok = Events.events.value.first { it.kind == EventKind.PLUGIN_STATUS_CHANGED && it.fields[EventText.MESSAGE]?.value == "Verbonden met broker.local" }
        assertEquals("Niet verbonden: Aanmelden geweigerd", error.fields[EventText.MESSAGE]?.value)
        assertEquals("Not connected: Login refused", EventText.logWords(error))
        assertEquals("Connected to broker.local", EventText.logWords(ok))
    }

    @Test fun aPluginsOwnEnglishLineIsTheOneLogged() {
        val host = AppPluginHost(mockk(relaxed = true), plugin)
        host.status(PluginStatus.Ok("Map PulseSquaredPlugins", "Folder PulseSquaredPlugins"))
        assertEquals("Folder PulseSquaredPlugins", EventText.logWords(Events.events.value.first()))
    }

    /** "Bijgewerkt naar" was the Recent row of the update mirrored as a second, Dutch log line. */
    @Test fun aRecentRowWithItsOwnLogLineElsewhereIsNoLogLine() {
        val e = Event("1", EventKind.PLUGIN_STATUS_CHANGED, Actor.app(), 0L, "UTC",
            fields = mapOf(EventText.MESSAGE to EventField("Bijgewerkt naar 0.1.383"), EventText.LOG to EventField("")))
        assertNull(EventText.logWords(e))
        assertEquals("Bijgewerkt naar 0.1.383", EventText.line(e))
    }

    /** "custom steps (otherwise, klaar met rijden)" and "(case 6, afgelopen nacht is binnen)" were logged in Dutch. */
    @Test fun theWatchFacesReasonIsLoggedInEnglishInADutchApp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val dutch = base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag("nl")) })
        val face = io.github.excusemi.pulsesquared.autoface.Face.CUSTOM_STEPS
        val otherwise = io.github.excusemi.pulsesquared.conditions.Pick(face, -1)
        assertEquals("klaar met rijden", io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.reasonText(dutch, io.github.excusemi.pulsesquared.autoface.Reason.DRIVE_OVER, null))
        assertEquals("otherwise, drive over", io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.caseWhyText(dutch, otherwise, io.github.excusemi.pulsesquared.autoface.Reason.DRIVE_OVER, null, null))
        assertEquals("case 6, last night is in", io.github.excusemi.pulsesquared.autoface.AutoFaceRunner.caseWhyText(dutch,
            io.github.excusemi.pulsesquared.conditions.Pick(face, 5), io.github.excusemi.pulsesquared.autoface.Reason.LAST_NIGHT, null, null))
    }

    @Test fun theAppsStringsForTheLogAreEnglishInADutchApp() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val dutch = base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag("nl")) })
        val nl = dutch.getString(R.string.update_updated_to, "1.0")
        val en = AppLanguage.english(dutch).getString(R.string.update_updated_to, "1.0")
        assertEquals(base.getString(R.string.update_updated_to, "1.0"), en)
        assert(nl != en) { "the Dutch text is $nl" }
    }
}
