package io.github.excusemi.pulsesquared.notifications

import android.app.Notification
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.routine.engine.News
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which posts under an id seen before alert again: the notifications as apps build them, judged one after the other. */
@RunWith(RobolectricTestRunner::class)
class NotificationUpdatesTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val t0 = 1_800_000_000_000L
    private val s = 1_000L
    private val min = 60_000L
    private val u = NotificationUpdates()

    private fun post(at: Long, text: String, time: Long = at, key: String = "k", taken: Boolean = true, soundless: Boolean = false, build: NotificationCompat.Builder.() -> Unit = {}): NotificationUpdates.Verdict {
        val n = NotificationCompat.Builder(context, "c").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Pills").setContentText(text).setWhen(time).apply(build).build()
        return u.posted(key, PostFacts.of(n, "Pills", text, at, soundless), "org.example.app", taken)
    }

    private val me = Person.Builder().setName("Me").build()
    private val sam = Person.Builder().setName("Sam").build()

    /** A chat's notification with [messages] (time, own, text). */
    private fun chat(at: Long, vararg messages: Triple<Long, Boolean, String>, taken: Boolean = true) = post(at, messages.last().third, taken = taken) {
        setStyle(NotificationCompat.MessagingStyle(me).also { st -> messages.forEach { (t, own, text) -> st.addMessage(text, t, if (own) null else sam) } })
    }.news

    @Test fun aReminderWithANewerTimeAlertsAgain() {
        assertFalse(post(t0, "Take your pill").again)
        assertEquals(News.NEW, post(t0 + 5 * min, "Take your pill").news)
        assertEquals("the same time: posted again only", News.SAME, post(t0 + 10 * min, "Take your pill", time = t0 + 5 * min).news)
        assertEquals("no time", News.SAME, post(t0 + 15 * min, "Take your pill", time = 0).news)
        assertEquals("new text, whatever its time", News.NEW, post(t0 + 20 * min, "Take the second pill", time = 0).news)
    }

    @Test fun aTimeAheadOrACountdownIsNoNews() {
        post(t0, "Meeting", time = t0 + 30 * min)
        assertEquals(News.SAME, post(t0 + 5 * min, "Meeting", time = t0 + 40 * min).news)
        assertEquals(News.SAME, post(t0 + 10 * min, "Meeting") { setUsesChronometer(true) }.news)
    }

    @Test fun whatTheAppMarksQuietStaysSilent() {
        post(t0, "Uploading a photo")
        assertEquals(News.CHANGED, post(t0 + 5 * min, "Uploading the next") { setOnlyAlertOnce(true) }.news)
        assertEquals(News.QUIET, post(t0 + 10 * min, "Uploading a film") { setProgress(100, 5, false) }.news)
        assertEquals(News.QUIET, post(t0 + 15 * min, "Uploading a song") { setSilent(true) }.news)
        assertEquals(News.QUIET, post(t0 + 15 * min + s, "Uploading a book", soundless = true).news)
        assertEquals("the end of it is news", News.NEW, post(t0 + 15 * min + 9 * s, "Upload complete").news)
    }

    @Test fun postedEveryFewSecondsBuzzesAtMostOnce() {
        val counter = (0..200).map { post(t0 + it * 3 * s, "Uploading $it%, ends 10:${10 + it / 20}").news }
        assertEquals(0, counter.drop(1).count { it == News.NEW || it == News.SOON })
        assertEquals("a changing word", 0, (0..50).map { post(t0 + 20 * min + it * 3 * s, "File ${"abcdefg"[it % 7]}").news }.drop(1).count { it == News.NEW })
    }

    @Test fun outsideChatsAlertsAreCapped() {
        val all = (0..20).map { post(t0 + it * 10 * s, "Step ${"abcdefg"[it % 7]}").news }
        assertEquals("three more after the first", 3, all.count { it == News.NEW })
    }

    @Test fun aChatsNextMessageAlertsNotAReplyOrARead() {
        val hi = Triple(t0, false, "Hi")
        val how = Triple(t0 + 10 * s, false, "How are you?")
        val mine = Triple(t0 + 40 * s, true, "Fine")
        assertEquals(News.FIRST, chat(t0, hi))
        assertEquals(News.NEW, chat(t0 + 10 * s, hi, how))
        assertEquals("marked read", News.SAME, chat(t0 + 30 * s, hi, how))
        assertEquals("own reply", News.QUIET, chat(t0 + 40 * s, hi, how, mine))
        assertEquals("a message deleted", News.QUIET, chat(t0 + 60 * s, hi))
        val ok = Triple(t0 + 80 * s, false, "How are you?")
        assertEquals("the same words again are a new message", News.NEW, chat(t0 + 80 * s, hi, how, mine, ok))
        assertEquals("right after it: with the text, without a buzz", News.SOON, chat(t0 + 83 * s, hi, how, mine, ok, Triple(t0 + 83 * s, false, "?")))
    }

    /** "Only Sam" in a group: what others write takes nothing from Sam's next message. */
    @Test fun aPostNoRoutineTakesUsesUpNoLimit() {
        val a = Triple(t0, false, "Hi")
        val b = Triple(t0 + 3 * s, false, "Lunch?")
        assertEquals(News.SAME, chat(t0, a, taken = false))
        assertEquals(News.NEW, chat(t0 + 3 * s, a, b))
        val c = Triple(t0 + 20 * s, false, "Or later")
        chat(t0 + 20 * s, a, b, c, taken = false)
        assertEquals("what was left out is no news afterwards", News.SAME, chat(t0 + 23 * s, a, b, c))
        assertEquals(News.NEW, chat(t0 + 24 * s, a, b, c, Triple(t0 + 24 * s, false, "Now")))
    }

    @Test fun aMessageThatComesLateAlertsAnEditOrAnOldOneBackInViewDoesNot() {
        val one = Triple(t0, false, "One")
        val three = Triple(t0 + 30 * s, false, "Three")
        chat(t0 + 30 * s, one, three)
        assertEquals("an edit", News.QUIET, chat(t0 + 50 * s, one, three.copy(third = "Three!")))
        val two = Triple(t0 + 20 * s, false, "Two")
        assertEquals(News.NEW, chat(t0 + 60 * s, one, two, three))
        assertEquals("one from before all others", News.SAME, chat(t0 + 80 * s, Triple(t0 - min, false, "Zero"), one, two, three))
    }

    /** An app that posts all its notifications again after a sync; and two reminders of the same minute. */
    @Test fun allOfAnAppPostedAgainAlertsOnce() {
        val keys = listOf("a", "b", "c")
        assertEquals("each first one alerts", keys.map { News.FIRST }, keys.map { post(t0, "Take $it", key = it).news })
        assertEquals(listOf(News.NEW, News.SAME, News.SAME), keys.map { post(t0 + 5 * min, "Take $it", key = it).news })
        assertEquals("other words are news of their own", News.NEW, post(t0 + 5 * min + 9 * s, "Take b now", key = "b").news)
    }

    @Test fun afterTheAppStartedAgainWhatIsOnThePhoneIsKnown() {
        val n = Notification().apply { `when` = t0 }
        u.connected(mapOf("k" to PostFacts.of(n, "Pills", "Take your pill", t0)))
        assertEquals(News.SAME, post(t0 + 5 * min, "Take your pill", time = t0).news)
        u.connected(emptyMap())
        assertFalse("gone meanwhile", post(t0 + 10 * min, "Take your pill", time = t0).again)
    }

    @Test fun theLogLineHoldsNoText() {
        post(t0, "Take your pill")
        val line = NotificationUpdates.line("Pillbox", post(t0 + 5 * min, "Take your pill"))
        assertEquals("Phone notification of Pillbox, update of the same notification: newer time, alerts as a new one where its routines let it through", line)
    }
}
