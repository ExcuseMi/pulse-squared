package io.github.excusemi.pulsesquared.notifications

import io.github.excusemi.pulsesquared.notifications.AppFilterPolicy as F
import io.github.excusemi.pulsesquared.watch.KeyValueStore
import io.github.excusemi.pulsesquared.watch.WatchStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The per-app filters: only from these people, group chats, words, the app's own Only when; each alone and together,
 * a new app with none, and no name or text in the skip reasons, the log or the filter's printed form.
 */
class AppFilterTest {
    private class Mem : KeyValueStore {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun delete(key: String) { m.remove(key) }
        override fun keys(): Set<String> = m.keys.toSet()
    }

    private val mom = Who("Mom", text = "Mom\nDinner at 6", named = true)
    private val partner = Who("  partner ", text = "Partner\nOn my way", named = true)
    private val bob = Who("Bob", text = "Bob\nSale today", named = true)
    private val family = Who("Mom", group = true, conversation = "Family", text = "Family: Mom\nhi", named = true)
    private val club = Who("Bob", group = true, conversation = "Chess club", text = "Chess club: Bob\nurgent: moved", named = true)

    @Test fun noFilterLetsEverythingThrough() {
        listOf(mom, bob, family, club, Who.NONE).forEach { assertNull(F.skipReason(AppFilter(), it)) }
        assertTrue(AppFilter().isEmpty)
    }

    @Test fun onlyFromThesePeopleByNameCaseAndSpacesIgnored() {
        val f = AppFilter(people = listOf("mom", "Partner"))
        assertNull(F.skipReason(f, mom))
        assertNull(F.skipReason(f, partner))
        assertEquals(F.NOT_PERSON, F.skipReason(f, bob))
        // An app that hides the name: nobody to match.
        assertEquals(F.NOT_PERSON, F.skipReason(f, Who(null, text = "New message")))
        // Invisible direction marks around a name (WhatsApp around numbers) do not count.
        assertNull(F.skipReason(AppFilter(people = listOf("+31 6 1234")), Who("‪+31  6 1234‬")))
    }

    @Test fun directMessagesOnlySkipsEveryGroup() {
        val f = AppFilter(groupMode = GroupMode.DIRECT)
        assertNull(F.skipReason(f, mom))
        assertEquals(F.GROUP, F.skipReason(f, family))
        assertEquals(F.GROUP, F.skipReason(f, club))
    }

    @Test fun namedGroupsLetThoseGroupsThroughWithEveryoneInThem() {
        val f = AppFilter(people = listOf("Partner"), groupMode = GroupMode.NAMED, groups = listOf("family"))
        assertNull(F.skipReason(f, family))
        assertEquals(F.GROUP, F.skipReason(f, club))
        // A direct message still needs a chosen person.
        assertNull(F.skipReason(f, partner))
        assertEquals(F.NOT_PERSON, F.skipReason(f, mom))
        // A group without a name cannot be one of them.
        assertEquals(F.GROUP, F.skipReason(f, Who("Mom", group = true)))
    }

    @Test fun allChatsWithPeopleTakeTheirGroupMessagesToo() {
        val f = AppFilter(people = listOf("Mom"))
        assertNull(F.skipReason(f, family))
        assertEquals(F.NOT_PERSON, F.skipReason(f, club))
    }

    @Test fun wordsOnlyIfAndNeverIfOnTitleAndText() {
        assertNull(F.skipReason(AppFilter(only = listOf("URGENT", "dinner")), mom))
        assertNull(F.skipReason(AppFilter(only = listOf("urgent")), club))
        assertEquals(F.NO_WORD, F.skipReason(AppFilter(only = listOf("urgent")), bob))
        assertEquals(F.BLOCKED_WORD, F.skipReason(AppFilter(never = listOf("sale")), bob))
        // The title counts: the sender's name is in it.
        assertEquals(F.BLOCKED_WORD, F.skipReason(AppFilter(never = listOf("bob")), bob))
        // Never wins over only.
        assertEquals(F.BLOCKED_WORD, F.skipReason(AppFilter(only = listOf("today"), never = listOf("sale")), bob))
    }

