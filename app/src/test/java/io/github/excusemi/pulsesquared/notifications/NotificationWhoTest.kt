package io.github.excusemi.pulsesquared.notifications

import android.app.Notification
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Who a notification is from, as chat apps post it (a messaging style: WhatsApp, Signal, Telegram, Google Messages,
 * Samsung Messages) and as older apps do (title and text); and the on-phone list of names seen lately.
 */
@RunWith(RobolectricTestRunner::class)
class NotificationWhoTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val me = Person.Builder().setName("Me").build()
    private fun person(name: String) = Person.Builder().setName(name).build()

    private fun styled(style: NotificationCompat.MessagingStyle, title: String? = null, text: String? = null): Notification =
        NotificationCompat.Builder(context, "c").setSmallIcon(android.R.drawable.ic_dialog_info).setStyle(style)
            .apply { title?.let { setContentTitle(it) }; text?.let { setContentText(it) } }.build()

    @Test fun aDirectChatNamesTheSender() {
        val s = NotificationCompat.MessagingStyle(me).addMessage("Dinner at 6?", 1L, person("Mom"))
        val who = NotificationWho.of(styled(s, "Mom", "Dinner at 6?"))
        assertEquals("Mom", who.sender)
        assertFalse(who.group)
        assertNull(who.conversation)
        assertTrue(who.named)
        assertTrue("Dinner at 6?" in who.text)
    }

    @Test fun aGroupChatNamesTheGroupAndTheLatestSender() {
        val s = NotificationCompat.MessagingStyle(me).setConversationTitle("Family").setGroupConversation(true)
            .addMessage("hi", 1L, person("Dad")).addMessage("Who brings cake?", 2L, person("Mom"))
        val who = NotificationWho.of(styled(s, "Family", "Mom: Who brings cake?"))
        assertEquals("Mom", who.sender)
        assertTrue(who.group)
        assertEquals("Family", who.conversation)
        assertTrue(who.named)
    }

    @Test fun ownMessagesDoNotNameAnyone() {
        val s = NotificationCompat.MessagingStyle(me).addMessage("Hello", 1L, person("Bob")).addMessage("my reply", 2L, null as Person?)
        assertEquals("Bob", NotificationWho.of(styled(s, "Bob")).sender)
    }

    @Test fun invisibleMarksAndSpacesAroundANameAreDropped() {
        val s = NotificationCompat.MessagingStyle(me).addMessage("x", 1L, person("‪+31  6 1234‬ "))
        assertEquals("+31 6 1234", NotificationWho.of(styled(s)).sender)
    }

    @Test fun withoutAStyleTheTitleIsTheSenderButNotNamed() {
        val n = NotificationCompat.Builder(context, "c").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Anna").setContentText("Call me").build()
        val who = NotificationWho.of(n)
        assertEquals("Anna", who.sender)
        assertFalse(who.group)
        assertFalse(who.named)
        assertEquals("Anna\nCall me", who.text)
    }

    @Test fun withoutAStyleAGroupIsKnownOnlyWhenTheAppSaysSo() {
        val n = NotificationCompat.Builder(context, "c").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Bob").build()
        n.extras.putBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, true)
        n.extras.putCharSequence(Notification.EXTRA_CONVERSATION_TITLE, "Chess club")
        val who = NotificationWho.of(n)
        assertTrue(who.group)
        assertEquals("Chess club", who.conversation)
        assertTrue(who.named)
    }

    @Test fun anEmptyNotificationIsNobody() {
        val n = NotificationCompat.Builder(context, "c").setSmallIcon(android.R.drawable.ic_dialog_info).build()
        val who = NotificationWho.of(n)
        assertNull(who.sender)
        assertFalse(who.named)
    }

    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    @Test fun recentNamesKeepTheLatestPerAppCappedAndOnlyOfAppsThatNameSenders() {
        var now = 1_000L
        val kv = Mem()
        val names = RecentNames(kv, { now }, max = 3)
        assertNull(names.namesSenders("com.whatsapp"))
        listOf("Ann", "Bob", "Cy", "Dee").forEach { now += 1; names.seen("com.whatsapp", Who(it, named = true)) }
        assertEquals(listOf("Dee", "Cy", "Bob"), names.people("com.whatsapp"))
        now += 1; names.seen("com.whatsapp", Who("bob", group = true, conversation = "Family", named = true))
        assertEquals(listOf("bob", "Dee", "Cy"), names.people("com.whatsapp"))
        assertEquals(listOf("Family"), names.groups("com.whatsapp"))
        assertEquals(true, names.namesSenders("com.whatsapp"))
        // An app whose notifications name no one: no list, but it is known to have posted.
        names.seen("com.bank", Who("Payment received", named = false))
        assertEquals(false, names.namesSenders("com.bank"))
        assertTrue(names.people("com.bank").isEmpty())
        // Read back from the store by a new instance (the app restarted); a name seen again within minutes is not written again.
        val again = RecentNames(kv, { now }, max = 3)
        assertEquals(listOf("Dee", "Cy", "Bob"), again.people("com.whatsapp"))
        assertEquals(listOf("Family"), again.groups("com.whatsapp"))
        assertEquals(false, again.namesSenders("com.bank"))
        assertEquals(30, RecentNames.MAX)
    }

    @Test fun notificationTypesSeenAreKeptByIdWithTheirName() {
        val names = RecentNames(Mem())
        names.seenType("com.whatsapp", "msg", "Messages")
        names.seenType("com.whatsapp", "calls", "Calls")
        names.seenType("com.whatsapp", "msg", "Messages")
        assertEquals(listOf("msg" to "Messages", "calls" to "Calls"), names.types("com.whatsapp"))
        assertTrue(names.types("org.telegram.messenger").isEmpty())
    }

    @Test fun recentNamesStayOutOfTheSettingsBackupsAndExport() {
        names(context).seen("com.whatsapp", Who("Mom", named = true))
        // Its own file, not the app's settings (Export data, Remote help read those).
        val prefs = context.getSharedPreferences(RecentNames.PREFS, android.content.Context.MODE_PRIVATE)
        assertTrue(prefs.all.values.any { "Mom" in it.toString() })
        assertFalse(io.github.excusemi.pulsesquared.utils.LocalDataStorage.toJsonObject(context).toString().contains("Mom"))
        for (f in listOf("src/main/res/xml/backup_rules.xml", "src/main/res/xml/data_extraction_rules.xml")) {
            val rules = File(f).readText()
            val n = Regex("""<exclude domain="sharedpref" path="${RecentNames.PREFS}.xml"/>""").findAll(rules).count()
            assertEquals("$f leaves it out of every backup", if (f.contains("extraction")) 2 else 1, n)
        }
    }

    private fun names(c: android.content.Context) = RecentNames(RecentNames.prefsStore(c))

    @Test fun aTypeSilentOnThePhoneIsRemembered() {
        val kv = Mem()
        val names = RecentNames(kv)
        names.seenType("com.example.chat", "msg", "Messages", silent = false)
        names.seenType("com.example.chat", "sync", "Sync", silent = true)
        assertEquals(setOf("sync"), RecentNames(kv).silentTypes("com.example.chat"))
        names.seenType("com.example.chat", "sync", "Sync", silent = null)
        assertEquals("not known: as it was", setOf("sync"), names.silentTypes("com.example.chat"))
        names.seenType("com.example.chat", "sync", "Sync", silent = false)
        assertTrue(names.silentTypes("com.example.chat").isEmpty())
        // As the policy has it: below default importance never goes to the watch, not known does.
        assertEquals(listOf(true, true, true, false, false, false),
            listOf(0, 1, 2, 3, 4, PhoneNotificationPolicy.IMPORTANCE_UNKNOWN).map(PhoneNotificationPolicy::silent))
    }
}
