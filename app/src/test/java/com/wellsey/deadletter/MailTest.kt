package com.wellsey.deadletter

import com.wellsey.deadletter.mail.*
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Instant
import java.util.Base64
import kotlin.concurrent.thread

private const val PASS = "Authentication-Results: mx.google.com;\r\n       dkim=pass header.i=@shop.com;\r\n       spf=pass; dmarc=pass"
private const val CLICK = "List-Unsubscribe: <mailto:leave@shop.com?subject=go>,\r\n <https://shop.com/u?x=1>\r\nList-Unsubscribe-Post: List-Unsubscribe=One-Click"

class MailTest {
    private val shop = "From: \"The Shop (UK)\" <News@Shop.com>\r\nSubject: =?UTF-8?Q?50%_off_=E2=82?= =?UTF-8?Q?=AC?= now\r\n$CLICK\r\n$PASS"
    private val messages = listOf(
        Msg(1, shop, date = " 1-Nov-2026 09:00:00 +0000"),
        Msg(2, shop, flags = "\\Seen"),
        Msg(3, shop, flags = "\\Flagged"),
        Msg(4, shop, labels = "\"\\\\Important\" \"Keep (me)\""),
        Msg(5, "From: News@Shop.com\r\nSubject: Your order\r\n$PASS"),                              // a receipt: no unsubscribe link
        Msg(6, "From: Mum <mum@home.com>\r\nSubject: Sunday?\r\n$PASS"),
        Msg(7, "From: Promo <p@promo.com>\r\nSubject: Deal\r\n$PASS"),                              // promotions tab only
        Msg(8, "From: Bank <x@bad.com>\r\nSubject: Prize\r\nList-Unsubscribe: <https://bad.com/u>\r\nAuthentication-Results: mx.google.com; dkim=fail; spf=softfail; dmarc=fail\r\nAuthentication-Results: mx.google.com; dkim=pass; dmarc=pass"),
    )
    private val now = Instant.parse("2026-12-19T09:00:00Z").toEpochMilli()

    private fun <T> with(gmail: FakeGmail, block: (Mailbox) -> T): T =
        gmail.use { g -> Imap(g.connect()).let { it.login("me@gmail.com", "pass"); Mailbox(it) }.use(block) }

    @Test fun scanFindsNewslettersOnly() {
        val scan = with(FakeGmail(messages, promotions = setOf(7))) { it.scan("newer_than:1y") { _, _ -> } }
        assertEquals(setOf("news@shop.com", "p@promo.com", "x@bad.com"), scan.senders.map { it.email }.toSet())
        val s = scan.senders.first { it.email == "news@shop.com" }
        assertEquals("The Shop (UK)", s.name)
        assertEquals(setOf(1L, 2L, 3L, 4L), s.uids.toSet())
        assertEquals(3, s.unread)
        assertEquals("50% off € now", s.subjects[0])
        assertEquals(Route.OneClick("https://shop.com/u?x=1"), s.route)
        assertEquals(Instant.parse("2026-11-01T09:00:00Z").toEpochMilli(), s.first)
        assertFalse(s.dodgy)
        assertTrue(scan.senders.first { it.email == "x@bad.com" }.dodgy)
        assertNull(scan.senders.first { it.email == "p@promo.com" }.route)
    }

    private fun binned(which: Which, keep: Boolean): List<Long> {
        val m = messages.map { Msg(it.uid, it.headers, it.flags, it.labels, it.date) }
        val told = ArrayList<Long>()
        with(FakeGmail(m)) { it.bin(listOf(1, 2, 3, 4), 7, which, keep, now) { u -> told += u } }
        assertEquals(told.sorted(), m.filter { it.folder == "[Google Mail]/Bin" }.map { it.uid })
        return told.sorted()
    }

    @Test fun deletingLeavesSavedEmailsAlone() {
        assertEquals(listOf(1L, 2L), binned(Which.ALL, true))
        assertEquals(listOf(1L, 2L, 3L, 4L), binned(Which.ALL, false))
        assertEquals(listOf(1L), binned(Which.OLDER_THAN_MONTH, true))
        assertEquals(listOf(1L), binned(Which.UNREAD, true))
    }

    @Test fun refusesToDeleteIfGmailRenumbered() {
        val m = messages
        assertThrows(OutOfDate::class.java) { with(FakeGmail(m, validity = 8)) { it.bin(listOf(1), 7, Which.ALL, true, now) {} } }
        assertTrue(m.all { it.folder == "all" })
    }

