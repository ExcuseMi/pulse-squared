package io.github.excusemi.pulsesquared.plugin.healthconnect

import android.content.Context
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** A heart rate record this app wrote, as Health Connect has it. The offsets are of the time zone it was written in. */
data class OwnHeartRate(
    val id: String,
    val version: Long,
    val startOffset: ZoneOffset?,
    val endOffset: ZoneOffset?,
    val samples: List<BpmSample>,
    val watchModel: String? = null,
) {
    val start: Instant get() = samples.first().time
    val end: Instant get() = samples.last().time
}

/**
 * The only place that reads Health Connect: this app's own heart rate records, nothing else (PluginBoundaryTest). The
 * app has no read permission; with the write permission Health Connect gives an app the records it inserted itself and
 * refuses those of any other app. Throws when it refuses.
 */
internal class OwnRecords(private val context: Context) {
    /** The records that begin from [from] up to [to] (not included), in time order. */
    suspend fun heartRate(from: Instant, to: Instant): List<OwnHeartRate> {
        return allPages { page -> read(from, to, PAGE, page)?.let { own(it) to it.pageToken } }
    }

    /** When the first record from [from] up to [to] begins; null: there is none. */
    suspend fun firstHeartRate(from: Instant, to: Instant): Instant? = read(from, to, 1, null)?.let(::own)?.firstOrNull()?.start

    private suspend fun read(from: Instant, to: Instant, pageSize: Int, page: String?): ReadRecordsResponse<HeartRateRecord>? {
        // Before Android 14 Health Connect gives an app 30 days, also of its own records.
        val begin = if (Build.VERSION.SDK_INT >= 34) from else maxOf(from, Instant.now().minus(Duration.ofDays(29)))
        if (!begin.isBefore(to)) return null
        return HealthConnectClient.getOrCreate(context).readRecords(
            ReadRecordsRequest(
                HeartRateRecord::class, TimeRangeFilter.between(begin, to),
                dataOriginFilter = setOf(DataOrigin(context.packageName)), pageSize = pageSize, pageToken = page,
            ),
        )
    }

    private fun own(r: ReadRecordsResponse<HeartRateRecord>): List<OwnHeartRate> = r.records.mapNotNull { h ->
        val id = h.metadata.clientRecordId
        if (h.metadata.dataOrigin.packageName != context.packageName || id == null || h.samples.isEmpty()) return@mapNotNull null
        OwnHeartRate(id, h.metadata.clientRecordVersion, h.startZoneOffset, h.endZoneOffset, h.samples.map { BpmSample(it.time, it.beatsPerMinute) }.sortedBy { it.time }, h.metadata.device?.model)
    }

    private companion object { const val PAGE = 500 }
}

/** All pages of [read] (a page's items and the token of the next; null or empty: the last); throws when one of them does. */
internal suspend fun <T> allPages(read: suspend (page: String?) -> Pair<List<T>, String?>?): List<T> {
    val out = ArrayList<T>()
    var page: String? = null
    do {
        val (items, next) = read(page) ?: break
        out += items
        page = next?.takeIf { it.isNotEmpty() }
    } while (page != null)
    return out
}
