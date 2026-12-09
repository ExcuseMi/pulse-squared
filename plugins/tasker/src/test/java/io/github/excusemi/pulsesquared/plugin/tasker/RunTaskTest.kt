package io.github.excusemi.pulsesquared.plugin.tasker

import io.github.excusemi.pulsesquared.plugin.api.ActionContext
import io.github.excusemi.pulsesquared.plugin.api.EventContext
import io.github.excusemi.pulsesquared.plugin.api.FailReason
import io.github.excusemi.pulsesquared.plugin.api.PluginHost
import io.github.excusemi.pulsesquared.plugin.api.PluginResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** "Run a Tasker task" (plugin interface 0.4.20): what Tasker gets, and the failures said in words. */
class RunTaskTest {
    private class Sent(private val refuse: String? = null) : Signals {
        val requests = mutableListOf<RunTask.Request>()
        override fun started(host: PluginHost) {}
        override fun stopped() {}
        override fun state(context: EventContext) {}
        override fun event(fired: Fired) {}
        override fun stateChanged() {}
        override fun runTask(request: RunTask.Request): String? { requests += request; return refuse }
    }

    private val ctx = ActionContext(null, "Arrived home", "b1")

    @Test fun theTaskGoesToTaskerByNameWithTheTrigger() = runTest {
        val out = Sent()
        val r = TaskerPlugin(out).runAction(RunTask.ID, mapOf(RunTask.FIELD to " Lights on "), ctx)
        assertEquals("asked Tasker to run Lights on", (r as PluginResult.Ok).value)
        val req = out.requests.single()
        assertEquals(RunTask.ACTION, req.action)
        assertEquals(TaskerPlugin.TASKER_PACKAGE, req.target)
        assertEquals("Lights on", req.extras["task_name"])
        assertEquals("1.1", req.extras["version_number"])
        assertEquals(listOf("%par1"), req.extras["varNames"])
        assertEquals(listOf("Arrived home"), req.extras["varValues"])
    }

    @Test fun failuresSayWhy() = runTest {
        assertEquals(FailReason.INVALID, (TaskerPlugin(Sent()).runAction(RunTask.ID, emptyMap(), ctx) as PluginResult.Failed).reason)
        val refused = TaskerPlugin(Sent("Tasker is not installed")).runAction(RunTask.ID, mapOf(RunTask.FIELD to "x"), ctx) as PluginResult.Failed
        assertEquals("Tasker is not installed", refused.message)
        assertEquals(FailReason.NOT_SUPPORTED, (TaskerPlugin(Sent()).runAction("other", emptyMap(), ctx) as PluginResult.Failed).reason)
    }

    @Test fun thePluginDeclaresTheAction() {
        val a = TaskerPlugin(Sent()).actions.single()
        assertEquals(RunTask.ID, a.id)
        assertEquals(listOf(RunTask.FIELD), a.fields.map { it.id })
    }
}
