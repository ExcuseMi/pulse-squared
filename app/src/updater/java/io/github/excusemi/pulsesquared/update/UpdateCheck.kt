package io.github.excusemi.pulsesquared.update

import java.io.File
import java.security.MessageDigest

/** What one check of the update channel found. */
sealed interface CheckResult {
    /** No channel URL set: nothing is checked. */
    data object NoChannel : CheckResult
    data object UpToDate : CheckResult
    /** Downloaded and verified: [file] is ready for the system installer. */
    data class Ready(val file: File, val info: UpdateInfo) : CheckResult
    /**
     * The channel offered a file that is not the one it described (checksum), or a build without a checksum: refused,
     * deleted, tried again next time.
     */
    data class Refused(val reason: String) : CheckResult
    /** No network, server down or an unreadable answer: tried again later, quietly. */
    data class Retry(val reason: String) : CheckResult
}

/**
 * One check: ask the source ([UpdateSource]: an update.json channel or a GitHub release) for the newest build, compare
 * its versionCode with [installedVersionCode], download the APK to [dir] and verify its sha256. Never throws: every
 * failure is a [CheckResult]. [fetchText] and [download] do the network (null or false: failed), so tests run it
 * without one.
 */
class UpdateCheck(
    private val dir: File,
    private val installedVersionCode: Int,
    private val fetchText: (String) -> String?,
    private val download: (String, File) -> Boolean,
    /** Called with the reason when a waiting verified download is deleted ([dropReason]). */
    private val onDropped: (String) -> Unit = {},
) {
    /**
     * One check at a time per download folder: the worker, app start and a tap on Check for updates can overlap, and a
     * second check deleting the first one's half-written download made it fail its checksum.
     */
    fun run(source: UpdateSource): CheckResult = synchronized(lockFor(dir)) { runLocked(source) }

    /** An update.json channel ([ChannelSource]); blank: no checks. */
    fun run(channelUrl: String): CheckResult = run(ChannelSource(channelUrl))

    private fun runLocked(source: UpdateSource): CheckResult {
        val answer = runCatching { source.latest(fetchText, installedVersionCode) }
            .getOrElse { SourceAnswer.Failed("no answer from the update channel") }
        val info = when (answer) {
            SourceAnswer.NoChannel -> return CheckResult.NoChannel
            SourceAnswer.NotNewer -> { drop(null); return CheckResult.UpToDate }
            is SourceAnswer.Failed -> return if (answer.refused) CheckResult.Refused(answer.reason) else CheckResult.Retry(answer.reason)
            is SourceAnswer.Newest -> answer.info
        }
        if (!UpdateManifest.isUpdate(info, installedVersionCode)) {
            drop(info.versionCode)
            return CheckResult.UpToDate
        }
        if (!dir.isDirectory && !dir.mkdirs()) return CheckResult.Retry("no room for the download")
        val target = File(dir, apkName(info.versionCode))
        if (target.isFile && sha256(target) == info.sha256) return CheckResult.Ready(target, info)
        val part = File(dir, target.name + ".part")
        part.delete()
        val ok = runCatching { download(info.url, part) }.getOrDefault(false)
        if (!ok || !part.isFile) {
            part.delete()
            return CheckResult.Retry("download failed")
        }
        if (sha256(part) != info.sha256) {
            part.delete()
            return CheckResult.Refused("the downloaded file does not match its checksum")
        }
        // Only now, with the new build verified, the waiting one goes: a failing download never leaves nothing to install.
        drop(info.versionCode, except = part)
        if (!part.renameTo(target)) {
            part.delete()
            return CheckResult.Retry("could not keep the download")
        }
        return CheckResult.Ready(target, info)
    }

    /** Downloads of builds that are installed now (or older) are removed. */
    fun removeInstalled() {
        dir.listFiles()?.forEach { f ->
            // A folder is not of these checks (Updater.CHOSEN_DIR).
            if (!f.isFile) return@forEach
            val code = codeOf(f.name)
            if (code == null || code <= installedVersionCode) f.delete()
        }
    }

    /** The verified download of a newer build than the installed one, the newest if there are several. */
    fun readyFile(): File? = dir.listFiles()?.filter { (codeOf(it.name) ?: 0) > installedVersionCode }?.maxByOrNull { codeOf(it.name)!! }

    /** Removes the downloads (but [except] and files an install still reads), telling [onDropped] when a waiting one went. */
    private fun drop(named: Int?, except: File? = null) {
        val waiting = readyFile()?.let { codeOf(it.name) }
        removeApks(except)
        if (waiting != null && readyFile() == null) onDropped(dropReason(waiting, named, installedVersionCode))
    }

    private fun removeApks(except: File? = null) { dir.listFiles()?.forEach { if (it.isFile && it != except && !inUse(it)) it.delete() } }

    companion object {
        private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        private fun lockFor(dir: File): Any = locks.getOrPut(dir.absolutePath) { Any() }

        fun apkName(versionCode: Int) = "pulsesquared-$versionCode.apk"
        fun codeOf(name: String): Int? = Regex("^pulsesquared-(\\d+)\\.apk$").find(name)?.groupValues?.get(1)?.toIntOrNull()

        /**
         * Pure: why the waiting verified download [waiting] was deleted, the source naming [named] (null: nothing newer
         * than [installed]).
         */
        fun dropReason(waiting: Int, named: Int?, installed: Int): String = when {
            named == null || named <= installed -> "the waiting build $waiting was dropped: the update source offers nothing newer than the installed $installed"
            named > waiting -> "the waiting build $waiting was replaced by the newer verified $named"
            else -> "the waiting build $waiting was dropped: the update source went back to $named"
        }

        /** Files a system installer reads now ([holdForInstall]), by path, until when (epoch ms). */
        private val held = java.util.concurrent.ConcurrentHashMap<String, Long>()
        const val HOLD_MS = 10 * 60_000L
        @Volatile var clock: () -> Long = System::currentTimeMillis

        /** The system installer opens [file] by its URI: the checks do not delete it for [HOLD_MS]. */
        fun holdForInstall(file: File) { held[file.absolutePath] = clock() + HOLD_MS }

        private fun inUse(file: File): Boolean {
            val until = held[file.absolutePath] ?: return false
            if (clock() < until) return true
            held.remove(file.absolutePath)
            return false
        }

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
