package com.wellsey.deadletter.mail

import java.io.Closeable
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Everyone who sends you newsletters or promotions, with the messages they've sent. */
data class Sender(
    val email: String,
    val name: String,
    val uids: List<Long>,
    val unread: Int,
    val bytes: Long,
    val first: Long,
    val last: Long,
    val subjects: List<String>,
    val route: Route?,
    val dodgy: Boolean,
) {
    val neverOpened get() = uids.size >= 3 && unread == uids.size
    val perMonth: Double get() = uids.size / ((last - first) / (30.4 * 86_400_000.0)).coerceAtLeast(1.0)
}

data class Scan(val uidValidity: Long, val senders: List<Sender>)

enum class Which { ALL, OLDER_THAN_MONTH, UNREAD }

class OutOfDate : IOException("Gmail has renumbered your mail since the last scan. Scan again first.")

/** The jobs the app does in Gmail. [beat] is called between steps and may throw to stop early. */
class Mailbox(private val imap: Imap, private val beat: () -> Unit = {}) : Closeable by imap {
    private val folders = imap.folders()
    private fun folder(use: String) = folders[use] ?: throw IOException(
        "Can't see Gmail's ${use.drop(1)} folder. In Gmail's settings on the web, under Labels, make sure “Show in IMAP” is ticked for it.",
    )

    private val all = folder("\\all")

    private class Tally(var name: String) {
        val uids = ArrayList<Long>()
        val recent = ArrayList<Pair<Long, String>>()
        var unread = 0
        var bytes = 0L
        var first = Long.MAX_VALUE
        var last = 0L
        var newest = 0L
    }

    /** Reads the headers (never the contents) of everything received in [range], e.g. "newer_than:1y". */
    fun scan(range: String, progress: (Int, Int) -> Unit): Scan {
        val validity = imap.select(all)
        val uids = imap.search("$range -in:sent -in:drafts -in:chats".trim()).sortedDescending()
        val promotions = imap.search("$range category:promotions".trim()).toHashSet()
        val tallies = LinkedHashMap<String, Tally>()
        progress(0, uids.size)
        var done = 0
        for (batch in uids.chunked(500)) {
            beat()
            imap.fetch(batch, "UID FLAGS INTERNALDATE RFC822.SIZE BODY.PEEK[HEADER.FIELDS (FROM SUBJECT LIST-UNSUBSCRIBE)]") { uid, m ->
                val h = Headers.parse(m["BODY"] as? String ?: "")
                if ("list-unsubscribe" !in h && uid !in promotions) return@fetch
                val (name, email) = Headers.from(h["from"]?.firstOrNull() ?: "") ?: return@fetch
                val date = date(m["INTERNALDATE"])
                val t = tallies.getOrPut(email) { Tally(name) }
                t.uids += uid
                if (!flag(m, "\\Seen")) t.unread++
                t.bytes += (m["RFC822.SIZE"] as? String)?.toLongOrNull() ?: 0
                t.first = minOf(t.first, date)
                if (date >= t.last) { t.last = date; t.newest = uid; t.name = name }
                t.recent += date to Headers.decode(h["subject"]?.firstOrNull().orEmpty()).ifBlank { "(no subject)" }
                if (t.recent.size > 40) { t.recent.sortByDescending { it.first }; t.recent.subList(5, t.recent.size).clear() }
            }
            done += batch.size
            progress(done, uids.size)
        }

        // The newest email from each sender has the link that works, and Gmail's verdict on whether they're who they say
        val ways = HashMap<Long, Pair<Route?, Boolean>>()
        for (batch in tallies.values.map { it.newest }.chunked(200)) {
            beat()
            imap.fetch(batch, "UID BODY.PEEK[HEADER.FIELDS (LIST-UNSUBSCRIBE LIST-UNSUBSCRIBE-POST AUTHENTICATION-RESULTS)]") { uid, m ->
                val h = Headers.parse(m["BODY"] as? String ?: "")
                val id = Identity.from(h["authentication-results"])
                ways[uid] = Unsubscribe.route(h["list-unsubscribe"]?.firstOrNull(), h["list-unsubscribe-post"]?.firstOrNull(), id.signed) to id.dodgy
            }
        }
        return Scan(validity, tallies.map { (email, t) ->
            Sender(
                email, t.name, t.uids, t.unread, t.bytes, t.first, t.last,
                t.recent.sortedByDescending { it.first }.take(5).map { it.second },
                ways[t.newest]?.first, ways[t.newest]?.second ?: false,
            )
        })
    }

