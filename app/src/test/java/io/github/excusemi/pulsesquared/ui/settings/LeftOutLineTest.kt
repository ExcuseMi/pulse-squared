package io.github.excusemi.pulsesquared.ui.settings

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The secrets to enter again after an import read as names, not as storage keys ("home_assistant_mqtt: ha.token"). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class LeftOutLineTest {
    private val names = mapOf("home_assistant_mqtt" to "Home Assistant", "trmnl" to "TRMNL", "jsruntime" to "JavaScript runtime")
    private fun line(entry: String) = leftOutLine(entry, names, ApplicationProvider.getApplicationContext<android.content.Context>()::getString)

    @Test fun aSecretShowsWhoseItIsAndWhatItsPageCallsIt() {
        assertEquals("Home Assistant: Access token", line("home_assistant_mqtt: ha.token"))
        assertEquals("TRMNL: Web address", line("trmnl: url"))
        assertEquals("Calendar links", line("jsruntime: calendar.link.l1.secret_url"))
        assertEquals("hello: Secret settings", line("jsruntime: hello.secret"))
        assertEquals("Nextcloud Talk: App password", line("message_secrets: talk.password"))
        assertEquals("Telegram: Bot token", line("message_secrets: telegram.token"))
        assertEquals("ntfy: Password", line("ntfy_secrets: password"))
        assertEquals("Email: App password", line("email_secrets: password"))
    }

    @Test @Config(qualifiers = "nl") fun inDutch() {
        assertEquals("Agendalinks", line("jsruntime: calendar.link.l1.secret_url"))
        assertEquals("Nextcloud Talk: App-wachtwoord", line("message_secrets: talk.password"))
    }

    @Test @Config(qualifiers = "de") fun inGerman() {
        assertEquals("Kalenderlinks", line("jsruntime: calendar.link.l1.secret_url"))
        assertEquals("Nextcloud Talk: App-Passwort", line("message_secrets: talk.password"))
    }

    @Test fun anUnknownPluginKeepsItsIdAndAnAppKeyStaysAsItIs() {
        assertEquals("old_plugin: api key", line("old_plugin: my.api_key"))
        assertEquals("update_channel", line("update_channel"))
    }
}
