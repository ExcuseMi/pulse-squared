package io.github.excusemi.pulsesquared.backup

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The full backup: sealed with a password, it brings the secrets and the plugins' approvals back; the normal one still leaves them out. */
@RunWith(RobolectricTestRunner::class)
class FullBackupTest {
    /** The settings store outlives a test in this process: a watch an earlier test left (its history file) is not exported here on the main thread. */
    @org.junit.Before fun emptyStore() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        .let { io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(it) }.let { s -> s.putAll(s.keys().associateWith { null }) }

    private class Mem(val map: MutableMap<String, String> = LinkedHashMap()) : KeyValueStore {
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun delete(key: String) { map.remove(key) }
        override fun keys() = map.keys.toSet()
    }

    private val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJhYmMifQ.c2lnbmF0dXJlLXNpZ25hdHVyZQ"
    private val ics = "https://outlook.office365.com/owa/calendar/abc123def456/reachcalendar.ics"
    private val hook = "https://example.org/hook/8f3e2a1b"
    private val password = "correct horse"

    private fun phone() = Mem(linkedMapOf(
        "units_miles" to "false",
        "plugin.home_assistant_mqtt.ha.token" to jwt,
        "plugin.home_assistant_mqtt.broker.password" to "hunter2",
        "plugin.tasker.webhook" to hook,
        "plugin.jsruntime.calendar.links" to """["l1"]""",
        "plugin.jsruntime.calendar.link.l1.meta" to """{"name":"Teams"}""",
        "plugin.jsruntime.calendar.link.l1.secret_url" to ics,
        "plugin.jsruntime.calendar.work" to """["link:l1"]""",
        "plugin.jsruntime.calendar.phone.enabled" to """["3"]""",
        "plugin.jsruntime.ids" to "hello",
        "plugin.jsruntime.hello.files" to """{"manifest.json":"{}","index.js":"log('hi')"}""",
        "plugin.jsruntime.hello.on" to "yes",
        "plugin.jsruntime.hello.approved" to "net read:CALENDAR",
        // This phone's own ids stay out of a full backup too.
        "log_upload_device" to "dev-1",
        "update_status" to "downloading",
    ))

    private val secrets = listOf(jwt, "hunter2", hook, ics)

    private fun full(kv: KeyValueStore): ByteArray =
        FullBackup.write(AppDataTransfer.collect(kv, { error("no history") }, "0.1.99", 1L, full = true), password.toCharArray())

    @Test fun aFullBackupRestoresTheSecretsAndThePluginsOnAndApproved() {
        val file = full(phone())
        val read = FullBackup.read(file, password.toCharArray()) as ArchiveRead.Ok
        assertTrue(read.content.full)
        assertTrue(read.content.manifest.leftOut.isEmpty())
        val fresh = Mem()
        AppDataTransfer.apply(read.content, emptyMap(), fresh) { error("no history") }
        assertEquals(jwt, fresh.get("plugin.home_assistant_mqtt.ha.token"))
        assertEquals("hunter2", fresh.get("plugin.home_assistant_mqtt.broker.password"))
        assertEquals(hook, fresh.get("plugin.tasker.webhook"))
        assertEquals(ics, fresh.get("plugin.jsruntime.calendar.link.l1.secret_url"))
        assertEquals("""["link:l1"]""", fresh.get("plugin.jsruntime.calendar.work"))
        assertEquals("""["3"]""", fresh.get("plugin.jsruntime.calendar.phone.enabled"))
        assertEquals("yes", fresh.get("plugin.jsruntime.hello.on"))
        assertEquals("net read:CALENDAR", fresh.get("plugin.jsruntime.hello.approved"))
        assertNull(fresh.get("log_upload_device"))
        assertNull(fresh.get("update_status"))
    }

