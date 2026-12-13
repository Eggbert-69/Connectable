package com.eggbert.worldwideegg

import java.net.HttpURLConnection
import java.net.URL
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.temporal.ChronoUnit

/** Fetches and parses a public iCloud (or any .ics) calendar link. */
object Ics {

    fun normalizeUrl(raw: String): String {
        // iCloud links sometimes lose the "p##" server prefix when copied; any p## server redirects to the right one
        val u = raw.trim().replace(Regex("""^((?:webcal|https?)://)(-caldav\.icloud\.com)""", RegexOption.IGNORE_CASE), "$1p01$2")
        return when {
            u.startsWith("webcal://", true) -> "https://" + u.substring(9)
            u.startsWith("http://", true) -> "https://" + u.substring(7)
            else -> u
        }
    }

    fun fetch(rawUrl: String): String {
        var url = URL(normalizeUrl(rawUrl))
        repeat(5) {
            val c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 20000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "Connectable")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw Exception("Redirect without location")
                url = URL(url, normalizeUrl(loc)); c.disconnect(); return@repeat
            }
            if (code != 200) throw Exception("Calendar link returned HTTP $code")
            return c.inputStream.bufferedReader().use { it.readText() }
        }
        throw Exception("Too many redirects")
    }

    private val dt = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss").withResolverStyle(ResolverStyle.STRICT)
    private val d = DateTimeFormatter.BASIC_ISO_DATE

    private data class Stamp(val time: ZonedDateTime, val allDay: Boolean) {
        val date: LocalDate get() = time.toLocalDate()
        val millis: Long get() = time.toInstant().toEpochMilli()
        val key: Long get() = if (allDay) date.toEpochDay() else millis
    }

    private data class Property(val value: String, val params: Map<String, String>) {
        fun time(zone: ZoneId = ZoneId.systemDefault(), raw: String = value) = parseTime(raw, params, zone)
    }

    private class Event {
        val props = HashMap<String, MutableList<Property>>()
        operator fun get(name: String) = props[name]?.firstOrNull()
        val uid get() = get("UID")?.value?.trim()?.takeIf { it.isNotEmpty() }
        val cancelled get() = get("STATUS")?.value?.trim().equals("CANCELLED", true)
    }

    // Calendar days are added in the event's zone. Clock hours are elapsed time.
    private data class Span(val days: Long, val clock: Duration = Duration.ZERO) {
        fun end(start: Stamp) = runCatching { start.time.plusDays(days).plus(clock).toInstant().toEpochMilli() }.getOrNull()
    }

    private fun parseTime(value: String, params: Map<String, String>, fallback: ZoneId): Stamp? = try {
        val v = value.trim()
        val zone = if (v.endsWith("Z", true)) ZoneOffset.UTC else
            params["TZID"]?.let { runCatching { ZoneId.of(it.trim('"')) }.getOrNull() } ?: fallback
        if (params["VALUE"].equals("DATE", true) || v.length == 8)
            Stamp(LocalDate.parse(v, d).atStartOfDay(zone), true)
        else Stamp(LocalDateTime.parse(v.uppercase().removeSuffix("Z"), dt).atZone(zone), false)
    } catch (e: Exception) { null }

    private val duration = Regex("""\+?P(?:(\d+)W|(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?)""")

    private fun parseDuration(value: String): Span? = runCatching {
        val m = duration.matchEntire(value.trim().uppercase()) ?: return null
        if (m.groupValues.drop(1).all { it.isEmpty() }) return null
        fun n(i: Int) = m.groupValues[i].ifEmpty { "0" }.toLong()
        val days = Math.addExact(Math.multiplyExact(n(1), 7L), n(2))
        Span(days, Duration.ofHours(n(3)).plusMinutes(n(4)).plusSeconds(n(5)))
    }.getOrNull()

    private fun span(start: Stamp, end: Stamp): Span = if (start.allDay)
        Span(ChronoUnit.DAYS.between(start.date, end.date))
    else Span(0, Duration.between(start.time.toInstant(), end.time.toInstant()))

    private fun Event.length(start: Stamp) =
        get("DTEND")?.time(start.time.zone)?.let { span(start, it) } ?: get("DURATION")?.value?.let { parseDuration(it) }

    private fun unescape(s: String) = s.replace("\\n", " ").replace("\\N", " ")
        .replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\").trim()

    private fun readEvents(text: String): List<Event> {
        // Unfold continuation lines
        val lines = ArrayList<String>()
        for (raw in text.split("\r\n", "\n")) {
            if ((raw.startsWith(" ") || raw.startsWith("\t")) && lines.isNotEmpty()) {
                lines[lines.size - 1] = lines.last() + raw.substring(1)
            } else lines.add(raw)
        }
        val events = ArrayList<Event>()
        var event: Event? = null
        var depth = 0
        for (line in lines) {
            val colon = line.indexOf(':'); if (colon < 0) continue
            val head = line.substring(0, colon); val value = line.substring(colon + 1)
            when {
                head.equals("BEGIN", true) -> {
                    if (event != null) depth++ else if (value.equals("VEVENT", true)) { event = Event(); depth = 1 }
                }
                head.equals("END", true) && event != null -> {
                    depth--
                    if (depth == 0) {
                        if (value.equals("VEVENT", true)) events.add(event)
                        event = null
                    }
                }
                depth == 1 && event != null -> {
                    val parts = head.split(';')
                    val params = parts.drop(1).mapNotNull {
                        val eq = it.indexOf('='); if (eq < 0) null else it.substring(0, eq).uppercase() to it.substring(eq + 1)
                    }.toMap()
                    event.props.getOrPut(parts[0].uppercase()) { ArrayList() }.add(Property(value, params))
                }
            }
        }
        return events
    }

    private enum class Frequency { DAILY, WEEKLY, MONTHLY, YEARLY }
    private data class Weekday(val day: DayOfWeek, val ordinal: Int = 0)
    private data class Rule(
        val frequency: Frequency, val interval: Int, val count: Int?, val until: Stamp?,
        val days: List<Weekday>, val monthDays: Set<Int>, val months: Set<Int>, val weekStart: DayOfWeek,
    )

    private val weekdays = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
    private val weekdayPattern = Regex("""([+-]?\d{1,2})?([A-Z]{2})""")
    private val ruleKeys = setOf("FREQ", "INTERVAL", "COUNT", "UNTIL", "BYDAY", "BYMONTHDAY", "BYMONTH", "WKST")
    private fun weekday(s: String) = DayOfWeek.of(weekdays.indexOf(s) + 1)

    private fun parseRule(value: String, zone: ZoneId): Rule? = runCatching {
        val parts = value.trim().uppercase().split(';').associate {
            val pair = it.split('=', limit = 2)
            pair[0] to pair[1]
        }
        require(parts.keys.all { it in ruleKeys })
        val freq = Frequency.valueOf(parts.getValue("FREQ"))
        val interval = parts["INTERVAL"]?.toInt() ?: 1
        val count = parts["COUNT"]?.toInt()
        val until = parts["UNTIL"]?.let { requireNotNull(parseTime(it, emptyMap(), zone)) }
        require(interval > 0 && (count == null || count > 0) && (count == null || until == null))
        val days = parts["BYDAY"]?.split(',')?.map {
            val m = requireNotNull(weekdayPattern.matchEntire(it))
            val ordinal = m.groupValues[1].toIntOrNull()
            if (ordinal != null) require(ordinal in -53..53 && ordinal != 0 && (freq == Frequency.MONTHLY || freq == Frequency.YEARLY))
            Weekday(weekday(m.groupValues[2]), ordinal ?: 0)
        }.orEmpty()
        val monthDays = parts["BYMONTHDAY"]?.split(',')?.map { it.toInt().also { n -> require(n in -31..31 && n != 0) } }.orEmpty().toSet()
        val months = parts["BYMONTH"]?.split(',')?.map { it.toInt().also { n -> require(n in 1..12) } }.orEmpty().toSet()
        Rule(freq, interval, count, until, days, monthDays, months, parts["WKST"]?.let { weekday(it) } ?: DayOfWeek.MONDAY)
    }.getOrNull()

    private fun startOfWeek(date: LocalDate, first: DayOfWeek) = date.minusDays(((date.dayOfWeek.value - first.value + 7) % 7).toLong())

    private fun Rule.matches(date: LocalDate, first: LocalDate): Boolean {
        val steps = when (frequency) {
            Frequency.DAILY -> ChronoUnit.DAYS.between(first, date)
            Frequency.WEEKLY -> ChronoUnit.WEEKS.between(startOfWeek(first, weekStart), startOfWeek(date, weekStart))
            Frequency.MONTHLY -> ChronoUnit.MONTHS.between(first.withDayOfMonth(1), date.withDayOfMonth(1))
            Frequency.YEARLY -> (date.year - first.year).toLong()
        }
        if (steps % interval != 0L || (months.isNotEmpty() && date.monthValue !in months)) return false
        val day = date.dayOfMonth
        if (monthDays.isNotEmpty() && day !in monthDays && (day - date.lengthOfMonth() - 1) !in monthDays) return false
        if (days.isNotEmpty()) {
            val wholeYear = frequency == Frequency.YEARLY && months.isEmpty()
            val index = if (wholeYear) date.dayOfYear else day
            val length = if (wholeYear) date.lengthOfYear() else date.lengthOfMonth()
            return days.any {
                it.day == date.dayOfWeek && (it.ordinal == 0 || it.ordinal == (index - 1) / 7 + 1 ||
                    it.ordinal == -((length - index) / 7 + 1))
            }
        }
        return when (frequency) {
            Frequency.DAILY -> true
            Frequency.WEEKLY -> date.dayOfWeek == first.dayOfWeek
            Frequency.MONTHLY -> monthDays.isNotEmpty() || day == first.dayOfMonth
            Frequency.YEARLY -> monthDays.isNotEmpty() || (day == first.dayOfMonth && (months.isNotEmpty() || date.month == first.month))
        }
    }

    fun parse(text: String, now: Long = System.currentTimeMillis()): List<GEntry> {
        val events = readEvents(text)
        val overrides = events.filter { it["RECURRENCE-ID"] != null && it.uid != null }.groupBy { it.uid }
        val handled = HashSet<Event>()
        val out = ArrayList<GEntry>()
        val horizon = Instant.ofEpochMilli(now).plus(90, ChronoUnit.DAYS)
        var checks = 400_000

        fun add(e: Event, start: Stamp, length: Span, base: Event = e) {
            if (e.cancelled) return
            val end = length.end(start) ?: return
            if (end > now) out += GEntry(unescape(e["SUMMARY"]?.value ?: base["SUMMARY"]?.value ?: "Shift"),
                start.millis, end, start.allDay, unescape(e["LOCATION"]?.value ?: base["LOCATION"]?.value ?: ""))
        }

        for (e in events) {
            if (e["RECURRENCE-ID"] != null) continue
            val start = e["DTSTART"]?.time() ?: continue
            val zone = start.time.zone
            val replacements = overrides[e.uid].orEmpty().mapNotNull { change ->
                change["RECURRENCE-ID"]?.time(zone)?.let { it.key to change }
            }.sortedBy { it.second["SEQUENCE"]?.value?.toIntOrNull() ?: 0 }
            handled.addAll(replacements.map { it.second })
            if (e.cancelled) continue
            val length = e.length(start) ?: defaultLength(start)
            val changes = replacements.toMap()
            val skip = e.props["EXDATE"].orEmpty().flatMap { p -> p.value.split(',').mapNotNull { p.time(zone, it)?.key } }.toHashSet()
            val rule = e["RRULE"]?.let { parseRule(it.value, zone) }
            val recurring = rule != null || e["RDATE"] != null || changes.isNotEmpty()
            val dates = LinkedHashMap<Long, Pair<Stamp, Span>>()
            fun include(stamp: Stamp, duration: Span = length) {
                if (stamp.key !in skip && stamp.key !in changes && (!recurring || !stamp.time.toInstant().isAfter(horizon)))
                    dates[stamp.key] = stamp to duration
            }

            include(start)
            if (rule != null && rule.count != 1) {
                val first = start.date
                val until = rule.until
                val last = horizon.atZone(zone).toLocalDate()
                val limit = if (until == null) last else minOf(last, if (until.allDay) until.date else until.time.withZoneSameInstant(zone).toLocalDate())
                // Without COUNT, skip old dates unless an occurrence could still be running.
                val lookback = length.days.coerceIn(0, 146_097) + (length.clock.seconds / 86_400).coerceIn(0, 146_097) + 2
                var date = if (rule.count != null) first.plusDays(1)
                    else maxOf(first.plusDays(1), Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(lookback))
                var count = 1
                var remaining = 146_097
                while (date <= limit && remaining > 0 && checks > 0) {
                    remaining--; checks--
                    if (rule.matches(date, first)) {
                        val local = date.atTime(start.time.toLocalTime())
                        if (start.allDay || zone.rules.getValidOffsets(local).isNotEmpty()) {
                            val stamp = Stamp(if (start.allDay) date.atStartOfDay(zone) else local.atZone(zone), start.allDay)
                            if (until != null && !until.allDay && stamp.time.isAfter(until.time)) break
                            if ((length.end(stamp) ?: Long.MIN_VALUE) > now) include(stamp)
                            if (++count == rule.count) break
                        }
                    }
                    date = date.plusDays(1)
                }
            }
            for (p in e.props["RDATE"].orEmpty()) for (v in p.value.split(',')) {
                val stamp = p.time(zone, v.substringBefore('/')) ?: continue
                val end = v.substringAfter('/', "")
                val duration = parseDuration(end) ?: p.time(zone, end)?.let { span(stamp, it) } ?: length
                include(stamp, duration)
            }
            for ((stamp, duration) in dates.values) add(e, stamp, duration)
            for (change in changes.values) {
                val moved = change["DTSTART"]?.time(zone) ?: change["RECURRENCE-ID"]?.time(zone) ?: continue
                if (!moved.time.toInstant().isAfter(horizon)) add(change, moved, change.length(moved) ?: length, e)
            }
        }
        for (e in events) if (e["RECURRENCE-ID"] != null && e !in handled) {
            val start = e["DTSTART"]?.time() ?: continue
            add(e, start, e.length(start) ?: defaultLength(start))
        }
        return out.sortedBy { it.start }.take(12)
    }

    private fun defaultLength(start: Stamp) = if (start.allDay) Span(1) else Span(0, Duration.ofHours(1))
}
