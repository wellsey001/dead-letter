package com.wellsey.deadletter.mail

import java.nio.charset.Charset
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Base64

/** A trip booking found in an email, ready to send to Where Next?. */
data class Booking(
    val kind: String,
    val name: String,
    val place: String,
    val date: LocalDate,
    val time: LocalTime?,
    val ref: String,
    val notes: String,
    val subject: String,
)

/**
 * Reads bookings from emails. Airlines, hotels, rail and ticket sites put the details in the email in a standard,
 * machine-readable form (schema.org, the same thing Gmail uses for its trip cards). Only that is read: nothing is guessed
 * from the wording. No Android in here, so it's tested on its own.
 */
object Bookings {
    fun read(raw: String): List<Booking> {
        val subject = Headers.decode(Headers.parse(raw.substringBefore("\r\n\r\n").substringBefore("\n\n"))["subject"]?.firstOrNull().orEmpty())
        val found = ArrayList<Booking>()
        for (html in Mime.htmlParts(raw)) for (block in SCRIPT.findAll(html)) {
            val data = runCatching { Json.parse(unescapeHtml(block.groupValues[1]).trim()) }.getOrNull() ?: continue
            for (o in objects(data)) found += from(o, subject)
        }
        return found.distinctBy { listOf(it.kind, it.name, it.date, it.time, it.ref) }
    }

    private val SCRIPT = Regex("(?is)<script[^>]*type\\s*=\\s*[\"']?application/ld\\+json[\"']?[^>]*>(.*?)</script>")

