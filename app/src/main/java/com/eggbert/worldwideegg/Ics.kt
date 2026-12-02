package com.eggbert.worldwideegg

import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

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

    private val dt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val d = DateTimeFormatter.ofPattern("yyyyMMdd")

    private fun parseTime(value: String, params: Map<String, String>): Pair<Long, Boolean>? = try {
        val v = value.trim()
        if (params["VALUE"] == "DATE" || (v.length == 8 && !v.contains('T'))) {
            LocalDate.parse(v, d).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() to true
        } else if (v.endsWith("Z")) {
            LocalDateTime.parse(v.dropLast(1), dt).toInstant(ZoneOffset.UTC).toEpochMilli() to false
        } else {
            val zone = params["TZID"]?.let { runCatching { ZoneId.of(it.trim('"')) }.getOrNull() }
                ?: ZoneId.systemDefault()
            LocalDateTime.parse(v.take(15), dt).atZone(zone).toInstant().toEpochMilli() to false
        }
    } catch (e: Exception) { null }

    private fun unescape(s: String) = s.replace("\\n", " ").replace("\\N", " ")
        .replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\").trim()

    fun parse(text: String, now: Long = System.currentTimeMillis()): List<GEntry> {
        // Unfold continuation lines
        val lines = ArrayList<String>()
        for (raw in text.split("\r\n", "\n")) {
            if ((raw.startsWith(" ") || raw.startsWith("\t")) && lines.isNotEmpty()) {
                lines[lines.size - 1] = lines.last() + raw.substring(1)
            } else lines.add(raw)
        }
        val out = ArrayList<GEntry>()
        var inEvent = false
        var props = HashMap<String, Pair<String, Map<String, String>>>()
        for (line in lines) {
            when {
                line == "BEGIN:VEVENT" -> { inEvent = true; props = HashMap() }
                line == "END:VEVENT" -> {
                    inEvent = false
                    toEntry(props)?.let { if (it.end > now) out.add(it) }
                }
                inEvent -> {
                    val colon = line.indexOf(':'); if (colon < 0) continue
                    val head = line.substring(0, colon); val value = line.substring(colon + 1)
                    val parts = head.split(';')
                    val name = parts[0].uppercase()
                    val params = parts.drop(1).mapNotNull {
                        val eq = it.indexOf('='); if (eq < 0) null else it.substring(0, eq).uppercase() to it.substring(eq + 1)
                    }.toMap()
                    if (name !in props) props[name] = value to params
                }
            }
        }
        return out.sortedBy { it.start }.take(12)
    }

    private fun toEntry(p: Map<String, Pair<String, Map<String, String>>>): GEntry? {
        if (p["STATUS"]?.first?.trim()?.uppercase() == "CANCELLED") return null
        val (start, allDay) = p["DTSTART"]?.let { parseTime(it.first, it.second) } ?: return null
        val end = p["DTEND"]?.let { parseTime(it.first, it.second)?.first }
            ?: if (allDay) start + 86_400_000L else start + 3_600_000L
        return GEntry(
            title = unescape(p["SUMMARY"]?.first ?: "Shift"),
            start = start, end = end, allDay = allDay,
            place = unescape(p["LOCATION"]?.first ?: ""),
        )
    }
}
