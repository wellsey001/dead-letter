package com.wellsey.deadletter.mail

import java.io.IOException
import java.net.Socket
import java.util.Base64

/** Sends the short "take me off your list" emails that some senders ask for, from your own address. */
object Smtp {
    fun send(socket: Socket, user: String, password: String, mail: Route.Mail) = socket.use {
        val input = it.getInputStream().bufferedReader()
        val output = it.getOutputStream()
        fun expect(code: Char) {
            while (true) {
                val line = input.readLine() ?: throw IOException("Lost the connection to Gmail")
                if (line.length > 3 && line[3] == '-') continue
                if (line.firstOrNull() != code) throw IOException("Gmail wouldn't send it: $line")
                return
            }
        }
        fun say(line: String, code: Char) {
            output.write((line + "\r\n").toByteArray())
            output.flush()
            expect(code)
        }
        require(Headers.isAddress(user) && Headers.isAddress(mail.to))
        val encode = Base64.getEncoder()
        expect('2')
        say("EHLO localhost", '2')
        say("AUTH PLAIN " + encode.encodeToString("\u0000$user\u0000$password".toByteArray()), '2')
        say("MAIL FROM:<$user>", '2')
        say("RCPT TO:<${mail.to}>", '2')
        say("DATA", '3')
        // Subject and body come from the sender's link, so both are encoded: nothing in them can add headers or end the email
        say(
            listOf(
                "From: <$user>", "To: <${mail.to}>",
                "Subject: " + if (mail.subject.all { c -> c in ' '..'~' }) mail.subject.take(900) else "=?UTF-8?B?" + encode.encodeToString(mail.subject.toByteArray()) + "?=",
                "MIME-Version: 1.0", "Content-Type: text/plain; charset=UTF-8", "Content-Transfer-Encoding: base64", "",
                Base64.getMimeEncoder().encodeToString(mail.body.toByteArray()), ".",
            ).joinToString("\r\n"), '2',
        )
        runCatching { say("QUIT", '2') }
        Unit
    }
}