    /**
     * The person's own sealed backup, as 0.1.513 wrote it (the same format), onto a phone that has other plugin code,
     * another server and its own token: all of the file is taken as it is, code, switch, approvals, address and secrets.
     */
    @Test fun aSealedBackupOf513IsTakenWholeOverWhatIsHere() {
        val from = phone().apply { map["plugin.jsruntime.github.repos"] = """[{"repo":"example/mine","branch":"main","trusted":true}]""" }
        from.map["plugin.home_assistant_mqtt.ha.url"] = "http://homeassistant.local:8123"
        val file = FullBackup.write(AppDataTransfer.collect(from, { error("no history") }, "0.1.513", 1L, full = true), password.toCharArray())
        val read = FullBackup.read(file, password.toCharArray()) as ArchiveRead.Ok
        val here = Mem(linkedMapOf("plugin.jsruntime.hello.files" to """{"manifest.json":"{}","index.js":"log('older')"}""",
            "plugin.jsruntime.hello.on" to "yes", "plugin.jsruntime.hello.approved" to "net",
            "plugin.home_assistant_mqtt.ha.url" to "https://other.example.org", "plugin.home_assistant_mqtt.ha.token" to "another-token-of-this-phone-0123456789"))
        AppDataTransfer.apply(read.content, emptyMap(), here) { error("no history") }
        for (k in listOf("plugin.jsruntime.hello.files", "plugin.jsruntime.hello.on", "plugin.jsruntime.hello.approved", "plugin.jsruntime.github.repos",
            "plugin.home_assistant_mqtt.ha.url", "plugin.home_assistant_mqtt.ha.token", "plugin.home_assistant_mqtt.broker.password")) {
            assertEquals(k, from.map.getValue(k), here.get(k))
        }
        assertNull(here.get("plugin.jsruntime.hello.restored_on"))
    }

    @Test fun aWrongPasswordIsRefusedAndTheFileHoldsNoSecretInTheClear() {
        val file = full(phone())
        assertEquals(ArchiveRead.WrongPassword, FullBackup.read(file, "correct horsf".toCharArray()))
        assertEquals(ArchiveRead.WrongPassword, FullBackup.read(file, CharArray(0)))
        val text = String(file, Charsets.ISO_8859_1)
        for (s in secrets + "Teams" + "units_miles") assertFalse("$s is readable in the file", text.contains(s))
        // A changed byte anywhere (here in the header's salt) and it does not open.
        val bent = file.copyOf().also { it[14] = (it[14].toInt() xor 1).toByte() }
        assertEquals(ArchiveRead.WrongPassword, FullBackup.read(bent, password.toCharArray()))
    }

