package com.wellsey.deadletter

import android.util.AtomicFile
import com.wellsey.deadletter.mail.Route
import com.wellsey.deadletter.mail.Scan
import com.wellsey.deadletter.mail.Sender
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class Kind { KEPT, LEFT, FINISH, BLOCKED, SPAM }

/** What you decided about a sender, and when. */
data class Decision(val kind: Kind, val at: Long)

/** The last scan and your decisions, kept in the app's private storage. */
class Saved(dir: File) {
    private val scanFile = AtomicFile(File(dir, "scan.json"))
    private val decisionFile = AtomicFile(File(dir, "decisions.json"))

    fun scan(): Scan? = read(scanFile) { o ->
        Scan(o.getLong("validity"), o.getJSONArray("senders").objects().map { s ->
            Sender(
                s.getString("email"), s.getString("name"),
                s.getJSONArray("uids").let { a -> List(a.length()) { a.getLong(it) } },
                s.getInt("unread"), s.getLong("bytes"), s.getLong("first"), s.getLong("last"),
                s.getJSONArray("subjects").let { a -> List(a.length()) { a.getString(it) } },
                when (s.optString("way")) {
                    "click" -> Route.OneClick(s.getString("to"))
                    "mail" -> Route.Mail(s.getString("to"), s.getString("subject"), s.getString("body"))
                    "page" -> Route.Page(s.getString("to"))
                    else -> null
                },
                s.getBoolean("dodgy"),
            )
        })
    }

    fun save(scan: Scan) = write(scanFile, JSONObject().put("validity", scan.uidValidity).put("senders", JSONArray(scan.senders.map { s ->
        JSONObject().put("email", s.email).put("name", s.name).put("uids", JSONArray(s.uids)).put("unread", s.unread)
            .put("bytes", s.bytes).put("first", s.first).put("last", s.last).put("subjects", JSONArray(s.subjects)).put("dodgy", s.dodgy)
            .apply {
                when (val r = s.route) {
                    is Route.OneClick -> put("way", "click").put("to", r.url)
                    is Route.Mail -> put("way", "mail").put("to", r.to).put("subject", r.subject).put("body", r.body)
                    is Route.Page -> put("way", "page").put("to", r.url)
                    null -> Unit
                }
            }
    })))

    fun decisions(): Map<String, Decision> = read(decisionFile) { o ->
        o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { Decision(Kind.valueOf(it.getString("kind")), it.getLong("at")) } }
    }.orEmpty()

    fun save(decisions: Map<String, Decision>) = write(decisionFile, JSONObject().apply {
        decisions.forEach { (k, d) -> put(k, JSONObject().put("kind", d.kind.name).put("at", d.at)) }
    })

    fun clear() { scanFile.delete(); decisionFile.delete() }

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

    private fun <T> read(file: AtomicFile, parse: (JSONObject) -> T): T? =
        runCatching { parse(JSONObject(String(file.readFully()))) }.getOrNull()

    private fun write(file: AtomicFile, data: JSONObject) {
        val out = file.startWrite()
        try {
            out.write(data.toString().toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
}
