package io.github.excusemi.pulsesquared.i18n

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The notification channels' names and descriptions (Android's notification settings show them) come from string
 * resources: a literal given to NotificationChannel(...) or to a channel's `description` is a finding, in the app
 * and the plugins.
 */
class NotificationChannelTextTest {
    @Test fun channelNamesAndDescriptionsAreResources() {
        val found = listOf(File("src/main/java"), File("src/updater/java"), File("../plugins")).flatMap { r ->
            r.walkTopDown().filter { it.extension == "kt" && "/upstream/" !in it.invariantSeparatorsPath }.toList()
        }.flatMap { f -> matches(f.readText()).map { "${f.name}: $it" } }
        assertEquals(emptyList<String>(), found)
    }

    companion object {
        private val PATTERNS = listOf(
            Regex("""NotificationChannel\(\s*[^,()]+,\s*"[^"]*""""),
            Regex("""\bdescription\s*=\s*"[^"]*[A-Za-z]{2}[^"]*""""),
        )

        fun matches(code: String): List<String> = PATTERNS.flatMap { p -> p.findAll(code).map { it.value.take(100) } }
    }
}

class NotificationChannelTextRulesTest {
    @Test fun findsLiteralsAndLetsResourcesPass() {
        assertEquals(1, NotificationChannelTextTest.matches("""NotificationChannel(CHANNEL_ID, "App updates", IMPORTANCE)""").size)
        assertEquals(1, NotificationChannelTextTest.matches("""apply { description = "When the link drops" }""").size)
        assertEquals(0, NotificationChannelTextTest.matches("""NotificationChannel(CHANNEL_ID, context.getString(R.string.channel_app_updates), IMPORTANCE)""").size)
    }
}