    @Test fun togetherTheGroupIsCheckedFirstThenThePersonThenTheWords() {
        val f = AppFilter(people = listOf("Mom"), groupMode = GroupMode.DIRECT, never = listOf("dinner"))
        assertEquals(F.GROUP, F.skipReason(f, family))
        assertEquals(F.NOT_PERSON, F.skipReason(f, bob))
        assertEquals(F.BLOCKED_WORD, F.skipReason(f, mom))
        assertNull(F.skipReason(f, mom.copy(text = "Mom\nhello")))
    }

    @Test fun wordsTypedAsOneText() {
        assertEquals(listOf("urgent", "On call"),AppFilter.words(" urgent,, On call ,URGENT\non call"))
    }

    @Test fun storedPerWatchAndAppAndBackAsItWas() {
        val kv = Mem()
        val s = PhoneNotificationSettings(kv, WatchStore(kv))
        val f = AppFilter(listOf("Mom", "Partner"), GroupMode.NAMED, listOf("Family"), listOf("urgent"), listOf("sale"))
        s.setFilter("w1", "com.whatsapp", f)
        assertEquals(f, s.filter("w1", "com.whatsapp"))
        assertEquals(AppFilter(), s.filter("w2", "com.whatsapp"))
        assertEquals(AppFilter(), s.filter("w1", "org.telegram.messenger"))
        // Back to none: nothing kept.
        s.setFilter("w1", "com.whatsapp", AppFilter())
        assertFalse(kv.m.keys.any { "filter" in it })
        assertEquals(AppFilter(), AppFilter.decode("not json"))
    }

    @Test fun theForwarderSaysWhyWithoutTheNameOrText() {
        val kv = Mem()
        val s = PhoneNotificationSettings(kv, WatchStore(kv))
        s.setOn("w", true); s.setChosen("w", "com.whatsapp", true)
        s.setFilter("w", "com.whatsapp", AppFilter(people = listOf("Mom"), groupMode = GroupMode.DIRECT, never = listOf("sale")))
        val lines = ArrayList<String>()
        var ruleHolds = true
        val fw = PhoneNotificationForwarder(s, { true }, { "w" }, { true }, { lines += it }, quietMs = 0,
            appRule = { _, pkg -> if (pkg == "com.whatsapp" && !ruleHolds) "not when Do Not Disturb" else null })
        fun post(who: Who) = fw.decide(PostedNotification("com.whatsapp", 0, 4, who), "WhatsApp", "own")
        assertTrue(post(mom))
        assertFalse(post(bob))
        assertFalse(post(family))
        assertFalse(post(mom.copy(text = "Mom\nbig sale")))
        ruleHolds = false
        assertFalse(post(mom))
        assertEquals(listOf(
            "Phone notification from WhatsApp: sent",
            "Phone notification from WhatsApp: skipped (not from a chosen person)",
            "Phone notification from WhatsApp: skipped (a group chat)",
            "Phone notification from WhatsApp: skipped (contains a blocked word)",
            "Phone notification from WhatsApp: skipped (its Only when does not hold: not when Do Not Disturb)",
        ), lines)
        // The lines, a printed notification and a printed filter hold no name and no text.
        val all = lines.joinToString("\n") + PostedNotification("com.whatsapp", 0, 4, mom) + s.filter("w", "com.whatsapp")
        listOf("Mom", "Bob", "Family", "Dinner", "big sale", "\"sale\"", "[sale]").forEach { assertFalse("$it in $all", all.contains(it, ignoreCase = true)) }
    }

    @Test fun anotherAppAndANotChosenAppAreNotFiltered() {
        val kv = Mem()
        val s = PhoneNotificationSettings(kv, WatchStore(kv))
        s.setOn("w", true); s.setChosen("w", "com.whatsapp", true); s.setChosen("w", "org.thoughtcrime.securesms", true)
        s.setFilter("w", "com.whatsapp", AppFilter(people = listOf("Mom")))
        assertNull(s.skipReason("w", PostedNotification("org.thoughtcrime.securesms", 0, 4, bob), "own", true))
        assertEquals("app not chosen", s.skipReason("w", PostedNotification("com.other", 0, 4, bob), "own", true))
    }
}
