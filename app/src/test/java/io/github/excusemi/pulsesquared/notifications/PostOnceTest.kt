package io.github.excusemi.pulsesquared.notifications

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PostOnceTest {
    private var now = 10_000L
    private val once = PostOnce { now }

    @Test fun theSecondCopyOfAPostIsLeftOut() {
        assertFalse(once.again("a", 1_000, 7))
        now += 33
        assertTrue(once.again("a", 1_000, 7))
    }

    /** Android gives two objects for the two copies: they count as the same by their words. */
    @Test fun twoCopiesOfOneNotificationHaveTheSameWords() {
        fun n(text: String) = android.app.Notification().apply {
            extras.putCharSequence(android.app.Notification.EXTRA_TITLE, android.text.SpannableString("Ann"))
            extras.putCharSequence(android.app.Notification.EXTRA_TEXT, text)
        }
        assertFalse(once.again("a", 1_000, PostOnce.words(n("Hi"))))
        assertTrue(once.again("a", 1_000, PostOnce.words(n("Hi"))))
        assertFalse(once.again("a", 1_000, PostOnce.words(n("Hi there"))))
    }

    @Test fun anUpdateAnotherKeyAndALaterRepeatPass() {
        assertFalse(once.again("a", 1_000, 7))
        assertFalse(once.again("b", 1_000, 7))
        // Posted again by its app: a new time, or other words.
        assertFalse(once.again("a", 1_001, 7))
        assertFalse(once.again("a", 1_001, 8))
        // The same post much later is no second copy.
        now += PostOnce.WITHIN_MS + 1
        assertFalse(once.again("a", 1_001, 8))
    }
}
