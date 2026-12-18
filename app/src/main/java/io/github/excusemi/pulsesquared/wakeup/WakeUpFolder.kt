package io.github.excusemi.pulsesquared.wakeup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlin.random.Random

/** How a wake-up picks its file from the chosen folder. */
enum class FolderOrder { RANDOM, IN_ORDER }

/** One child of the chosen folder: its document [uri], shown [name] and MIME type. */
data class FolderEntry(val uri: String, val name: String, val mime: String?)

/** The choice of one audio file from a folder for a wake-up; no Android in here. */
object FolderPick {
    /** Sorted by name, ignoring case first, so "In order" is the order a file manager shows. */
    private val byName: Comparator<String> = String.CASE_INSENSITIVE_ORDER.then(naturalOrder())

    /** The audio files of [entries] (by MIME type; subfolders and other files left out), sorted by name. */
    fun audio(entries: List<FolderEntry>): List<FolderEntry> =
        entries.filter { it.mime?.startsWith("audio/") == true }.sortedWith(compareBy(byName) { it.name })

    /**
     * The file to play; null when the folder holds no audio. [IN_ORDER]: the next by name after [last], from the
     * first again after the last one. [RANDOM]: any, but never [last] again when there is more than one.
     */
    fun choose(entries: List<FolderEntry>, order: FolderOrder, last: String?, random: Random = Random.Default): FolderEntry? {
        val files = audio(entries)
        if (files.isEmpty()) return null
        return when (order) {
            FolderOrder.IN_ORDER -> last?.let { l -> files.firstOrNull { byName.compare(it.name, l) > 0 } } ?: files.first()
            FolderOrder.RANDOM -> {
                val others = files.filter { it.name != last }.ifEmpty { files }
                others[random.nextInt(others.size)]
            }
        }
    }
}

/**
 * The file of one phone ring from the chosen folder, and its App log lines. Every ring picks anew: the first, a
 * snooze's, a heavy sleeper's next stretch and a ring again in the awake check alike. No Android in here.
 */
object FolderRing {
    /**
     * [entries]: the folder's children, null when they cannot be read ([allowed]: its read permission is still held;
     * [slow]: the folder gave no answer in time).
     */
    fun pick(entries: List<FolderEntry>?, allowed: Boolean, order: FolderOrder, last: String?, random: Random = Random.Default,
             slow: Boolean = false): WakeUpFolder.Result {
        if (entries == null) return WakeUpFolder.Result.Failed(when {
            slow -> WakeUpFolder.Problem.SLOW
            allowed -> WakeUpFolder.Problem.GONE
            else -> WakeUpFolder.Problem.NO_PERMISSION
        })
        return FolderPick.choose(entries, order, last, random)?.let { WakeUpFolder.Result.Picked(it) }
            ?: WakeUpFolder.Result.Failed(WakeUpFolder.Problem.EMPTY)
    }

    fun orderWord(order: FolderOrder): String = if (order == FolderOrder.IN_ORDER) "in order" else "random"

    /**
     * The files to try for one ring, [picked] first: when it cannot be played, the folder's other audio files after it
     * by name (from the first again after the last), so a folder song plays while any of them can.
     */
    fun tries(entries: List<FolderEntry>, picked: FolderEntry): List<FolderEntry> {
        val files = FolderPick.audio(entries).filter { it.uri != picked.uri }
        val after = files.indexOfFirst { String.CASE_INSENSITIVE_ORDER.compare(it.name, picked.name) > 0 }.let { if (it < 0) files.size else it }
        return listOf(picked) + files.drop(after) + files.take(after)
    }

    /** The ring's line for [file] of [folder] that plays. */
    fun playsLine(file: String, folder: String, order: FolderOrder): String =
        "Wake-up: the phone plays '$file' from the folder $folder (${orderWord(order)})"

    /** [picked] of [folder] could not be played ([why]); [other] of the folder plays instead. */
    fun otherLine(picked: String, why: String, other: String, folder: String): String =
        "Wake-up: '$picked' from the folder $folder could not be played ($why), the phone plays '$other' from it instead"

    /**
     * [picked] of [folder] could not be played ([why]), nor the [others] other files of it: a phone tone plays
     * instead ([played]) or none.
     */
    fun failedLine(picked: String, why: String, others: Int, folder: String, played: Boolean): String =
        "Wake-up: '$picked' from the folder $folder could not be played ($why)" +
            (if (others > 0) ", nor the $others other " + (if (others == 1) "file" else "files") + " of it" else "") +
            ", " + if (played) "a phone tone plays instead" else "no tone either"

    /** The ring's line when no file of [folder] could be picked ([listMillis]: how long its listing could take). */
    fun problemLine(folder: String, problem: WakeUpFolder.Problem, listMillis: Long = RingOpen.LIST_MILLIS): String =
        "Wake-up: the folder $folder " + problemWords(problem, listMillis) + ", a phone tone plays instead"

    /** Why no file of a folder could be picked, after "the folder X". */
    fun problemWords(problem: WakeUpFolder.Problem, listMillis: Long): String = when (problem) {
        WakeUpFolder.Problem.EMPTY -> "holds no audio files"
        WakeUpFolder.Problem.GONE -> "cannot be read (moved or deleted)"
        WakeUpFolder.Problem.NO_PERMISSION -> "is no longer allowed"
        WakeUpFolder.Problem.SLOW -> "gave no answer within ${(listMillis + 999) / 1_000} s"
    }
}

/** The chosen folder as Android gives it (a document tree with a lasting read permission). */
object WakeUpFolder {
    /** Why no file of the folder could be picked. */
    enum class Problem { NO_PERMISSION, GONE, EMPTY, SLOW }

    sealed interface Result {
        data class Picked(val entry: FolderEntry) : Result
        data class Failed(val problem: Problem) : Result
    }

    /** The folder's direct children, or null when they cannot be read. */
    fun list(context: Context, tree: Uri): List<FolderEntry>? = runCatching {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE)
        context.contentResolver.query(children, columns, null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    add(FolderEntry(DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), c.getString(1) ?: id, c.getString(2)))
                }
            }
        }
    }.getOrNull()

    /** How many audio files the folder holds; null when it cannot be read. */
    fun count(context: Context, tree: Uri): Int? = list(context, tree)?.let { FolderPick.audio(it).size }

    /** The folder's shown name; its last path part when the provider gives none. */
    fun name(context: Context, tree: Uri): String = runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfterLast(':').substringAfterLast('/') }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: tree.toString()

    /** Picks the file to play now from [tree], after [last] (the name played before), as [FolderRing.pick]. */
    fun pick(context: Context, tree: Uri, order: FolderOrder, last: String?): Result =
        FolderRing.pick(list(context, tree), allowed(context, tree), order, last)

    /** The lasting read permission of [tree] is still held. */
    fun allowed(context: Context, tree: Uri): Boolean =
        runCatching { context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission } }.getOrDefault(false)

    /** Gives back the lasting read permission of a file or folder no longer the sound. */
    fun release(context: Context, uri: Uri) {
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
}
