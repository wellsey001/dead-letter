package com.wellsey.deadletter.mail

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class LoginRefused(message: String) : IOException(message)

/** Opens an encrypted connection and makes sure the other end really is [host]. */
fun secureSocket(host: String, port: Int): Socket {
    val plain = Socket()
    try {
        plain.connect(InetSocketAddress(host, port), 20_000)
        plain.soTimeout = 90_000
        val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, host, port, true) as SSLSocket
        // Plain TLS sockets don't check the host name unless told to
        tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        tls.soTimeout = 90_000
        tls.startHandshake()
        return tls
    } catch (e: Throwable) {
        runCatching { plain.close() }
        throw e
    }
}

/** Just enough IMAP to talk to Gmail. */
class Imap(private val socket: Socket) : Closeable {
    private val input = BufferedInputStream(socket.getInputStream(), 64 * 1024)
    private val output = socket.getOutputStream()
    private var tag = 0

    init {
        readResponse() // the server's greeting
    }

    fun login(user: String, password: String) {
        val answer = run("LOGIN ${quote(user)} ${quote(password)}", {})
        if (answer.status != "OK") throw LoginRefused(answer.text)
    }

    /** Finds Gmail's special folders, whatever they're called in this account ("Bin", "Trash", "Papierkorb"…). */
    fun folders(): Map<String, String> {
        val found = HashMap<String, String>()
        command("LIST \"\" \"*\"") { r ->
            if (r.getOrNull(0) == "LIST") {
                val name = r.lastOrNull() as? String
                (r.getOrNull(1) as? List<*>)?.forEach { if (it is String && name != null) found[it.lowercase()] = name }
            }
        }
        return found
    }

    /** Opens a folder and returns its UIDVALIDITY: if that ever changes, remembered UIDs are meaningless. */
    fun select(folder: String): Long {
        var validity = 0L
        command("SELECT ${quote(folder)}") { r ->
            Regex("\\[UIDVALIDITY (\\d+)]").find(r.joinToString(" "))?.let { validity = it.groupValues[1].toLong() }
        }
        return validity
    }

    /** Searches with the same words you'd type into Gmail's search box. */
    fun search(gmailQuery: String): List<Long> {
        val uids = ArrayList<Long>()
        command("UID SEARCH X-GM-RAW ${quote(gmailQuery)}") { r ->
            if (r.getOrNull(0) == "SEARCH") r.drop(1).forEach { (it as? String)?.toLongOrNull()?.let(uids::add) }
        }
        return uids
    }

    /** Fetches [items] for each message. Each one arrives as a map such as FLAGS → list, UID → "12". */
    fun fetch(uids: List<Long>, items: String, each: (Long, Map<String, Any?>) -> Unit) {
        if (uids.isEmpty()) return
        command("UID FETCH ${uidSet(uids)} ($items)") { r ->
            if (r.getOrNull(1) != "FETCH") return@command
            val list = r.getOrNull(2) as? List<*> ?: return@command
            val map = HashMap<String, Any?>()
            for (i in 0 until list.size - 1 step 2) {
                map[(list[i] as? String ?: continue).uppercase().substringBefore('[')] = list[i + 1]
            }
            (map["UID"] as? String)?.toLongOrNull()?.let { each(it, map) }
        }
    }

    fun move(uids: List<Long>, folder: String) {
        if (uids.isNotEmpty()) command("UID MOVE ${uidSet(uids)} ${quote(folder)}") {}
    }

    override fun close() {
        runCatching { send("ZZ LOGOUT") }
        runCatching { socket.close() }
    }

    private class Answer(val status: String, val text: String)

    private fun command(line: String, untagged: (List<Any?>) -> Unit) {
        val answer = run(line, untagged)
        if (answer.status != "OK") throw IOException("Gmail said no: ${answer.text}")
    }

    private fun run(line: String, untagged: (List<Any?>) -> Unit): Answer {
        val id = "A${++tag}"
        send("$id $line")
        while (true) {
            val r = readResponse()
            when (r[0]) {
                id -> return Answer(r.getOrNull(1) as? String ?: "", r.getOrNull(2) as? String ?: "")
                "*" -> {
                    if (r.getOrNull(1) == "BYE") throw IOException("Gmail hung up: ${r.getOrNull(2)}")
                    untagged(r.drop(1))
                }
                "+" -> throw IOException("Gmail asked for something unexpected")
            }
        }
    }

