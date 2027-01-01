package io.github.excusemi.pulsesquared.providers.builtin.email

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.backup.ExportRules
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.providers.builtin.BuiltinMessage
import io.github.excusemi.pulsesquared.providers.core.FactStore
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The app's wiring of Email: the user and app password kept out of the app's store (so out of exports), out of
 * Android's backup and out of Remote help; the state kept on the phone; the provider's fact; a poll that hands mail
 * on per rule and sets the fact; IDLE only while a service holds the link.
 */
@RunWith(RobolectricTestRunner::class)
class EmailWiringTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val server = FakeImapServer()
    private val submitted = mutableListOf<Pair<String, BuiltinMessage>>()
    private val started = mutableListOf<String>()
    private val facts = FactStore { 1_796_199_303_000L }
    private val logs = mutableListOf<String>()
    private var on = setOf<String>()

    private fun clean() {
        kotlinx.coroutines.runBlocking { LocalDataStorage.deleteMatching(context) { it.startsWith("email.") || it.startsWith("src.app:email") } }
        context.getSharedPreferences(EmailRunner.SECRETS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Before fun setUp() {
        clean()
        EmailRunner.resetForTest()
        EmailRunner.connector = server
        EmailRunner.background = { it.run() }
        EmailRunner.startThread = { name, _ -> started += name }
        EmailRunner.submit = { _, key, m -> submitted += key to m }
        EmailRunner.log = { logs += it }
        EmailRunner.clock = { 1_796_199_303_000L }
        EmailRunner.facts = facts
        EmailRunner.routineWants = { _, _ -> on.isNotEmpty() }
        EmailRunner.factUsed = { _, _ -> true }
    }

    @After fun tearDown() {
        EmailRunner.resetForTest()
        io.github.excusemi.pulsesquared.providers.core.FactUse.resetForTest()
        EmailRunner.connector = TlsConnector
        EmailRunner.facts = FactStore.app
        clean()
    }

    private val account = EmailAccount("a1", "Work", EmailPreset.GMAIL, "imap.gmail.com", user = "ann@example.org", password = "abcd efgh ijkl mnop", instant = true,
        rules = listOf(EmailRule.inbox(), EmailRule("r1", RuleKind.SENDERS, values = listOf("boss@example.org"))))

    @Test fun credentialsStayOutOfTheAppStoreExportsBackupsAndRemoteHelp() {
        EmailRunner.add(context, account)
        EmailRunner.store(context).saveState("a1", EmailState(mapOf("INBOX" to FolderState(1, 10))))
        val all = LocalDataStorage.toJsonObject(context).let { o -> o.keys().asSequence().associateWith { o.get(it).toString() } }
        assertTrue(all.keys.contains(EmailStore.LIST))
        assertFalse(all.values.any { "ann@example.org" in it || "abcd efgh" in it })
        val (exported, _) = ExportRules.split(all)
        assertFalse("the state stays on the phone", exported.keys.any { it.startsWith(EmailStore.STATE) })
        val remote = EmailRunner.stateJson(context).toString()
        assertFalse(remote, "ann@example.org" in remote || "abcd" in remote)
        assertTrue(remote.contains("imap.gmail.com"))
        assertFalse("no log line names the user", logs.any { "ann@" in it })
        // Back with its secrets.
        val back = EmailRunner.store(context).account("a1")!!
        assertEquals("ann@example.org", back.user)
        assertEquals("abcd efgh ijkl mnop", back.password)
        assertEquals(account.rules, back.rules)
        // Android's backup leaves the secrets file out.
        listOf(R.xml.backup_rules, R.xml.data_extraction_rules).forEach { id ->
            val xml = context.resources.getXml(id)
            val excluded = mutableListOf<String>()
            while (xml.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) if (xml.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && xml.name == "exclude") excluded += xml.getAttributeValue(null, "path")
            assertTrue(excluded.contains("${EmailRunner.SECRETS}.xml"))
        }
        // Removed: the secrets go too.
        EmailRunner.remove(context, "a1")
        assertTrue(context.getSharedPreferences(EmailRunner.SECRETS, Context.MODE_PRIVATE).all.isEmpty())
        assertNull(EmailRunner.store(context).account("a1"))
    }

    @Test fun theProviderDeclaresTheFact() {
        EmailRunner.add(context, account)
        EmailRunner.install(context)
        val p = ProviderRegistry.app.refresh().first { it.id == EmailSupplier.ID }
        assertEquals(listOf(EmailSupplier.factId("a1")), p.conditions.map { it.id })
        assertEquals("Unread mail from important senders", p.conditions.single().name)
        assertTrue(EmailRunner.pollWanted(context))
        // No senders rule: no fact.
        assertTrue(EmailSupplier.provider(null, listOf(account.copy(rules = listOf(EmailRule.inbox())))).conditions.isEmpty())
    }

    @Test fun aPollHandsMailOnPerRuleAndSetsTheFact() {
        EmailRunner.add(context, account)
        on = setOf(EmailSupplier.key("a1", "r1"))
        EmailRunner.poll(context)
        assertTrue(submitted.isEmpty())
        server.add("INBOX", 1, "The Boss <boss@example.org>", "Lunch?", date = "Wed, 02 Dec 2026 09:14:03 +0100")
        server.add("INBOX", 2, "x@example.org", "Other")
        EmailRunner.poll(context)
        // A routine listens to the account: every rule hands its mail on (the Inbox both, the senders rule the boss).
        assertEquals(listOf(EmailSupplier.key("a1", "inbox"), EmailSupplier.key("a1", "r1"), EmailSupplier.key("a1", "inbox")), submitted.map { it.first })
        assertEquals("The Boss", submitted.single { it.first == EmailSupplier.key("a1", "r1") }.second.title)
        assertEquals(true, facts.fact(EmailSupplier.factKey("a1"))?.value)
        assertTrue(logs.toString(), logs.any { it.startsWith("Email imap.gmail.com Work: ") && " new" in it })
        // Nothing on and no rule uses the fact: the account is not opened.
        on = emptySet()
        EmailRunner.factUsed = { _, _ -> false }
        val opens = server.opens
        EmailRunner.poll(context)
        assertEquals(opens, server.opens)
    }

    /** Review 01-01 routines 3: no routine waits for the account's mail and no rule uses its fact: no job, no IDLE. */
    @Test fun anAccountNothingWaitsForCostsNothingAndStartsAtOnce() {
        EmailRunner.factUsed = { _, _ -> false }
        EmailRunner.install(context)
        EmailRunner.add(context, account)
        assertFalse(EmailRunner.pollWanted(context))
        EmailRunner.serviceUp(context, "link-foreground-service")
        assertTrue(started.isEmpty())
        // A routine on its mail is turned on: IDLE at once, and the job.
        on = setOf(EmailSupplier.key("a1", "r1"))
        io.github.excusemi.pulsesquared.providers.core.FactUse.changed(context)
        assertEquals(listOf("email-idle-a1"), started)
        assertTrue(EmailRunner.pollWanted(context))
        on = emptySet()
        io.github.excusemi.pulsesquared.providers.core.FactUse.changed(context)
        assertTrue(EmailRunner.idling().isEmpty())
        // A rule that uses the fact of its senders keeps it read too.
        EmailRunner.factUsed = { _, _ -> true }
        io.github.excusemi.pulsesquared.providers.core.FactUse.changed(context)
        assertEquals(setOf("a1"), EmailRunner.idling())
        EmailRunner.serviceDown(context, "link-foreground-service")
    }

    @Test fun idleRunsOnlyWhileAServiceHoldsTheLink() {
        EmailRunner.add(context, account)
        assertTrue(started.isEmpty())
        EmailRunner.serviceUp(context, "link-foreground-service")
        assertEquals(listOf("email-idle-a1"), started)
        assertEquals(setOf("a1"), EmailRunner.idling())
        EmailRunner.update(context, account.copy(instant = false), "instant off")
        assertTrue(EmailRunner.idling().isEmpty())
        EmailRunner.serviceDown(context, "link-foreground-service")
        assertTrue(EmailRunner.idling().isEmpty())
    }
}
