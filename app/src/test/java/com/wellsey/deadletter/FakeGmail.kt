package com.wellsey.deadletter

import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class Msg(val uid: Long, val headers: String, val flags: String = "", val labels: String = "\"\\\\Inbox\"", val date: String = "01-Dec-2026 09:00:00 +0000", var folder: String = "all")

/** A tiny pretend Gmail, speaking just the bits of IMAP the app uses. */
class FakeGmail(val messages: List<Msg>, val validity: Long = 7, val promotions: Set<Long> = emptySet()) : AutoCloseable {
    private val server = ServerSocket(0)
    val log = ArrayList<String>()

    init {
        thread(isDaemon = true) { runCatching { server.accept().use(::serve) } }
    }

    fun connect() = Socket("127.0.0.1", server.localPort).apply { soTimeout = 5000 }

    private fun serve(s: Socket) {
        val input = s.getInputStream().bufferedReader()
        val out = s.getOutputStream()
        fun say(line: String) { out.write((line + "\r\n").toByteArray()); out.flush() }
        say("* OK Gimap ready")
        while (true) {
            val line = input.readLine() ?: return
            log += line
            val (tag, cmd) = line.split(" ", limit = 2)
            when {
                cmd.startsWith("LOGIN") && "wrong" in cmd -> { say("$tag NO [AUTHENTICATIONFAILED] Invalid credentials (Failure)"); continue }
                cmd.startsWith("LIST") -> {
                    say("* LIST (\\HasNoChildren) \"/\" \"INBOX\"")
                    say("* LIST (\\All \\HasNoChildren) \"/\" \"[Google Mail]/All Mail\"")
                    say("* LIST (\\HasNoChildren \\Trash) \"/\" \"[Google Mail]/Bin\"")
                    say("* LIST (\\HasNoChildren \\Junk) \"/\" [Google Mail]/Spam".replace("[Google Mail]/Spam", "\"[Google Mail]/Spam\""))
                }
                cmd.startsWith("SELECT") -> {
                    say("* FLAGS (\\Answered \\Flagged)"); say("* ${messages.size} EXISTS")
                    say("* OK [UIDVALIDITY $validity] UIDs valid.")
                }
                cmd.startsWith("UID SEARCH") -> say("* SEARCH" + messages.filter { it.folder == "all" && ("category:promotions" !in cmd || it.uid in promotions) }.joinToString("") { " ${it.uid}" })
                cmd.startsWith("UID FETCH") -> for (m in wanted(cmd.split(" ")[2])) {
                    val fields = Regex("BODY\\.PEEK(\\[.*])").find(cmd)?.groupValues?.get(1)
                    val names = fields?.substringAfter("(")?.substringBefore(")")?.lowercase()?.split(" ").orEmpty()
                    val keep = m.headers.split(Regex("\r\n(?![ \t])")).filter { it.substringBefore(":").lowercase() in names }.joinToString("") { "$it\r\n" } + "\r\n"
                    val body = if (fields == null) "" else " BODY$fields {${keep.toByteArray().size}}\r\n$keep"
                    say("* ${m.uid} FETCH (X-GM-LABELS (${m.labels}) UID ${m.uid} RFC822.SIZE 1000 INTERNALDATE \"${m.date}\" FLAGS (${m.flags})$body)")
                }
                cmd.startsWith("UID MOVE") -> {
                    val to = cmd.substringAfter("\"").removeSuffix("\"")
                    wanted(cmd.split(" ")[2]).forEach { it.folder = to; say("* ${it.uid} EXPUNGE") }
                }
            }
            say("$tag OK done (Success)")
        }
    }

    private fun wanted(set: String): List<Msg> {
        val ranges = set.split(",").map { r -> r.substringBefore(":").toLong()..r.substringAfter(":").toLong() }
        return messages.filter { m -> m.folder == "all" && ranges.any { m.uid in it } }
    }

    override fun close() = server.close()
}
