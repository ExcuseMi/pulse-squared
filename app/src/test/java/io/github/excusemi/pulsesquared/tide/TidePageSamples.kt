package io.github.excusemi.pulsesquared.tide

import io.github.excusemi.pulsesquared.ui.tide.TidePageUi

/** Tide page states from the recorded answers, for the page tests and the screenshots. */
object TidePageSamples {
    const val NOW_MS = TideFixtures.NOW_SEC * 1000
    private val report = requireNotNull(MarineParser.parse(TideFixtures.text("biarritz_marine.json"), TideFixtures.text("biarritz_wind.json")))

    private fun data(place: Place, km: Double, ageMin: Long) = TideData(place, report, km, NOW_MS - ageMin * 60_000)

    val automatic = TidePageUi(data = data(Place(TideLocationRule.PHONE, 43.48, -1.56), 7.4, 12))
    val preset = TidePageUi(choice = TideLocation.Preset(TideFixtures.BIARRITZ), data = data(TideFixtures.BIARRITZ, 7.4, 3))
    val offline = data(TideFixtures.BIARRITZ, 7.4, 150).let {
        TidePageUi(choice = TideLocation.Preset(TideFixtures.BIARRITZ), data = it, problem = TideText.problem(MarineProblem.NoNetwork(), it, NOW_MS))
    }
    val inland = TidePageUi(
        choice = TideLocation.Preset(TideFixtures.MADRID),
        data = data(TideFixtures.MADRID, SeaPoint.distanceKm(40.42, -3.70, report.seaLat, report.seaLon), 5),
    )
    /** Oostende (a public town), the watch on Zeebrugge from this app: the page names the nearest and offers it. The curve is the recorded one, moved. */
    val OOSTENDE = Place("Oostende, Flanders, Belgium", 51.22, 2.91)
    private val oostendeStation = org.avmedia.gshockapi.io.TideStations.ALL.first { it.name == "Oostende" }
    val differs = TidePageUi(
        choice = TideLocation.Preset(OOSTENDE),
        data = TideData(OOSTENDE, report.copy(seaLat = 51.25, seaLon = 2.88), 3.5, NOW_MS - 4 * 60_000),
        near = TidePorts.nearest(OOSTENDE.lat, OOSTENDE.lon, org.avmedia.gshockapi.io.TideStations.ALL),
        onWatch = OnWatch(OnWatch.Shown.Named("Zeebrugge"), OnWatch.From.ThisApp, NOW_MS - 26 * 3_600_000, true),
        setTo = oostendeStation,
    )
    val sent = differs.copy(onWatch = OnWatch(OnWatch.Shown.Named("Oostende"), OnWatch.From.ThisApp, NOW_MS, true), setTo = null, watchMessage = "Oostende sent to the watch and selected.")

    val noPermission = TidePageUi(problem = TideText.missing(PhoneFix.NoPermission), needsPermission = true)
}
