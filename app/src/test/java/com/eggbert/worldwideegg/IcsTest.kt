package com.eggbert.worldwideegg

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/** Repeating shifts in a work calendar. "Now" is noon on Saturday 12 December 2026 in New York. */
class IcsTest {
    private val zone = ZoneId.of("America/New_York")
    private val now = LocalDateTime.of(2026, 12, 12, 12, 0).atZone(zone).toInstant().toEpochMilli()
    private val before = TimeZone.getDefault()

    @Before fun setUp() = TimeZone.setDefault(TimeZone.getTimeZone(zone))
    @After fun tearDown() = TimeZone.setDefault(before)

    private fun event(start: String, end: String, vararg more: String) =
        (listOf("BEGIN:VEVENT", "UID:a", "SUMMARY:Shift", "DTSTART;TZID=America/New_York:$start", "DTEND;TZID=America/New_York:$end") +
            more + "END:VEVENT").joinToString("\r\n")

    private fun starts(vararg events: String) = Ics.parse("BEGIN:VCALENDAR\r\n" + events.joinToString("\r\n") + "\r\nEND:VCALENDAR", now)
        .map { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDateTime().toString() }

    @Test fun weeklyKeepsItsHourAcrossDaylightSaving() {
        val s = starts(event("20261005T090000", "20261005T170000", "RRULE:FREQ=WEEKLY;BYDAY=MO,WE"))
        assertEquals(listOf("2026-12-14T09:00", "2026-12-16T09:00", "2026-12-21T09:00"), s.take(3))
        assertEquals(12, s.size)
    }

    @Test fun everyOtherWeek() =
        assertEquals(listOf("2026-12-14T09:00", "2026-12-28T09:00"), starts(event("20261130T090000", "20261130T170000", "RRULE:FREQ=WEEKLY;INTERVAL=2")).take(2))

    @Test fun countIncludesPastDatesAndKeepsTheRunningShift() =
        assertEquals(listOf("2026-12-12T09:00", "2026-12-13T09:00"), starts(event("20261201T090000", "20261201T170000", "RRULE:FREQ=DAILY;COUNT=13")))

    @Test fun skippedMovedAndCancelledShifts() = assertEquals(
        listOf("2026-12-14T09:00", "2026-12-29T10:00"),
        starts(
            event("20261130T090000", "20261130T170000", "RRULE:FREQ=WEEKLY;UNTIL=20270105T000000Z", "EXDATE;TZID=America/New_York:20261221T090000"),
            event("20261229T100000", "20261229T180000", "RECURRENCE-ID;TZID=America/New_York:20261228T090000"),
            event("20270104T090000", "20270104T170000", "RECURRENCE-ID;TZID=America/New_York:20270104T090000", "STATUS:CANCELLED"),
        ),
    )

    @Test fun lastFridayOfTheMonth() =
        assertEquals(listOf("2026-12-25T09:00", "2027-01-29T09:00", "2027-02-26T09:00"), starts(event("20260130T090000", "20260130T170000", "RRULE:FREQ=MONTHLY;BYDAY=-1FR")))

    @Test fun allDayRepeats() {
        val text = "BEGIN:VEVENT\nUID:b\nSUMMARY:On call\nDTSTART;VALUE=DATE:20261101\nRRULE:FREQ=WEEKLY\nEND:VEVENT"
        val e = Ics.parse(text, now).first()
        assertEquals("2026-12-13T00:00", Instant.ofEpochMilli(e.start).atZone(zone).toLocalDateTime().toString())
        assertEquals(true, e.allDay)
    }

    @Test fun singleShiftsStillWork() {
        assertEquals(emptyList<String>(), starts(event("20261201T090000", "20261201T170000")))
        assertEquals(listOf("2026-12-20T09:00"), starts(event("20261220T090000", "20261220T170000")))
    }

    @Test fun alarmsDoNotReplaceTheShiftName() {
        val text = event("20261220T090000", "20261220T170000", "BEGIN:VALARM", "SUMMARY:Alarm", "TRIGGER:-PT15M", "END:VALARM")
        assertEquals("Shift", Ics.parse(text, now).single().title)
    }

    @Test fun rulesWeCannotReadFallBackToTheFirstDate() {
        val rule = "RRULE:FREQ=MONTHLY;BYDAY=MO,TU;BYSETPOS=1"
        assertEquals(emptyList<String>(), starts(event("20261201T090000", "20261201T170000", rule)))
        assertEquals(listOf("2026-12-21T09:00"), starts(event("20261221T090000", "20261221T170000", rule)))
    }
}