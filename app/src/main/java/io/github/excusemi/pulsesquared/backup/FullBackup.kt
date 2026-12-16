package io.github.excusemi.pulsesquared.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The full backup: the normal backup's zip with the secrets, the JS plugins' on and approved state and this phone's
 * calendar choices in it ([ExportRules.takenInFull]), sealed with a password the person types. AES-256-GCM, the key
 * from PBKDF2-HMAC-SHA256 with a random salt; the header (magic, iterations, salt, nonce) is bound to the text as
 * associated data. Only a file that opens with its password is read as full ([AppDataContent.full]): a plain zip
 * that says "full" in its manifest is a normal backup. Android-free.
 */
object FullBackup {
    const val MIME = "application/octet-stream"
    const val MIN_PASSWORD = 8
    private val MAGIC = "PSQFULL1".toByteArray(Charsets.US_ASCII)
    private const val ITERATIONS = 600_000
    private const val SALT = 16
    private const val NONCE = 12
    private const val HEADER = 8 + 4 + SALT + NONCE

    /** A full backup's file is no zip: its own ending, so the picker does not offer a zip viewer. */
    fun fileName(date: String): String = "pulse-squared-full-$date.psbackup"

    /** Whether [head] (the first bytes of a file) is a full backup. */
    fun isSealed(head: ByteArray): Boolean = head.size >= MAGIC.size && MAGIC.indices.all { head[it] == MAGIC[it] }

    fun seal(zip: ByteArray, password: CharArray, iterations: Int = ITERATIONS): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT).also(random::nextBytes)
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER).put(MAGIC).putInt(iterations).put(salt).put(nonce).array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, nonce))
        cipher.updateAAD(header)
        return header + cipher.doFinal(zip)
    }

    /** The zip inside [file]; null for a wrong password or a damaged file (GCM tells the two apart from neither). */
    fun open(file: ByteArray, password: CharArray): ByteArray? {
        if (file.size <= HEADER || !isSealed(file)) return null
        val b = ByteBuffer.wrap(file)
        b.position(MAGIC.size)
        val iterations = b.int
        if (iterations !in 10_000..10_000_000) return null
        val salt = ByteArray(SALT).also { b.get(it) }
        val nonce = ByteArray(NONCE).also { b.get(it) }
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, nonce))
            cipher.updateAAD(file, 0, HEADER)
            cipher.doFinal(file, HEADER, file.size - HEADER)
        } catch (e: AEADBadTagException) {
            null
        }
    }

    private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    /** [content] as a sealed full backup. */
    fun write(content: AppDataContent, password: CharArray): ByteArray {
        val zip = ByteArrayOutputStream().also { AppDataArchive.write(it, content) }.toByteArray()
        return seal(zip, password)
    }

    /** A sealed file opened with [password]: [ArchiveRead.Ok] with [AppDataContent.full] set, or [ArchiveRead.WrongPassword]. */
    fun read(file: ByteArray, password: CharArray): ArchiveRead {
        val zip = open(file, password) ?: return ArchiveRead.WrongPassword
        return when (val r = AppDataArchive.read(ByteArrayInputStream(zip))) {
            is ArchiveRead.Ok -> ArchiveRead.Ok(r.content.copy(full = true))
            else -> r
        }
    }

    /** No file is read past this into memory. */
    const val MAX_BYTES = 512L * 1024 * 1024

    /** [input] whole when it is a full backup (null when it is not, read nothing past the header). Its stream must support mark. */
    fun readIfSealed(input: InputStream): ByteArray? {
        input.mark(MAGIC.size)
        val head = ByteArray(MAGIC.size)
        var n = 0
        while (n < head.size) { val r = input.read(head, n, head.size - n); if (r < 0) break; n += r }
        input.reset()
        if (n < head.size || !isSealed(head)) return null
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            total += r
            if (total > MAX_BYTES) return null
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }
}