    private fun send(line: String) {
        output.write((line + "\r\n").toByteArray(Charsets.UTF_8))
        output.flush()
    }

    // Reading: a response is words, "quoted strings", {12} counted blocks and (nested lists), up to the line's end

    private fun next(): Int = input.read().also { if (it < 0) throw EOFException("Lost the connection to Gmail") }

    private fun peek(): Int {
        input.mark(1)
        return next().also { input.reset() }
    }

    private fun readResponse(): List<Any?> {
        val first = token() ?: return listOf("")
        if (first == "+") return listOf(first, restOfLine())
        val second = token() ?: return listOf(first)
        if (second in STATUSES) return listOf(first, second, restOfLine())
        val all = arrayListOf(first, second)
        while (true) all.add(token() ?: return all)
    }

    private fun restOfLine(): String {
        val out = ByteArrayOutputStream()
        while (true) {
            val c = next()
            if (c == '\n'.code) return out.toString("UTF-8").trim()
            out.write(c)
        }
    }

    /** The next piece of the line, or null at its end. */
    private fun token(): Any? {
        while (peek() == ' '.code) next()
        when (peek().toChar()) {
            '\r' -> { next(); next(); return null }
            '\n' -> { next(); return null }
            '"' -> return quoted()
            '(' -> return list()
            '{' -> return literal()
        }
        val out = ByteArrayOutputStream()
        while (true) {
            val c = peek().toChar()
            if (c == ' ' || c == ')' || c == '(' || c == '\r' || c == '\n') break
            out.write(next())
            // BODY[HEADER.FIELDS (FROM SUBJECT)] is one word, spaces and all
            if (c == '[') while (true) {
                val inside = next()
                out.write(inside)
                if (inside == ']'.code) break
            }
        }
        if (out.size() == 0) next() // a stray bracket: step over it rather than loop for ever
        return out.toString("UTF-8")
    }

    private fun quoted(): String {
        next()
        val out = ByteArrayOutputStream()
        while (true) {
            val c = next()
            if (c == '"'.code) return out.toString("UTF-8")
            out.write(if (c == '\\'.code) next() else c)
        }
    }

    private fun list(): List<Any?> {
        next()
        val out = ArrayList<Any?>()
        while (true) {
            when (peek().toChar()) {
                ' ' -> next()
                ')' -> { next(); return out }
                else -> out.add(token() ?: throw IOException("Gmail's answer stopped half way"))
            }
        }
    }

    private fun literal(): String {
        next()
        var size = 0
        while (true) {
            val c = next().toChar()
            if (c == '}') break
            if (c.isDigit()) size = size * 10 + (c - '0')
            if (size > 16 * 1024 * 1024) throw IOException("Gmail sent something too big")
        }
        while (next() != '\n'.code) Unit
        val bytes = ByteArray(size)
        var got = 0
        while (got < size) {
            val n = input.read(bytes, got, size - got)
            if (n < 0) throw EOFException("Lost the connection to Gmail")
            got += n
        }
        return String(bytes, Charsets.UTF_8)
    }

    companion object {
        private val STATUSES = setOf("OK", "NO", "BAD", "BYE", "PREAUTH")

        fun quote(s: String): String {
            require(s.none { it == '\r' || it == '\n' || it == '\u0000' }) { "Line breaks aren't allowed here" }
            return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        }

        /** 1,2,3,7 → "1:3,7", which keeps commands short. */
        fun uidSet(uids: List<Long>): String {
            val sorted = uids.distinct().sorted()
            val out = StringBuilder()
            var i = 0
            while (i < sorted.size) {
                var j = i
                while (j + 1 < sorted.size && sorted[j + 1] == sorted[j] + 1) j++
                if (out.isNotEmpty()) out.append(',')
                out.append(sorted[i])
                if (j > i) out.append(':').append(sorted[j])
                i = j + 1
            }
            return out.toString()
        }
    }
}
