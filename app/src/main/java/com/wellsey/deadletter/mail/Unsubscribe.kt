package com.wellsey.deadletter.mail

import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLDecoder

/** How a sender lets you leave. */
sealed interface Route {
    /** The standard one-click way (RFC 8058): one request and you're off the list. */
    data class OneClick(val url: String) : Route
    /** An email to the sender's unsubscribe address. */
    data class Mail(val to: String, val subject: String, val body: String) : Route
    /** A web page you have to finish off yourself. */
    data class Page(val url: String) : Route
}

object Unsubscribe {
    /** Picks the least fiddly way out that the sender offers. */
    fun route(listUnsubscribe: String?, post: String?, signed: Boolean): Route? {
        val links = Regex("<([^>]+)>").findAll(listUnsubscribe ?: return null)
            .map { it.groupValues[1].filterNot { c -> c.isWhitespace() } }.toList()
        val https = links.firstOrNull { it.startsWith("https://", true) }
        // One-click only counts if the email is properly signed, so a forger can't make the app call addresses
        if (https != null && signed && post?.contains("List-Unsubscribe=One-Click", true) == true) return Route.OneClick(https)
        links.firstOrNull { it.startsWith("mailto:", true) }?.let { mail(it) }?.let { return it }
        return (https ?: links.firstOrNull { it.startsWith("http://", true) })?.let { Route.Page(it) }
    }

    private fun mail(link: String): Route.Mail? {
        val to = decode(link.substring(7).substringBefore('?'))
        if (!Headers.isAddress(to)) return null
        val fields = link.substringAfter('?', "").replace("&amp;", "&").split('&').associate {
            it.substringBefore('=').lowercase() to decode(it.substringAfter('=', ""))
        }
        return Route.Mail(to, fields["subject"].orEmpty().ifBlank { "unsubscribe" }, fields["body"].orEmpty().ifBlank { "unsubscribe" })
    }

    private fun decode(s: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    /** Sends the one-click request. Returns false if the site didn't clearly accept it. */
    fun oneClick(link: String): Boolean {
        val host = URI(link).host ?: return false
        // An email must never be able to poke at things on your own network, like a router or server
        if (InetAddress.getAllByName(host).any(::isPrivate)) throw IOException("That unsubscribe link points at a private address")
        val c = URL(link).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write("List-Unsubscribe=One-Click".toByteArray()) }
            return c.responseCode in 200..299
        } finally {
            c.disconnect()
        }
    }

    fun isPrivate(a: InetAddress): Boolean {
        val b = a.address.map { it.toInt() and 0xff }
        return a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress ||
            (a is Inet6Address && b[0] and 0xfe == 0xfc) ||
            (b.size == 4 && (b[0] == 0 || b[0] >= 240 || (b[0] == 100 && b[1] in 64..127)))
    }
}

/** What Gmail made of the sender's identity. */
data class Identity(val signed: Boolean, val dodgy: Boolean) {
    companion object {
        /** Reads Gmail's own verdict, which is always the first one. Anything further down could be made up. */
        fun from(results: List<String>?): Identity {
            val r = results?.firstOrNull()?.lowercase()?.takeIf { it.startsWith("mx.google.com") } ?: return Identity(signed = false, dodgy = false)
            val signed = Regex("\\bdkim=pass\\b").containsMatchIn(r)
            val spf = Regex("\\bspf=pass\\b").containsMatchIn(r)
            return Identity(signed, dodgy = Regex("\\bdmarc=fail\\b").containsMatchIn(r) || (!signed && !spf))
        }
    }
}
