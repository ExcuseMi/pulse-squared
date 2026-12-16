package io.github.excusemi.pulsesquared.plugin.jsruntime

import java.io.ByteArrayOutputStream
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * A zip's files as a tree (path to bytes), for [PluginTree.scan]. Refuses, with the reason, a zip that is not complete
 * (still being copied: its end record is missing or names more entries than it holds), one with unsafe paths, and one
 * over the limits (entries, bytes in all, bytes per file: counted while unpacking, not trusted from the headers).
 */
object ZipTree {
    const val MAX_ENTRIES = 400
    /** Bytes in all (and a repository's zip at most, [Channels.MAX_ZIP]): room for several plugins of [PluginTree.MAX_PLUGIN_BYTES]. */
    const val MAX_TOTAL = 8 * 1024 * 1024
    /** One file at most: over a plugin's own limit ([PluginTree.MAX_PLUGIN_BYTES]), so a plugin too big is named as such by its scan. */
    const val MAX_ENTRY = 1024 * 1024

    sealed interface Result {
        data class Ok(val tree: Map<String, ByteArray>) : Result
        data class Bad(val reason: String) : Result
    }

    /** The entry count of the end of central directory record; null when there is none (a zip cut short). */
    private fun endRecordEntries(b: ByteArray): Int? {
        val from = b.size - 22
        val to = maxOf(0, from - 65_535)
        for (i in from downTo to) {
            if (b[i] == 0x50.toByte() && b[i + 1] == 0x4b.toByte() && b[i + 2] == 0x05.toByte() && b[i + 3] == 0x06.toByte()) {
                return (b[i + 10].toInt() and 0xff) or ((b[i + 11].toInt() and 0xff) shl 8)
            }
        }
        return null
    }

    fun read(bytes: ByteArray): Result {
        if (bytes.size < 22 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4b.toByte()) return Result.Bad("not a zip file")
        val expected = endRecordEntries(bytes) ?: return Result.Bad("not a complete zip (cut short, or still being copied)")
        val tree = linkedMapOf<String, ByteArray>()
        var entries = 0
        var total = 0L
        try {
            ZipInputStream(bytes.inputStream()).use { zip ->
                val buf = ByteArray(8192)
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (++entries > MAX_ENTRIES) return Result.Bad("more than $MAX_ENTRIES entries")
                    val name = e.name.replace('\\', '/').trimEnd('/')
                    if (e.isDirectory) continue
                    if (name.startsWith("/") || name.split('/').any { it == ".." } || name.contains(':')) return Result.Bad("an unsafe path: $name")
                    val out = ByteArrayOutputStream()
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                        if (out.size() > MAX_ENTRY) return Result.Bad("$name is over ${MAX_ENTRY / 1024} KB")
                        if (total > MAX_TOTAL) return Result.Bad("over ${MAX_TOTAL / 1024 / 1024} MB unpacked")
                    }
                    tree[name] = out.toByteArray()
                }
            }
        } catch (e: ZipException) {
            return Result.Bad("a broken zip: ${e.message}")
        } catch (e: java.io.IOException) {
            return Result.Bad("a broken zip: ${e.message}")
        }
        if (entries < expected) return Result.Bad("not a complete zip (cut short, or still being copied)")
        return Result.Ok(tree)
    }
}
