package io.github.excusemi.pulsesquared.providers.builtin.ntfy

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A subscription stored with an http:// server (before https only) says why it never works and what to do. */
@RunWith(RobolectricTestRunner::class)
class NtfyHttpNoteTest {
    @get:Rule val compose = createComposeRule()

    @Test fun anHttpServerShowsTheNote() {
        compose.setContent { NtfySourceContent(NtfySubscription(id = "s1", topic = "alerts_x9", server = "http://192.168.1.5:8080", createdAtSec = 1)) }
        compose.onNodeWithText("This server uses http, which Android blocks. Remove it and add it again with https.").assertExists()
    }

    @Test fun anHttpsServerShowsNone() {
        compose.setContent { NtfySourceContent(NtfySubscription(id = "s1", topic = "alerts_x9", server = "https://ntfy.sh", createdAtSec = 1)) }
        compose.onNodeWithTag(NTFY_HTTP_TAG).assertDoesNotExist()
    }
}
