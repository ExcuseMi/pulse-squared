package io.github.excusemi.pulsesquared.history

import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.io.H5600HealthDecoder
import org.avmedia.gshockapi.io.LifeLogKept
import org.avmedia.gshockapi.io.LifeLogKeeper
import org.avmedia.gshockapi.model.StepCounterData

/**
 * The blocks of LifeLog reads that are not in the history yet, a file per read in [dir]. The watch does not send a block
 * again once it was confirmed, so each one is written here before that, and the file goes only when the read is in
 * the database. A read nobody stored (the link dropped, the page that asked was closed, the app was ended) is stored from
 * here: at once when the library says so, else at the next start of the app or the next read of that watch.
 *
 * A read that stopped early stays here ([EARLY]) until one of its watch came to its end: what the watch sends a second time
 * is left out of the hours, and a night whose two sections came in two reads is put together ([joined]).
 */
class LifeLogKeep(
    private val dir: File,
    /** The id a watch's history goes by, from its address. */
    private val keyOf: (address: String) -> String,
    /** Work off the caller's thread, one at a time. */
    private val later: (() -> Unit) -> Unit,
    /** Stores a read nobody else stores, under its watch's id. */
    private val store: (StepCounterData, watch: String) -> Unit,
    private val log: (String) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    /** A read stored from here is in the history ([RecoveredReads]). */
    private val recovered: (StepCounterData, watch: String) -> Unit = { _, _ -> },
) : LifeLogKeeper {
    /** The file of one read. [number]: its place among the files here, whatever the phone's clock did meanwhile. */
    private class Kept(val file: File, val number: Long, val read: String, val address: String, val early: Boolean)

    /** The reads in the history already, by name: a read recovered from its file and then stored by its caller too counts once. */
    private val inHistory = LinkedHashSet<String>()

    /** The reads of this process: [start] leaves them, one may still be running. */
    private val own = java.util.Collections.synchronizedSet(HashSet<String>())

    /** The reads a block of which could not be written: nothing goes behind it, a later block after a gap would be read wrong. */
    private val broken = java.util.Collections.synchronizedSet(HashSet<String>())

    /** The reads whose file could not be read back in this process: said once, tried again at the next start. */
    private val unread = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun name(number: Long, read: String, address: String, end: String) = "${number}_$read@${java.net.URLEncoder.encode(address, "UTF-8")}$end"

    /** The reads given to [store]: nobody else tells of them. */
    private val fromHere = java.util.Collections.synchronizedSet(HashSet<String>())

    /** The files, the oldest read first. */
    private fun files(): List<Kept> = dir.listFiles().orEmpty().mapNotNull { f ->
        val end = listOf(OPEN, EARLY).firstOrNull { f.name.endsWith(it) } ?: return@mapNotNull null
        val (start, address) = f.name.removeSuffix(end).split('@', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        val number = start.substringBefore('_').toLongOrNull() ?: return@mapNotNull null
        Kept(f, number, start.substringAfter('_'), java.net.URLDecoder.decode(address, "UTF-8"), end == EARLY)
    }.sortedBy { it.number }

    override fun confirmed(watch: String, read: String, record: ByteArray) {
        if (read in broken) return
        own += read
        try {
            val all = files()
            val file = all.firstOrNull { it.read == read }?.file ?: run {
                dir.mkdirs()
                // One read of a watch at a time: every other of its files is an earlier read's. The files of now, not of
                // when [later] comes to it: a read that began meanwhile still runs.
                val earlier = all.filter { !it.early }
                later { recover(earlier.filter { keyOf(it.address) == keyOf(watch) }) }
                File(dir, name((all.lastOrNull()?.number ?: 0L) + 1, read, watch, OPEN))
            }
            FileOutputStream(file, true).use { it.write(record) }
        } catch (t: Throwable) {
            broken += read
            log("LifeLog: a block could not be written to the phone's storage (${t.javaClass.simpleName}: ${t.message}); the rest of this read is in memory only")
            throw t
        }
    }

    override fun notGiven(watch: String, read: String, data: StepCounterData) = later {
        fromHere += read
        store(data, keyOf(watch))
    }

    /** At the end of the app's start: stores the reads the last process did not. */
    fun start() {
        val left = files()
        left.filter { it.early && isOld(it) }.forEach { it.file.delete() }
        left.filter { !it.early && it.read !in own }.takeIf { it.isNotEmpty() }?.let { later { recover(it) } }
    }

    private fun isOld(r: Kept) = r.file.lastModified() < now() - MAX_AGE_MS

    private fun recover(reads: List<Kept>) = reads.forEach { r ->
        if (isStored(r.read) || r.read in unread || !r.file.exists()) return@forEach
        val data = decode(r)
        if (data == null) {
            // A failure to read may pass, so the file stays for a while. (Without its first block nothing of a read has a time.)
            unread += r.read
            val old = isOld(r)
            log("LifeLog: a read that was not stored cannot be read back (${r.file.length()} bytes), ${if (old) "left out" else "tried again at the next start"}")
            if (old) r.file.delete()
        } else {
            log("LifeLog: a read that was not stored is stored now, steps ${data.currentDaySteps} at ${data.timestamp}")
            fromHere += r.read
            store(data, keyOf(r.address))
        }
    }

    private fun decode(r: Kept): StepCounterData? =
        runCatching { r.file.readBytes() }.getOrNull()?.let(LifeLogKept::decode)?.copy(keptAs = r.read)

    /** Whether the read named [read] is stored from here, not by the one who asked for it. */
    fun recovers(read: String?): Boolean = read != null && read in fromHere

    /** Whether the read named [read] is in the history. */
    fun isStored(read: String?): Boolean = read != null && synchronized(inHistory) { read in inHistory }

    /** The read [data] of the watch with id [watch] put together with its others that stopped early ([H5600HealthDecoder.joined]). */
    fun joined(data: StepCounterData, watch: String): StepCounterData {
        val read = data.keptAs ?: return data
        val all = files()
        val number = numberOf(read, all)
        val (earlier, later) = all.filter { it.early && it.read != read && keyOf(it.address) == watch }.partition { it.number < number }
        if (earlier.isEmpty() && later.isEmpty()) return data
        return H5600HealthDecoder.joined(data, earlier.mapNotNull { decode(it)?.raw }, later = later.mapNotNull { decode(it)?.raw })
    }

    /** The place of [read]; a read without a file is the newest. */
    private fun numberOf(read: String, all: List<Kept>): Long = all.firstOrNull { it.read == read }?.number ?: Long.MAX_VALUE

    /**
     * [data] is in the history of the watch with id [watch] now: its file is not needed, or only for the next read
     * ([joined]). The file goes by the read's name alone: a watch joined with another meanwhile has another id.
     */
    fun stored(data: StepCounterData, watch: String) {
        val read = data.keptAs ?: return
        // Before the file goes: an app ended in between tells of it after the next start.
        if (fromHere.remove(read)) recovered(data, watch)
        synchronized(inHistory) {
            inHistory += read
            if (inHistory.size > REMEMBERED) inHistory.remove(inHistory.first())
        }
        val all = files()
        val number = numberOf(read, all)
        all.firstOrNull { it.read == read && !it.early }?.let {
            if (!data.stoppedEarly || !it.file.renameTo(File(dir, name(it.number, read, it.address, EARLY)))) it.file.delete()
        }
        // The watch sent all it had: nothing of the earlier ones comes again.
        if (!data.stoppedEarly) all.filter { it.early && it.number < number && keyOf(it.address) == watch }.forEach { it.file.delete() }
    }

    companion object {
        private const val OPEN = ".open"
        private const val EARLY = ".early"
        private const val REMEMBERED = 200
        private const val MAX_AGE_MS = 7 * 24 * 60 * 60_000L

        /** The app's own, null before [install]. */
        @Volatile var shared: LifeLogKeep? = null
            private set

        /** Keeps the reads' blocks from now on, once [io.github.excusemi.pulsesquared.watch.WatchIds.identity] is set; [store] as a read of its watch. What the last process left: [start]. */
        fun install(context: android.content.Context, store: (StepCounterData, watch: String) -> Unit) {
            val app = context.applicationContext
            @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1))
            val log = { line: String -> io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.Health, line) }
            val keep = LifeLogKeep(
                File(app.noBackupFilesDir, "lifelog"),
                keyOf = { io.github.excusemi.pulsesquared.watch.WatchIds.of(it) },
                later = { work ->
                    scope.launchSafely(work) { io.github.excusemi.pulsesquared.log.AppLog.failure(io.github.excusemi.pulsesquared.log.LogSource.Health, "Storing a kept LifeLog read failed", it) }
                },
                store = store, log = log,
                recovered = { data, watch ->
                    ReadScope.of(HistoryMapper.map(data))?.let { RecoveredReads.add(app, watch, it) }
                    runCatching { RecoveredDay.show(app, watch, data) }
                        .onFailure { io.github.excusemi.pulsesquared.log.AppLog.failure(io.github.excusemi.pulsesquared.log.LogSource.Health, "Showing a recovered LifeLog read failed", it) }
                },
            )
            shared = keep
            LifeLogKept.keeper = keep
        }

        private fun kotlinx.coroutines.CoroutineScope.launchSafely(work: () -> Unit, failed: (Throwable) -> Unit) {
            launch { runCatching(work).onFailure(failed) }
        }
    }
}