    private fun unescapeHtml(s: String) = if (s.trimStart().startsWith("{") || s.trimStart().startsWith("[")) s
        else s.replace("&quot;", "\"").replace("&#34;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** Every object, through arrays and @graph. */
    private fun objects(v: Any?): List<Map<String, Any?>> = when (v) {
        is List<*> -> v.flatMap(::objects)
        is Map<*, *> -> {
            @Suppress("UNCHECKED_CAST") val m = v as Map<String, Any?>
            if (m["@graph"] != null) objects(m["@graph"]) else listOf(m)
        }
        else -> emptyList()
    }

    private fun type(o: Map<String, Any?>?): String {
        val t = o?.get("@type")
        return ((t as? List<*>)?.firstOrNull() ?: t)?.toString()?.substringAfterLast('/').orEmpty()
    }

    @Suppress("UNCHECKED_CAST")
    private fun obj(o: Map<String, Any?>?, k: String): Map<String, Any?>? = when (val v = o?.get(k)) {
        is Map<*, *> -> v as Map<String, Any?>
        is List<*> -> v.firstOrNull() as? Map<String, Any?>
        else -> null
    }

    private fun str(o: Map<String, Any?>?, k: String): String = when (val v = o?.get(k)) {
        is String -> v.trim()
        is Number -> v.toString().removeSuffix(".0")
        is Map<*, *> -> (v["name"] as? String)?.trim().orEmpty()
        else -> ""
    }

    private fun address(o: Map<String, Any?>?): String {
        val a = o?.get("address") ?: return ""
        if (a is String) return a.trim()
        @Suppress("UNCHECKED_CAST") val m = (a as? Map<String, Any?>) ?: return ""
        return listOf("streetAddress", "addressLocality", "postalCode", "addressCountry").map { str(m, it) }.filter { it.isNotEmpty() }.joinToString(", ")
    }

    /** "2027-01-05T09:30:00+01:00" → the local date and time as written, which is local to where it happens. */
    private fun at(s: String): Pair<LocalDate, LocalTime?>? {
        val m = Regex("(\\d{4}-\\d{2}-\\d{2})(?:[T ](\\d{2}):(\\d{2}))?").find(s) ?: return null
        val d = runCatching { LocalDate.parse(m.groupValues[1]) }.getOrNull() ?: return null
        val t = if (m.groupValues[2].isEmpty()) null else runCatching { LocalTime.of(m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        return d to t
    }

    private fun clock(t: LocalTime?) = t?.let { "%02d:%02d".format(it.hour, it.minute) }

    private fun station(o: Map<String, Any?>?): String {
        val name = str(o, "name")
        val code = str(o, "iataCode")
        return if (code.isNotEmpty() && name.isNotEmpty() && !name.contains(code)) "$name ($code)" else name.ifEmpty { code }
    }

    private fun from(o: Map<String, Any?>, subject: String): List<Booking> {
        val ty = type(o)
        val ref = str(o, "reservationNumber").ifEmpty { str(o, "confirmationNumber") }
        val what = obj(o, "reservationFor")
        fun b(kind: String, name: String, place: String, when_: String, notes: String = "") =
            at(when_)?.let { (d, t) -> Booking(kind, name, place, d, t, ref, notes, subject) }
        return when (ty) {
            "FlightReservation" -> {
                val f = what
                val airline = obj(f, "airline")
                val number = (str(airline, "iataCode") + str(f, "flightNumber")).ifEmpty { str(f, "flightNumber") }
                val to = obj(f, "arrivalAirport")
                val arrive = at(str(f, "arrivalTime"))
                listOfNotNull(b("Flight", "Flight ${number.ifEmpty { "" }}".trim() + (station(to).takeIf { it.isNotEmpty() }?.let { " to $it" } ?: ""),
                    station(obj(f, "departureAirport")), str(f, "departureTime"),
                    arrive?.second?.let { "Lands at ${clock(it)}" + if (arrive.first != at(str(f, "departureTime"))?.first) " on ${arrive.first}" else "" }.orEmpty()))
            }
            "TrainReservation", "BusReservation" -> {
                val train = ty == "TrainReservation"
                val from = obj(what, if (train) "departureStation" else "departureBusStop")
                val to = obj(what, if (train) "arrivalStation" else "arrivalBusStop")
                val arrive = at(str(what, "arrivalTime"))
                listOfNotNull(b(if (train) "Train" else "Coach", (if (train) "Train" else "Coach") + (str(to, "name").takeIf { it.isNotEmpty() }?.let { " to $it" } ?: ""),
                    listOf(str(from, "name"), address(from)).filter { it.isNotEmpty() }.joinToString(", "), str(what, "departureTime"),
                    arrive?.second?.let { "Arrives ${clock(it)}" }.orEmpty()))
            }
            "LodgingReservation" -> {
                val name = str(what, "name").ifEmpty { "your stay" }
                val place = address(what)
                val inAt = str(o, "checkinTime").ifEmpty { str(o, "checkinDate") }
                val outAt = str(o, "checkoutTime").ifEmpty { str(o, "checkoutDate") }
                listOfNotNull(b("Hotel", "Check in: $name", place, inAt, at(outAt)?.let { "Check out ${it.first}" + (it.second?.let { t -> " by ${clock(t)}" } ?: "") }.orEmpty()),
                    b("Hotel", "Check out: $name", place, outAt))
            }
            "EventReservation" -> {
                val loc = obj(what, "location")
                listOfNotNull(b("Event", str(what, "name").ifEmpty { "Event" }, listOf(str(loc, "name"), address(loc)).filter { it.isNotEmpty() }.joinToString(", "),
                    str(what, "startDate")))
            }
            "FoodEstablishmentReservation" -> {
                val size = str(o, "partySize")
                listOfNotNull(b("Restaurant", "Table at ${str(what, "name").ifEmpty { "restaurant" }}", address(what), str(o, "startTime"),
                    if (size.isNotEmpty()) "Table for $size" else ""))
            }
            "RentalCarReservation" -> {
                val loc = obj(o, "pickupLocation")
                listOfNotNull(b("Car hire", "Pick up hire car" + (str(obj(what, "rentalCompany"), "name").takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""),
                    listOf(str(loc, "name"), address(loc)).filter { it.isNotEmpty() }.joinToString(", "), str(o, "pickupTime")))
            }
            else -> emptyList()
        }
    }
}

/** Just enough MIME to find an email's HTML. */
object Mime {
    fun htmlParts(raw: String): List<String> {
        val out = ArrayList<String>()
        part(raw, out, 0)
        return out
    }

    private fun part(raw: String, out: MutableList<String>, depth: Int) {
        if (depth > 6) return
        val split = Regex("\\r?\\n\\r?\\n").find(raw) ?: return
        val head = Headers.parse(raw.substring(0, split.range.first))
        val body = raw.substring(split.range.last + 1)
        val type = head["content-type"]?.firstOrNull().orEmpty()
        val lower = type.lowercase()
        if (lower.startsWith("multipart/")) {
            val boundary = Regex("(?i)boundary\\s*=\\s*\"?([^\";]+)\"?").find(type)?.groupValues?.get(1)?.trim() ?: return
            for (p in body.split("--$boundary").drop(1)) {
                if (p.startsWith("--")) break
                part(p.trimStart('\r', '\n'), out, depth + 1)
            }
        } else if (lower.startsWith("text/html")) {
            val charset = Regex("(?i)charset\\s*=\\s*\"?([^\";\\s]+)").find(type)?.groupValues?.get(1)
            out += decode(body, head["content-transfer-encoding"]?.firstOrNull().orEmpty().trim().lowercase(), charset)
        }
    }

    fun decode(body: String, encoding: String, charset: String?): String {
        val cs = runCatching { Charset.forName(charset ?: "UTF-8") }.getOrDefault(Charsets.UTF_8)
        return when (encoding) {
            "base64" -> {
                val clean = body.filter { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }
                runCatching { String(Base64.getDecoder().decode(clean.substring(0, clean.length / 4 * 4)), cs) }.getOrDefault("")
            }
            "quoted-printable" -> {
                val bytes = java.io.ByteArrayOutputStream()
                val src = body.replace(Regex("=\\r?\\n"), "")
                var i = 0
                while (i < src.length) {
                    val hex = if (src[i] == '=' && i + 3 <= src.length) src.substring(i + 1, i + 3).toIntOrNull(16) else null
                    if (hex != null) { bytes.write(hex); i += 3; continue }
                    // The text arrived as UTF-8, so put any non-ASCII back the same way
                    bytes.write(src[i].toString().toByteArray(Charsets.UTF_8))
                    i++
                }
                String(bytes.toByteArray(), cs)
            }
            else -> body
        }
    }
}

/** A small JSON reader: objects become maps, arrays lists, numbers doubles. */
object Json {
    fun parse(s: String): Any? = Reader(s).value()

    private class Reader(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            if (i >= s.length) throw IllegalArgumentException("end")
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> { val st = i; while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++; s.substring(st, i).toDouble() }
            }
        }
        fun obj(): Map<String, Any?> {
            expect('{')
            val m = LinkedHashMap<String, Any?>()
            ws()
            if (s[i] == '}') { i++; return m }
            while (true) {
                ws(); val k = string(); ws(); expect(':'); m[k] = value(); ws()
                if (s[i] == ',') i++ else { expect('}'); return m }
            }
        }
        fun arr(): List<Any?> {
            expect('[')
            val l = ArrayList<Any?>()
            ws()
            if (s[i] == ']') { i++; return l }
            while (true) {
                l += value(); ws()
                if (s[i] == ',') i++ else { expect(']'); return l }
            }
        }
        fun expect(c: Char) { if (i >= s.length || s[i] != c) throw IllegalArgumentException("expected $c at $i"); i++ }
        fun string(): String {
            expect('"')
            val b = StringBuilder()
            while (true) {
                val c = s[i++]
                when (c) {
                    '"' -> return b.toString()
                    '\\' -> { val e = s[i++]; when (e) {
                        'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r'); 'b' -> b.append('\b'); 'f' -> b.append('\u000c')
                        'u' -> { b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                        else -> b.append(e) } }
                    else -> b.append(c)
                }
            }
        }
    }
}

/** Only bookings from [from] on, soonest first. */
fun List<Booking>.upcoming(from: LocalDate) = filter { !it.date.isBefore(from) }.sortedBy { LocalDateTime.of(it.date, it.time ?: LocalTime.MIDNIGHT) }
