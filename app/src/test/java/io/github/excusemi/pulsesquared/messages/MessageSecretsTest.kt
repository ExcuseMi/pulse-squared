package io.github.excusemi.pulsesquared.messages

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.backup.AppDataFiles
import io.github.excusemi.pulsesquared.backup.AppDataTransfer
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Messages page's accounts stay on the phone: their own file, left out of backups and exports; a send never logs them. */
@RunWith(RobolectricTestRunner::class)
class MessageSecretsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val token = "123456789:AAH-secret-bot-token-value"

    @Test fun theAccountsAreInTheirOwnFileAndNotInAnExport() {
        val store = MessagesRunner.store(context)
        store.set(MessagesStore.TELEGRAM_TOKEN, token)
        store.set(MessagesStore.TALK_PASSWORD, "abcde-fghij-klmno")
        assertEquals(token, context.getSharedPreferences(MessagesRunner.SECRETS, Context.MODE_PRIVATE).getString(MessagesStore.TELEGRAM_TOKEN, null))
        assertTrue(store.get().telegramReady)
        assertEquals(emptyMap<String, Any>(), AppDataTransfer.exportPrefs(mapOf(MessagesRunner.SECRETS to mapOf(MessagesStore.TELEGRAM_TOKEN to token))))
        val file = File(context.cacheDir, "export.zip")
        // Off the main thread, as the app does: Room refuses main-thread reads.
        val t = Thread { AppDataFiles.export(context, Uri.fromFile(file)) }.apply { start(); join(60_000) }
        assertFalse("export finished", t.isAlive)
        ZipFile(file).use { z ->
            z.entries().asSequence().forEach { e ->
                val text = z.getInputStream(e).readBytes().toString(Charsets.UTF_8)
                assertFalse(e.name, text.contains("AAH-secret") || text.contains("abcde-fghij"))
                // Only the manifest names the file, in its list of what was left out (to enter again after a restore).
                if (e.name != "manifest.json") assertFalse(e.name, text.contains(MessagesRunner.SECRETS))
            }
        }
        store.set(MessagesStore.TELEGRAM_TOKEN, " ")
        assertFalse(store.get().telegramReady)
    }

    @Test fun backupsLeaveTheFileOut() {
        for (f in listOf("src/main/res/xml/backup_rules.xml", "src/main/res/xml/data_extraction_rules.xml")) {
            val xml = File(f).readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            assertEquals("$f: the cloud section only (AndroidBackupRulesTest)", 1,
                Regex("""<exclude domain="sharedpref" path="${MessagesRunner.SECRETS}.xml"/>""").findAll(xml).count())
        }
    }

    @Test fun aSendsLogLineNeverHoldsTheTokenOrTheAddress() = runBlocking {
        val lines = mutableListOf<String>()
        val net = HttpTransport { HttpReply(401, """{"ok":false,"description":"Unauthorized"}""") }
        val ch = HttpChannel("telegram", "Telegram", "Telegram", ChannelKind.TELEGRAM, { true }, ChannelSetup.Messages, { net },
            { to, m -> TelegramSend.request(token, to, m.text) }, TelegramSend::result)
        val web = HttpChannel("web", "Web link", "web link", ChannelKind.WEB, { true }, null, { HttpTransport { HttpReply(500) } },
            { to, m -> WebSend.request(to, "POST", null, m.text) })
        val send = MessageSend({ id -> listOf(ch, web).firstOrNull { it.id == id } }, { null }, { true }, { lines += it })
        val r = send.run(mapOf(MessageStep.CHANNEL to "telegram", MessageStep.TO to "-100123", MessageStep.TEXT to "Secret words"), "Watch button")
        assertEquals(SendFailure.AUTH, (r.result as SendResult.Failed).failure)
        send.run(mapOf(MessageStep.CHANNEL to "web", MessageStep.TO to "https://hook.example.org/key-abc?token=xyz", MessageStep.TEXT to "Secret words"), "Watch button")
        assertEquals(2, lines.size)
        lines.forEach { l -> assertFalse(l, l.contains("AAH") || l.contains("Secret") || l.contains("key-abc") || l.contains("xyz") || l.contains("100123")) }
        assertTrue(lines[0], lines[0].startsWith("Send a message (Watch button): Telegram, 1 recipient: login refused (Unauthorized)"))
    }
}
