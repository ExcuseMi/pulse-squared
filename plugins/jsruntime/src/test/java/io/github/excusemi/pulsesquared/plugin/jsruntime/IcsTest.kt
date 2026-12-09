package io.github.excusemi.pulsesquared.plugin.jsruntime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** The ICS reader: recurrence (RRULE, EXDATE, RECURRENCE-ID), time zones across a DST change, UTC, all-day events, the one-year limit. */
class IcsTest {
    private val brussels = ZoneId.of("Europe/Brussels")
    private val now = LocalDateTime.of(2026, 1, 1, 0, 0).atZone(brussels).toInstant().toEpochMilli()

    private fun ics(vararg events: String) = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//test//EN\r\n" + events.joinToString("") { "BEGIN:VEVENT\r\n$it\r\nEND:VEVENT\r\n" } + "END:VCALENDAR\r\n"
    private fun ms(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0, zone: ZoneId = brussels) = LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()
    private fun between(text: String, from: Long, to: Long) = Ics.parse(text, brussels).between(from, to, now)

    @Test fun aWeeklyEventWithAnExdateAndAnOverrideComesOutRight() {
        val text = ics(
            "UID:standup\r\nSUMMARY:Stand-up\r\nDTSTART;TZID=Europe/Brussels:20260504T090000\r\nDTEND;TZID=Europe/Brussels:20260504T093000\r\nRRULE:FREQ=WEEKLY;BYDAY=MO;COUNT=5\r\nEXDATE;TZID=Europe/Brussels:20260518T090000",
            "UID:standup\r\nRECURRENCE-ID;TZID=Europe/Brussels:20260511T090000\r\nSUMMARY:Stand-up (moved)\r\nDTSTART;TZID=Europe/Brussels:20260511T140000\r\nDTEND;TZID=Europe/Brussels:20260511T143000",
        )
        val all = between(text, ms(2026, 5, 1), ms(2026, 7, 1))
        // 4 May, 11 May (moved to 14:00), 18 May removed, 25 May, 1 June.
        assertEquals(listOf(ms(2026, 5, 4, 9), ms(2026, 5, 11, 14), ms(2026, 5, 25, 9), ms(2026, 6, 1, 9)), all.map { it.start })
        assertEquals(listOf("Stand-up", "Stand-up (moved)", "Stand-up", "Stand-up"), all.map { it.title })
        assertEquals(30 * 60_000L, all[0].end - all[0].start)
        assertTrue(all.none { it.allDay })
    }

    @Test fun anAllDayEventIsADateFromLocalMidnight() {
        val text = ics(
            "UID:holiday\r\nSUMMARY:Holiday\r\nDTSTART;VALUE=DATE:20260710\r\nDTEND;VALUE=DATE:20260713",
            "UID:birthday\r\nSUMMARY:Birthday\r\nDTSTART;VALUE=DATE:20260301\r\nRRULE:FREQ=YEARLY",
        )
        val holiday = between(text, ms(2026, 7, 1), ms(2026, 8, 1)).single()
        assertTrue(holiday.allDay)
        assertEquals(ms(2026, 7, 10), holiday.start)
        assertEquals(ms(2026, 7, 13), holiday.end)
        // A one day event without DTEND, yearly.
        val birthday = between(text, ms(2026, 2, 1), ms(2027, 4, 1)).filter { it.title == "Birthday" }
        // The next one, in March 2027, is more than a year ahead of now (1 January 2026): not expanded.
        assertEquals(listOf(ms(2026, 3, 1)), birthday.map { it.start })
        assertEquals(ms(2026, 3, 2), birthday[0].end)
    }

    @Test fun aZonedEventKeepsItsWallTimeAcrossTheDstChange() {
        // Brussels went from CET to CEST on 29 March 2026: 09:00 is 08:00 UTC before and 07:00 UTC after.
        val text = ics("UID:daily\r\nSUMMARY:Daily\r\nDTSTART;TZID=Europe/Brussels:20260327T090000\r\nDTEND;TZID=Europe/Brussels:20260327T100000\r\nRRULE:FREQ=DAILY;COUNT=4")
        val all = between(text, ms(2026, 3, 26), ms(2026, 4, 5))
        assertEquals(
            listOf(
                LocalDateTime.of(2026, 3, 27, 8, 0), LocalDateTime.of(2026, 3, 28, 8, 0), LocalDateTime.of(2026, 3, 29, 7, 0), LocalDateTime.of(2026, 3, 30, 7, 0),
            ).map { it.toInstant(ZoneOffset.UTC).toEpochMilli() },
            all.map { it.start },
        )
        assertTrue(all.all { it.end - it.start == 3_600_000L })
    }

