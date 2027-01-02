package io.github.excusemi.pulsesquared.plugin.tasker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The completion intent goes only to a known host, and not at all with the plugin off. */
class CompletionTargetTest {
    @Test fun taskersOwnReceiverIsKept() {
        assertEquals(listOf("net.dinglisch.android.taskerm"), CompletionTarget.hosts("net.dinglisch.android.taskerm", null))
        assertEquals(listOf("com.arlosoft.macrodroid"), CompletionTarget.hosts(null, "com.arlosoft.macrodroid"))
    }

    @Test fun anotherAppIsRefused() {
        assertTrue(CompletionTarget.hosts("io.github.excusemi.pulsesquared", null).isEmpty())
        assertTrue(CompletionTarget.hosts("com.example.other", "com.example.other").isEmpty())
        // A known package with another app's component is refused too.
        assertTrue(CompletionTarget.hosts("io.github.excusemi.pulsesquared", "net.dinglisch.android.taskerm").isEmpty())
    }

    @Test fun anActionOnlyGoesToTheKnownHostsOnly() {
        assertEquals(CompletionTarget.HOSTS.toList(), CompletionTarget.hosts(null, null))
    }

    /** The event data holds the watch's values: every broadcast of the plugin names the app it is for. */
    @Test fun noBroadcastGoesToTheWholePhone() {
        val src = File("src/main/java").walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }
        assertTrue(src.getValue("Bridge.kt").contains("for (target in CompletionTarget.HOSTS) try {\n            context.sendBroadcast(Intent(intent).setPackage(target))"))
        val sends = src.values.flatMap { it.lines() }.filter { "sendBroadcast(" in it }.map { it.trim() }
        // The third, a task to run, has its package set where the intent is made.
        assertEquals(sends.toString(), 1, sends.count { "setPackage(" !in it })
        assertTrue(src.getValue("Bridge.kt").contains(".setPackage(request.target)"))
    }

    @Test fun theReceiverSetsThePackageAndSendsNothingWhenOff() {
        val src = File("src/main/java/io/github/excusemi/pulsesquared/plugin/tasker/Receivers.kt").readText()
        assertTrue(src.contains("if (off) return@launch"))
        assertTrue(src.contains("setPackage(target)"))
        assertTrue(src.contains("parsed.selector = null"))
    }
}
