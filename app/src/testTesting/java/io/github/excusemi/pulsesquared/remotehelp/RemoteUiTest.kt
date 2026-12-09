package io.github.excusemi.pulsesquared.remotehelp

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The testing session's screen read lists the nodes of a real composable, and a tap runs its click. */
@RunWith(RobolectricTestRunner::class)
class RemoteUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var clicks by mutableIntStateOf(0)
    private var on by mutableStateOf(false)
    private var name by mutableStateOf("")

    private fun host() {
        rule.setContent {
            Column {
                Text("Remote help")
                Button(onClick = { clicks++ }, modifier = Modifier.testTag("press")) { Text("Press me") }
                Switch(checked = on, onCheckedChange = { on = it })
                TextField(value = name, onValueChange = { name = it }, label = { Text("Name") })
                Text("Pressed $clicks")
            }
        }
        RemoteUi.resumedForTest(rule.activity)
    }

    @After fun clear() = RemoteUi.resumedForTest(null)

    @Test fun theScreenListsTheNodes() {
        host()
        val screen = RemoteUi.read(rule.activity).first
        assertEquals("ComponentActivity", screen.activity)
        val button = screen.nodes.single { it.tag == "press" }
        assertTrue(button.clickable)
        assertEquals("Press me", button.text)
        assertEquals("Button", button.role)
        assertTrue(button.width > 0 && button.height > 0)
        assertTrue(screen.nodes.any { it.text == "Remote help" && !it.clickable })
        assertEquals("Off", screen.nodes.single { it.role == "Switch" }.toggle)
        assertTrue(screen.nodes.any { it.editable })
        // Ids are unique within the snapshot.
        assertEquals(screen.nodes.size, screen.nodes.map { it.id }.toSet().size)
    }

    @Test fun aTapRunsTheClick() {
        host()
        val (what, ok) = RemoteUi.act(rule.activity, "tap", "Press me")
        assertTrue(what, ok)
        rule.waitForIdle()
        assertEquals(1, clicks)
        rule.onNodeWithText("Pressed 1").assertIsDisplayed()
        assertTrue(RemoteUi.act(rule.activity, "tap", "tag:press").second)
        rule.waitForIdle()
        assertEquals(2, clicks)
    }

    @Test fun aTapOnTheSwitchAndTypingChangeThem() {
        host()
        val switch = RemoteUi.read(rule.activity).first.nodes.single { it.role == "Switch" }
        assertTrue(RemoteUi.act(rule.activity, "tap", switch.id).second)
        rule.waitForIdle()
        assertTrue(on)
        assertTrue(RemoteUi.act(rule.activity, "type", "Name", "Test name").second)
        rule.waitForIdle()
        assertEquals("Test name", name)
    }

    @Test fun aTextThatCannotBeTappedIsRefused() {
        host()
        val (why, ok) = RemoteUi.act(rule.activity, "tap", "Remote help")
        assertFalse(ok)
        assertTrue(why, "cannot be used to tap" in why)
        assertEquals(0, clicks)
    }
}