    @Test fun aUtcEventIsOneInstantAndAFloatingOneUsesTheAppZone() {
        val text = ics(
            "UID:utc\r\nSUMMARY:Call\r\nDTSTART:20260615T120000Z\r\nDTEND:20260615T130000Z",
            "UID:floating\r\nSUMMARY:Lunch\r\nDTSTART:20260615T120000\r\nDURATION:PT45M",
        )
        val all = between(text, ms(2026, 6, 15), ms(2026, 6, 16))
        val utc = all.first { it.title == "Call" }
        assertEquals(LocalDateTime.of(2026, 6, 15, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), utc.start)
        assertEquals(3_600_000L, utc.end - utc.start)
        val lunch = all.first { it.title == "Lunch" }
        assertEquals(ms(2026, 6, 15, 12), lunch.start)
        assertEquals(45 * 60_000L, lunch.end - lunch.start)
    }

    @Test fun aWindowsZoneNameIsUnderstood() {
        val text = ics("UID:t\r\nSUMMARY:Teams\r\nDTSTART;TZID=W. Europe Standard Time:20260615T100000\r\nDTEND;TZID=W. Europe Standard Time:20260615T110000")
        assertEquals(ms(2026, 6, 15, 10), between(text, ms(2026, 6, 15), ms(2026, 6, 16)).single().start)
    }

    @Test fun monthlyRulesWithANumberedWeekdayAndUntil() {
        val text = ics("UID:m\r\nSUMMARY:Last Friday\r\nDTSTART;TZID=Europe/Brussels:20260130T170000\r\nRRULE:FREQ=MONTHLY;BYDAY=-1FR;UNTIL=20260430T000000Z")
        assertEquals(
            listOf(ms(2026, 1, 30, 17), ms(2026, 2, 27, 17), ms(2026, 3, 27, 17), ms(2026, 4, 24, 17)),
            between(text, ms(2026, 1, 1), ms(2026, 12, 1)).map { it.start },
        )
    }

    @Test fun aCancelledEventAndATextWithEscapesAndFolds() {
        val text = ics(
            "UID:c\r\nSUMMARY:Gone\r\nSTATUS:CANCELLED\r\nDTSTART:20260615T120000Z",
            "UID:e\r\nSUMMARY:Dinner\\, with\\nfriends\r\nLOCATION:Market Hall\\; Oakvale\r\nDTSTART:20260615T180000Z\r\nDESCRIPTION:folded\r\n  line",
        )
        val e = between(text, ms(2026, 6, 15), ms(2026, 6, 16)).single()
        assertEquals("Dinner, with\nfriends", e.title)
        assertEquals("Market Hall; Oakvale", e.location)
    }

    @Test fun eventsAreExpandedAtMostAYearAhead() {
        val text = ics("UID:w\r\nSUMMARY:Weekly\r\nDTSTART;TZID=Europe/Brussels:20260105T090000\r\nRRULE:FREQ=WEEKLY")
        val all = between(text, now, ms(2030, 1, 1))
        assertTrue(all.isNotEmpty())
        assertTrue(all.last().start <= now + Ics.MAX_AHEAD_DAYS * 86_400_000L)
        assertTrue(all.size in 51..53)
    }

    @Test fun badContentIsSkippedNotThrown() {
        val feed = Ics.parse("garbage\r\nBEGIN:VEVENT\r\nSUMMARY:no start\r\nEND:VEVENT\r\nBEGIN:VEVENT\r\nDTSTART:nonsense\r\nEND:VEVENT", brussels)
        assertEquals(0, feed.size)
        assertEquals(0, feed.between(0, Long.MAX_VALUE / 2, now).size)
    }

    // Values a feed may hold that java.time cannot: none of them throws, and the other events of the feed stay.

    private val ok = "UID:ok\r\nSUMMARY:Ok\r\nDTSTART:20260105T100000Z\r\nDTEND:20260105T110000Z"
    private fun titles(bad: String) = between(ics(bad, ok), ms(2026, 1, 1), ms(2026, 12, 31)).map { it.title }

    @Test fun aMonthThatIsNoneIsLeftOutOfTheRule() {
        // BYMONTH=13 alone: the rule has no month of its own left, so it is yearly on the start's month.
        assertEquals(listOf("Ok", "Bad"), titles("UID:m\r\nSUMMARY:Bad\r\nDTSTART;VALUE=DATE:20260110\r\nRRULE:FREQ=YEARLY;BYMONTH=13"))
        // With a real month beside it only that month counts.
        val text = ics("UID:m\r\nSUMMARY:Bad\r\nDTSTART;VALUE=DATE:20260110\r\nRRULE:FREQ=YEARLY;BYMONTH=0,3,13,99")
        assertEquals(listOf(ms(2026, 3, 10)), between(text, ms(2026, 1, 11), ms(2026, 12, 31)).map { it.start })
        assertEquals(listOf("Ok", "Bad"), titles("UID:d\r\nSUMMARY:Bad\r\nDTSTART;VALUE=DATE:20260110\r\nRRULE:FREQ=MONTHLY;BYMONTHDAY=99,10;COUNT=1"))
    }

