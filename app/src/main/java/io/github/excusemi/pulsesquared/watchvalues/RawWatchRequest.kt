package io.github.excusemi.pulsesquared.watchvalues

import javax.inject.Inject
import javax.inject.Singleton

fun interface RawRequester {
    suspend fun request(code: Int, timeoutMs: Long): List<String>

    /** The watch answered `FF 81` to [code]: it does not have that code. */
    class NotSupported(code: Int) : IllegalStateException("0x%02X is not supported by this watch".format(code))
}

/**
 * The variables' view of the settings reads of the watch the running code is for (its own link): the answer to read-request [code] as the
 * text the raw cache keeps ("0x41 01 02"), or nothing. It has no request path of its own: the library's
 * notification handler is never replaced, and nothing is read while a LifeLog transfer runs.
 * A refusal with status 81 throws [RawRequester.NotSupported].
 */
@Singleton
class RawWatchRequest @Inject constructor() : RawRequester {
    override suspend fun request(code: Int, timeoutMs: Long): List<String> {
        val link = io.github.excusemi.pulsesquared.data.repository.Watches.acting() ?: return emptyList()
        val reply = link.readSetting(RawSettings.requestFor(code), timeoutMs)
        if (notSupported(reply.failure)) throw RawRequester.NotSupported(code)
        return reply.frame?.let { listOf("0x" + it.joinToString(" ") { b -> "%02X".format(b.toInt() and 0xFF) }) }.orEmpty()
    }

    companion object {
        /** The library's refusal texts name the status: "watch refused: status 81", "... (status 81)." */
        fun notSupported(failure: String?): Boolean = failure != null && Regex("status 81\\b").containsMatchIn(failure)
    }
}
