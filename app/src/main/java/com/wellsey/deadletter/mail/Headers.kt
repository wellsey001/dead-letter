package com.wellsey.deadletter.mail

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Base64

object Headers {
    /** Splits a raw header block into names (lower case) and values, joining values that run over several lines. */
    fun parse(block: String): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        for (line in block.replace(Regex("\r?\n[ \t]+"), " ").split(Regex("\r?\n"))) {
            val colon = line.indexOf(':')
            if (colon > 0) out.getOrPut(line.substring(0, colon).trim().lowercase()) { ArrayList() }.add(line.substring(colon + 1).trim())
        }
        return out
    }

    private val word = Regex("=\\?([^?*]+)(?:\\*[^?]*)?\\?([BbQq])\\?([^?]*)\\?=")

    /** Turns "=?UTF-8?Q?Caf=C3=A9?=" into "Café". Neighbouring pieces are joined first, as a letter can be split across two. */
    fun decode(s: String): String {
        if ("=?" !in s) return s
        val out = StringBuilder()
        val bytes = ByteArrayOutputStream()
        var charset: String? = null
        var at = 0
        fun flush() {
            charset?.let { name -> out.append(String(bytes.toByteArray(), runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8))) }
            bytes.reset()
            charset = null
        }
        for (m in word.findAll(s)) {
            val between = s.substring(at, m.range.first)
            val name = m.groupValues[1].lowercase()
            if (charset == null || between.isNotBlank() || charset != name) {
                val joined = charset != null && between.isBlank()
                flush()
                if (!joined) out.append(between)
            }
            charset = name
            bytes.write(if (m.groupValues[2].equals("B", true)) unBase64(m.groupValues[3]) else unQ(m.groupValues[3]))
            at = m.range.last + 1
        }
        flush()
        return out.append(s.substring(at)).toString()
    }

    private fun unBase64(s: String): ByteArray = runCatching { Base64.getMimeDecoder().decode(s) }.getOrDefault(ByteArray(0))

    private fun unQ(s: String): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val hex = if (s[i] == '=' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
            when {
                hex != null -> { out.write(hex); i += 2 }
                s[i] == '_' -> out.write(' '.code)
                else -> out.write(s[i].toString().toByteArray())
            }
            i++
        }
        return out.toByteArray()
    }

    private val address = Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+")

    fun isAddress(s: String) = address.matches(s)

    /** "Name" <a@b.com> → name and address, or null if there's no proper address in it. */
    fun from(value: String): Pair<String, String>? {
        val open = value.lastIndexOf('<')
        val email = (if (open >= 0) value.substring(open + 1).substringBefore('>') else value.substringBefore('(')).trim().lowercase()
        if (!isAddress(email)) return null
        val name = if (open > 0) decode(value.substring(0, open).trim().removeSurrounding("\"").replace("\\\"", "\"")) else ""
        return name.filterNot { it.isISOControl() }.trim().trim('"', '\'').ifBlank { email } to email
    }
}