    @Test fun theNormalBackupStillLeavesTheSecretsOut() {
        val content = AppDataTransfer.collect(phone(), { error("no history") }, "0.1.99", 1L)
        val bytes = ByteArrayOutputStream().also { AppDataArchive.write(it, content) }.toByteArray()
        val text = StringBuilder()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z -> while (z.nextEntry != null) text.append(z.readBytes().decodeToString()) }
        for (s in secrets) assertFalse("$s is in the normal backup", text.contains(s))
        assertTrue(content.manifest.leftOut.isNotEmpty())
        assertFalse(content.manifest.full)
    }

    @Test fun aNormalBackupNamesTheAccountsPasswordsItLeavesOutNeverTheirValues() {
        val left = AppDataTransfer.secretPrefsLeftOut(mapOf(
            "message_secrets" to mapOf("talk.server" to "https://talk.example.org", "talk.user" to "someone", "talk.password" to "hunter2", "telegram.token" to ""),
            "ntfy_secrets" to mapOf("ntfy.secret.a1.token" to "tk_1", "ntfy.secret.b2.token" to "tk_2"),
            "email_secrets" to mapOf("email.secret.m1.password" to "hunter3"),
            "other" to mapOf("some.password" to "hunter4"),
        ))
        assertEquals(setOf("message_secrets: talk.password", "ntfy_secrets: token", "email_secrets: password"), left.toSet())
        assertEquals(3, left.size)
    }

    @Test fun aPlainFileThatSaysFullIsStillANormalBackup() {
        val crafted = AppDataTransfer.collect(full = true, kv = phone(), historyOf = { error("no history") }, app = "0.1.99", now = 1L)
        val bytes = ByteArrayOutputStream().also { AppDataArchive.write(it, crafted) }.toByteArray()
        val read = (AppDataArchive.read(ByteArrayInputStream(bytes)) as ArchiveRead.Ok).content
        assertTrue(read.manifest.full)
        assertFalse(read.full)
        val here = Mem()
        AppDataTransfer.apply(read, emptyMap(), here) { error("no history") }
        assertNull(here.get("plugin.home_assistant_mqtt.ha.token"))
        // A normal backup's approvals wait aside for the runtime's official-repository check ([ExportRules.restoredKey]).
        assertNull(here.get("plugin.jsruntime.hello.approved"))
        assertEquals("false", here.get("units_miles"))
    }

    private val secretFiles = mapOf(
        "ntfy_secrets" to mapOf("ntfy.secret.n1.token" to PrefValue("s", "tk_abc")),
        "message_secrets" to mapOf("telegram.token" to PrefValue("s", "123:AAbb")),
        "remote_help_secrets" to mapOf("wake_topic" to PrefValue("s", "ps-0123")),
        "wake_up" to mapOf("state" to PrefValue("s", "x")),
    )

    /** The secret files travel only sealed: a full backup opened with its password writes them, never a plain file. */
    @Test fun theSecretFilesTravelInAFullBackupOnly() {
        val crafted = AppDataTransfer.collect(full = true, kv = phone(), historyOf = { error("no history") }, app = "0.1.99", now = 1L)
            .copy(secretPrefs = secretFiles)
        val plain = ByteArrayOutputStream().also { AppDataArchive.write(it, crafted) }.toByteArray()
        assertEquals(emptyMap<String, Any>(), AppDataTransfer.importSecretPrefs((AppDataArchive.read(ByteArrayInputStream(plain)) as ArchiveRead.Ok).content))

        val opened = (FullBackup.read(FullBackup.seal(plain, "correct horse".toCharArray(), iterations = 10_000), "correct horse".toCharArray()) as ArchiveRead.Ok).content
        // Only the secret stores of the app; Remote help's wake topic is this install's own, a preference file of another kind not taken.
        assertEquals(secretFiles.filterKeys { it in setOf("ntfy_secrets", "message_secrets") }, AppDataTransfer.importSecretPrefs(opened))
        // plugin_secrets travels as settings: the app's store reads it as part of itself (SecretSplitStore).
        assertEquals(setOf("ntfy_secrets", "email_secrets", "message_secrets"), AppDataTransfer.SECRET_PREFS)
    }

    @Test fun theNormalBackupCarriesNoSecretFile() {
        val content = AppDataTransfer.collect(phone(), { error("no history") }, "0.1.99", 1L).copy(secretPrefs = secretFiles)
        val bytes = ByteArrayOutputStream().also { AppDataArchive.write(it, content) }.toByteArray()
        assertFalse(java.util.zip.ZipInputStream(ByteArrayInputStream(bytes)).let { z -> generateSequence { z.nextEntry }.any { it.name.contains("secret") } })
    }

    @Test fun throughTheFilesTheRestoreAsksThePassword() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val kv = AppStores.LocalKeyValueStore(context)
        kv.put("plugin.home_assistant_mqtt.ha.token", jwt)
        kv.put("plugin.jsruntime.calendar.link.l1.secret_url", ics)
        val file = File(context.cacheDir, "full.psbackup")
        AppDataFiles.export(context, Uri.fromFile(file), password.toCharArray())
        kv.delete("plugin.home_assistant_mqtt.ha.token")
        kv.delete("plugin.jsruntime.calendar.link.l1.secret_url")

        val locked = AppDataFiles.read(context, Uri.fromFile(file)) as ArchiveRead.Locked
        assertEquals(ArchiveRead.WrongPassword, AppDataFiles.unlock(locked, "nope nope".toCharArray()))
        val ok = AppDataFiles.unlock(locked, password.toCharArray()) as ArchiveRead.Ok
        AppDataFiles.import(context, ok.content, emptyMap())
        assertEquals(jwt, kv.get("plugin.home_assistant_mqtt.ha.token"))
        assertEquals(ics, kv.get("plugin.jsruntime.calendar.link.l1.secret_url"))
        // A normal backup is read as before.
        val plain = File(context.cacheDir, "plain.zip")
        AppDataFiles.export(context, Uri.fromFile(plain))
        assertTrue(AppDataFiles.read(context, Uri.fromFile(plain)) is ArchiveRead.Ok)
    }
}
