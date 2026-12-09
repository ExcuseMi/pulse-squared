package io.github.excusemi.pulsesquared.surf

import io.github.excusemi.pulsesquared.tide.TideFixtures
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.cos

/** The recorded Biarritz hours (1 to 3 June 2026, the answer's offset UTC+1) and a clean made-up tide. */
object SurfFixtures {
    val biarritz: SurfHourly = requireNotNull(SurfHourlyParser.parse(TideFixtures.text("biarritz_surf_hourly.json")))

    /** A moment at the recorded answer's offset. */
    fun at(day: Int, hour: Int, minute: Int = 0): Long = LocalDateTime.of(2026, 6, day, hour, minute).toEpochSecond(ZoneOffset.ofHours(1))

    /** High water (2 m) at 00:00 and 12:00 UTC, low (-2 m) at 06:00 and 18:00, for two days; waves [waveM] all along. */
    fun clean(waveM: Double = 1.2, offsetSeconds: Int = 0): SurfHourly = SurfHourly(
        44.0, -1.5, offsetSeconds,
        List(49) { h -> SurfHour(T0 + h * 3600L, 2 * cos(2 * PI * h / 12), io.github.excusemi.pulsesquared.tide.Waves(waveM, 10.0, 280.0), null) },
    )

    /** 1 June 2026 00:00 UTC. */
    val T0: Long = LocalDateTime.of(2026, 6, 1, 0, 0).toEpochSecond(ZoneOffset.UTC)
}
