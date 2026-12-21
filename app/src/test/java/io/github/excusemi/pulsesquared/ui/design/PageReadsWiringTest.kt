package io.github.excusemi.pulsesquared.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * emu477 guard: a view model reads the watch for its page only after the watch's setup of the link. Checked per view
 * model class, as far as a source scan can: every function of it that reads the watch is gated itself ([PageReads],
 * or the catalog's and Tide's own LinkWait), is the read-back of a write, or is reached only from such functions. And
 * every composable that gets one of these view models tells it while it is on screen.
 */
class PageReadsWiringTest {
    private val root = File("src/main/java/io/github/excusemi/pulsesquared")

    /** The ways a page's view model reads the watch. */
    private val readsWatch = Regex(
        """\baccess\.read(Item|Tide|ForActivity)?\(|TimerNames\.read\(access|port\.readSetting\(|\bstore\.read\(|""" +
            """\bapi\.get(Alarms|Settings|Timer|HomeTime|BatteryLevel|WatchTemperature|WatchName|ExerciseProfile|StepCount)\(|""" +
            """WorldTime\.readBack\(|WatchModes\.read\(|WorkoutScreens\.read\(""",
    )

    /** A function that waits for the watch's setup before it reads. */
    private val gate = Regex("""\breads\.ready\s*[({]|\bawaitLink\(|\bawaitSetUp\(""")

    /** A function that reads back after its own write (the person's change): no page's first read. */
    private val write = Regex("""\baccess\.update(Item)?\(|\.changeValue\(|\bqueue\.change\(|\bupdateTime\(|\bautoSendIfDue\(|\bport\.send""")

    private data class Block(val name: String, val body: String)
    private data class Vm(val file: String, val name: String, val text: String) {
        override fun toString() = "$file:$name"
    }

    /** Top-level declarations start at column 0. */
    private fun topLevel(text: String): List<String> {
        val starts = Regex("""(?m)^(?=[A-Za-z@])""").findAll(text).map { it.range.first }.toList() + text.length
        return starts.zipWithNext { a, b -> text.substring(a, b) }
    }

    private fun viewModels(): List<Vm> = root.walkTopDown().filter { it.name.endsWith(".kt") }.flatMap { f ->
        topLevel(f.readText()).mapNotNull { d ->
            val name = Regex("""^(?:@\w+\s*)*class (\w+)""").find(d)?.groupValues?.get(1) ?: return@mapNotNull null
            if (!Regex(""":\s*ViewModel\(\)""").containsMatchIn(d.substringBefore("{\n"))) return@mapNotNull null
            Vm(f.name, name, d)
        }
    }.toList()

    /** The class's functions at its own indent, and what runs before them (property initializers, init) as "<init>". */
    private fun blocks(text: String): List<Block> {
        val fn = Regex("""(?m)^    (?:(?:private|internal|protected|override|public|suspend)\s+)*fun (\w+)""")
        val ms = fn.findAll(text).toList()
        val first = ms.firstOrNull()?.range?.first ?: text.length
        val out = mutableListOf(Block("<init>", text.substring(0, first)))
        ms.forEachIndexed { i, m -> out += Block(m.groupValues[1], text.substring(m.range.first, ms.getOrNull(i + 1)?.range?.first ?: text.length)) }
        return out
    }

    private fun calls(caller: Block, callee: String): Boolean =
        caller.name != callee && Regex("""(?<![\w.])$callee\s*\(|::$callee\b|\bthis\.$callee\s*\(""").containsMatchIn(caller.body)

    /** The functions of [vm] that may read the watch without waiting for its setup. */
    private fun ungated(vm: Vm): List<String> {
        val bs = blocks(vm.text)
        val memo = HashMap<String, Boolean>()
        fun ok(b: Block, seen: Set<String>): Boolean = memo.getOrPut(b.name) {
            if (gate.containsMatchIn(b.body) || write.containsMatchIn(b.body)) return@getOrPut true
            if (b.name == "<init>") return@getOrPut false
            val callers = bs.filter { calls(it, b.name) }
            callers.isNotEmpty() && callers.all { it.name !in seen && ok(it, seen + b.name) }
        }
        return bs.filter { readsWatch.containsMatchIn(it.body) && !ok(it, setOf(it.name)) }.map { "$vm.${it.name}" }
    }

    @Test fun everyViewModelThatReadsTheWatchWaitsForTheSetup() {
        val readers = viewModels().filter { readsWatch.containsMatchIn(it.text) }
        assertTrue("the readers known at emu477: $readers", readers.map { it.name }.containsAll(listOf(
            "NotificationSettingsViewModel", "AlarmViewModel", "WorkoutSettingsListViewModel", "WorkoutActivityViewModel",
            "WorkoutScreensViewModel", "HeartZonesViewModel", "WorldTimeViewModel", "WatchModesViewModel", "TimeViewModel",
            "TidePageViewModel", "HealthViewModel", "CategoryViewModel", "TideViewModel",
        )))
        val bad = readers.flatMap { ungated(it) }
        assertTrue("view model reads that do not wait for the watch's setup: $bad", bad.isEmpty())
    }

    @Test fun theScanSeesAnUngatedRead() {
        val vm = Vm("X.kt", "X", """
            |class X : ViewModel() {
            |    init { load() }
            |    private fun load() { viewModelScope.launch { access.read(1) } }
            |    fun refresh() { viewModelScope.launch { if (reads.ready(::refresh)) show() } }
            |    private suspend fun show() { access.read(2) }
            |}
            |""".trimMargin())
        assertEquals(listOf("X.kt:X.load"), ungated(vm))
    }

    @Test fun everyPageTellsItsViewModelWhileItShows() {
        val gated = viewModels().filter { it.text.contains("PageReads") && Regex("""\bval reads\b""").containsMatchIn(it.text) }.map { it.name }
        assertEquals("the view models with PageReads at emu477: $gated", 11, gated.size)
        val short = mutableListOf<String>()
        var gets = 0
        root.walkTopDown().filter { it.name.endsWith(".kt") }.forEach { f ->
            for (fn in topLevel(f.readText()).filter { Regex("""^(?:@\w+\s*)*(?:private |internal )?fun """).containsMatchIn(it) }) {
                for (name in gated) {
                    // "vm: Name = hiltViewModel(" or "val vm: pkg.Name = hiltViewModel(key = ...)", within one composable
                    val vars = Regex("""(\w+)\s*:\s*(?:[\w.]+\.)?$name\s*=\s*(?:[\w.]+\.)?hiltViewModel\(""").findAll(fn).map { it.groupValues[1] }.toList()
                    gets += vars.size
                    for (v in vars) {
                        val told = Regex("""WhileShown\(\s*$v\.reads\s*\)|RereadOnReconnect\([^\n]*\b$v\.reads\)""").findAll(fn).count()
                        if (told != 1) short += "${f.name}: $v ($name) told $told times"
                    }
                }
            }
        }
        assertTrue("composables that get these view models: $gets", gets >= 20)
        assertTrue("pages that do not say once when they show: $short", short.isEmpty())
    }
}
