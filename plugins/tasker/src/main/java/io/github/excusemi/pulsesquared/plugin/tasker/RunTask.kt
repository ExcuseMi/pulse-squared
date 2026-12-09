package io.github.excusemi.pulsesquared.plugin.tasker

/**
 * The action "Run a Tasker task" (plugin interface 0.4.20): Tasker's own way for other apps to run a task by name
 * (TaskerIntent: the broadcast `net.dinglisch.android.tasker.ACTION_TASK`), with the trigger in `%par1`. Tasker runs it
 * only with "Allow External Access" on in its preferences, and only for an app that holds its permission
 * [PERMISSION]. Pure: what is sent; [AndroidSignals.runTask] sends it.
 */
object RunTask {
    const val ID = "run_task"
    const val FIELD = "task"
    const val ACTION = "net.dinglisch.android.tasker.ACTION_TASK"
    const val PERMISSION = "net.dinglisch.android.tasker.PERMISSION_RUN_TASKS"
    const val VERSION = "1.1"

    // A step's result: technical words, as a plugin result's message is (the binding's last run, the App log).
    const val NOT_HERE = "not supported here"
    fun noAction(id: String) = "no action $id"
    fun asked(name: String) = "asked Tasker to run ${name.trim()}"

    /** One request to Tasker: the intent's action, data and extras. */
    data class Request(val action: String, val data: String, val extras: Map<String, Any>, val target: String)

    /** The request for task [name] (trimmed, at most 100 characters), [trigger] as `%par1`; [id] makes the data unique. */
    fun request(name: String, trigger: String, id: String): Request {
        val task = name.trim().take(100)
        return Request(
            ACTION, "id:$id",
            mapOf(
                "version_number" to VERSION,
                "task_name" to task,
                "task_priority" to 5,
                "varNames" to arrayListOf("%par1"),
                "varValues" to arrayListOf(trigger.take(100)),
            ),
            TaskerPlugin.TASKER_PACKAGE,
        )
    }

    /** Why a task name cannot be sent; null when it can. */
    fun problem(name: String?): String? = when {
        name.isNullOrBlank() -> "no task name"
        name.trim().length > 100 -> "a task name of at most 100 characters"
        else -> null
    }
}