    @Test fun aDurationTooLongForTheClockIsCutNotThrown() {
        for (d in listOf("P999999999999999D", "P999999999999D", "P999999999999999W", "PT9999999999999999H")) {
            val timed = between(ics("UID:t\r\nSUMMARY:Bad\r\nDTSTART:20260110T100000Z\r\nDURATION:$d", ok), ms(2026, 1, 1), ms(2026, 12, 31))
            assertEquals(d, listOf("Ok", "Bad"), timed.map { it.title })
            assertEquals(d, Ics.MAX_LENGTH_DAYS * 86_400_000L, timed[1].end - timed[1].start)
            assertEquals(d, listOf("Ok", "Bad"), titles("UID:a\r\nSUMMARY:Bad\r\nDTSTART;VALUE=DATE:20260110\r\nDURATION:$d"))
        }
    }

    @Test fun anIntervalPastTheLastYearEndsTheRuleAtItsFirstEvent() {
        for (freq in listOf("YEARLY", "MONTHLY", "WEEKLY", "DAILY")) for (interval in listOf("1000000000", "2147483647")) {
            assertEquals("$freq $interval", listOf("Ok", "Bad"), titles("UID:i\r\nSUMMARY:Bad\r\nDTSTART:20260110T100000Z\r\nRRULE:FREQ=$freq;INTERVAL=$interval"))
        }
    }

    @Test fun aFeedOfManyOldDailyEventsEndsAndStillGivesEvents() {
        // 3000 daily events from 1990 are 13000 periods each before the window: the walk has a limit over the whole feed.
        val many = (1..3000).map { "UID:e$it\r\nSUMMARY:Old\r\nDTSTART:19900101T100000Z\r\nRRULE:FREQ=DAILY;BYMONTHDAY=${(1..31).joinToString(",")}" }
        val started = System.nanoTime()
        val all = between(ics(ok, *many.toTypedArray()), ms(2026, 1, 1), ms(2026, 1, 8))
        assertTrue(all.any { it.title == "Ok" })
        assertTrue("took ${(System.nanoTime() - started) / 1_000_000} ms", System.nanoTime() - started < 20_000_000_000L)
    }

    /**
     * A waste collection feed of to-dos (recycle.brechtserckx.be, fe=todo&tdb=1&tt=19:00): each VTODO due at the moment
     * to put the bins out (UTC), one day before the collection. Completed and cancelled ones, and one without a time, are left out.
     */
    @Test fun toDosComeAtTheirDueMoment() {
        fun todo(uid: String, summary: String, due: String, extra: String = "") = "BEGIN:VTODO\r\nUID:$uid\r\nSUMMARY:$summary\r\nDUE:$due\r\n${extra}END:VTODO\r\n"
        val text = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//recycle//EN\r\n" +
            todo("1", "Tuinafvalbak", "20261207T180000Z") +
            todo("2", "Restafval", "20261208T180000Z") + todo("3", "GF(t)/keukenafval", "20261208T180000Z") +
            todo("4", "PMD", "20261208T180000Z") + todo("5", "Papier-karton", "20261208T180000Z") +
            todo("6", "Glas", "20261208T180000Z", "STATUS:COMPLETED\r\n") + todo("7", "Grofvuil", "20261208T180000Z", "STATUS:CANCELLED\r\n") +
            todo("8", "Kerstbomen", "20261210", "") +
            "BEGIN:VTODO\r\nUID:9\r\nSUMMARY:No time\r\nEND:VTODO\r\n" +
            "END:VCALENDAR\r\n"
        val all = Ics.parse(text, brussels).between(ms(2026, 12, 1), ms(2026, 12, 12), ms(2026, 12, 1))
        assertEquals(listOf("Tuinafvalbak", "Restafval", "GF(t)/keukenafval", "PMD", "Papier-karton", "Kerstbomen"), all.map { it.title })
        assertTrue(all.all { it.todo })
        // Monday and Tuesday 19:00 in Brussels, start = end.
        assertEquals(ms(2026, 12, 7, 19), all[0].start)
        assertEquals(List(4) { ms(2026, 12, 8, 19) }, all.subList(1, 5).map { it.start })
        assertTrue(all.subList(0, 5).all { it.end == it.start && !it.allDay })
        // A date: all day.
        assertTrue(all[5].allDay)
        assertEquals(ms(2026, 12, 10), all[5].start)
    }
}