    @Test fun sweepOnlyTakesNewMailFromExactSender() {
        val m = listOf(
            Msg(1, "From: A <a@x.com>", date = "01-Dec-2026 09:00:00 +0000"), Msg(2, "From: A <a@x.com>", date = "10-Dec-2026 09:00:00 +0000"),
            Msg(3, "From: A <aa@x.com>", date = "10-Dec-2026 09:00:00 +0000"), Msg(4, "From: A <a@x.com>", flags = "\\Flagged", date = "10-Dec-2026 09:00:00 +0000"),
        )
        assertEquals(1, with(FakeGmail(m)) { it.sweep(mapOf("a@x.com" to Instant.parse("2026-12-05T00:00:00Z").toEpochMilli())) })
        assertEquals(listOf(2L), m.filter { it.folder != "all" }.map { it.uid })
    }

    @Test fun wrongPasswordIsItsOwnError() {
        FakeGmail(emptyList()).use { g -> Imap(g.connect()).use { assertThrows(LoginRefused::class.java) { it.login("me@gmail.com", "wrong") } } }
    }

    @Test fun routes() {
        val both = "<https://a.com/u>, <mailto:u@a.com?subject=Stop%20it&body=x%0D%0Ay>"
        assertEquals(Route.OneClick("https://a.com/u"), Unsubscribe.route(both, "List-Unsubscribe=One-Click", true))
        assertEquals(Route.Mail("u@a.com", "Stop it", "x\r\ny"), Unsubscribe.route(both, "List-Unsubscribe=One-Click", false))
        assertEquals(Route.Mail("u+tok@a.com", "unsubscribe", "unsubscribe"), Unsubscribe.route("<mailto:u+tok@a.com>", null, true))
        assertEquals(Route.Page("http://a.com/u"), Unsubscribe.route("<http://a.com/u>", "List-Unsubscribe=One-Click", true))
        assertNull(Unsubscribe.route("<javascript:alert(1)>", null, true))
        assertNull(Unsubscribe.route(null, null, true))
    }

    @Test fun neverCallsPrivateAddresses() {
        for (a in listOf("127.0.0.1", "192.168.1.1", "10.0.0.5", "172.16.0.1", "169.254.1.1", "100.64.0.1", "0.0.0.0", "::1", "fd00::1", "fe80::1", "::ffff:192.168.0.1"))
            assertTrue(a, Unsubscribe.isPrivate(InetAddress.getByName(a)))
        for (a in listOf("8.8.8.8", "100.128.0.1", "172.32.0.1", "2606:4700::1")) assertFalse(a, Unsubscribe.isPrivate(InetAddress.getByName(a)))
    }

    @Test fun headers() {
        assertEquals("Café Ünion", Headers.decode("=?ISO-8859-1?Q?Caf=E9?= =?utf-8?B?IMOcbmlvbg==?="))
        assertEquals("Hi there", Headers.decode("Hi there"))
        assertEquals("Doe, Jo" to "jo@a.co.uk", Headers.from("\"Doe, Jo\" <Jo@A.co.uk>"))
        assertEquals("jo@a.com" to "jo@a.com", Headers.from("jo@a.com (Jo)"))
        assertNull(Headers.from("x\" OR from:b <a b@c.com>"))
    }

    @Test fun uidSets() {
        assertEquals("1:3,7,9:10", Imap.uidSet(listOf(9, 1, 3, 2, 7, 10, 7)))
        assertEquals("\"a\\\"b\\\\\"", Imap.quote("a\"b\\"))
        assertThrows(IllegalArgumentException::class.java) { Imap.quote("a\r\nb") }
    }

    @Test fun unsubscribeEmailCantSmuggleHeaders() {
        val server = ServerSocket(0)
        val lines = ArrayList<String>()
        val t = thread {
            server.accept().use { s ->
                val out = s.getOutputStream()
                fun say(x: String) { out.write("$x\r\n".toByteArray()); out.flush() }
                say("220 hi")
                var data = false
                for (line in s.getInputStream().bufferedReader().lineSequence()) {
                    lines += line
                    if (data) { if (line == ".") { data = false; say("250 ok") }; continue }
                    when { line.startsWith("EHLO") -> { say("250-hi"); say("250 AUTH") }; line.startsWith("AUTH") -> say("235 ok"); line == "DATA" -> { data = true; say("354 go") }; else -> say("250 ok") }
                }
            }
        }
        Smtp.send(java.net.Socket("127.0.0.1", server.localPort), "me@gmail.com", "pw", Route.Mail("u@a.com", "x\r\nBcc: all@b.com", "a\r\n.\r\nRCPT TO:<z@z.com>"))
        t.join(3000)
        assertTrue(lines.none { it.startsWith("Bcc") || "z@z.com" in it })
        assertEquals(1, lines.count { it == "." })
        assertTrue(lines.contains("AUTH PLAIN " + Base64.getEncoder().encodeToString("\u0000me@gmail.com\u0000pw".toByteArray())))
    }
}