    /**
     * Moves messages to Gmail's bin, where they stay for 30 days. Looks at each message again first, so one you've
     * starred or labelled since the scan is still safe. [moved] is told after each batch, in case a later one fails.
     */
    fun bin(uids: List<Long>, uidValidity: Long, which: Which, keepSaved: Boolean, now: Long, moved: (List<Long>) -> Unit) =
        moveTo("\\trash", uids, uidValidity, which, keepSaved, now, moved)

    /** Moves messages to Gmail's spam folder, same as marking them as spam. */
    fun spam(uids: List<Long>, uidValidity: Long, now: Long, moved: (List<Long>) -> Unit) =
        moveTo("\\junk", uids, uidValidity, Which.ALL, true, now, moved)

    private fun moveTo(use: String, uids: List<Long>, uidValidity: Long, which: Which, keepSaved: Boolean, now: Long, moved: (List<Long>) -> Unit) {
        val target = folder(use)
        if (imap.select(all) != uidValidity) throw OutOfDate()
        for (batch in uids.chunked(500)) {
            beat()
            val go = ArrayList<Long>()
            imap.fetch(batch, "UID FLAGS X-GM-LABELS INTERNALDATE") { uid, m ->
                val fits = when (which) {
                    Which.ALL -> true
                    Which.OLDER_THAN_MONTH -> date(m["INTERNALDATE"]) < now - 30 * 86_400_000L
                    Which.UNREAD -> !flag(m, "\\Seen")
                }
                if (fits && !(keepSaved && saved(m))) go += uid
            }
            imap.move(go, target)
            moved(go)
        }
    }

    /** Bins anything a blocked sender has sent since they were blocked. Returns how many. */
    fun sweep(blocked: Map<String, Long>): Int {
        imap.select(all)
        val trash = folder("\\trash")
        var total = 0
        for ((email, since) in blocked) {
            if (!Headers.isAddress(email)) continue
            beat()
            val go = ArrayList<Long>()
            for (batch in imap.search("from:\"$email\" newer_than:30d").chunked(500)) {
                imap.fetch(batch, "UID FLAGS X-GM-LABELS INTERNALDATE BODY.PEEK[HEADER.FIELDS (FROM)]") { uid, m ->
                    // Gmail's search is loose, so check it's exactly them
                    val from = Headers.from(Headers.parse(m["BODY"] as? String ?: "")["from"]?.firstOrNull() ?: "")?.second
                    if (from == email && date(m["INTERNALDATE"]) >= since && !saved(m)) go += uid
                }
            }
            go.chunked(500).forEach { imap.move(it, trash) }
            total += go.size
        }
        return total
    }

    /**
     * Trip bookings in recent emails. Only emails whose subject looks like a booking are opened, the newest 80,
     * and only the machine-readable booking details in them are read.
     */
    fun bookings(progress: (Int, Int) -> Unit): List<Booking> {
        imap.select(all)
        val words = "booking OR reservation OR confirmation OR confirmed OR itinerary OR ticket OR tickets OR e-ticket OR flight OR hotel OR stay OR trip OR journey"
        val uids = imap.search("newer_than:1y -in:sent -in:drafts subject:($words)").sortedDescending().take(80)
        val found = ArrayList<Booking>()
        var done = 0
        progress(0, uids.size)
        for (batch in uids.chunked(10)) {
            beat()
            imap.fetch(batch, "UID BODY.PEEK[]<0.600000>") { _, m ->
                runCatching { found += Bookings.read(m["BODY"] as? String ?: "") }
            }
            done += batch.size
            progress(done, uids.size)
        }
        return found
    }

    private fun flag(m: Map<String, Any?>, name: String) = (m["FLAGS"] as? List<*>)?.any { (it as? String).equals(name, true) } == true

    /** Starred, or given a label of your own. Gmail's built-in labels start with a backslash. */
    private fun saved(m: Map<String, Any?>) = flag(m, "\\Flagged") ||
        (m["X-GM-LABELS"] as? List<*>).orEmpty().any { it is String && (!it.startsWith("\\") || it.equals("\\Starred", true)) }

    private fun date(v: Any?): Long =
        runCatching { OffsetDateTime.parse((v as String).trim(), DATE).toInstant() }.getOrDefault(Instant.EPOCH).toEpochMilli()

    companion object {
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d-MMM-yyyy HH:mm:ss Z", Locale.US)

        fun open(user: String, password: String, beat: () -> Unit = {}): Mailbox {
            val imap = Imap(secureSocket("imap.gmail.com", 993))
            try {
                imap.login(user, password)
                return Mailbox(imap, beat)
            } catch (e: Throwable) {
                imap.close()
                throw e
            }
        }
    }
}
