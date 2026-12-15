package com.starsyria.lionproxi

import android.net.Uri
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL

/** Parses proxy lists in the common formats and fetches subscription links. */
object ProxyParser {
    private val schemeRx = Regex("^(socks5h?|socks4a?|socks|https?)://(.*)$", RegexOption.IGNORE_CASE)

    fun parse(text: String): List<ProxyProfile> {
        val out = LinkedHashMap<String, ProxyProfile>()
        text.split('\n', '\r', ' ', '\t', ',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { tok ->
                parseOne(tok)?.let { out.putIfAbsent("${it.host}:${it.port}:${it.username}", it) }
            }
        return out.values.toList()
    }

    private fun hostPort(hp: String): Pair<String, Int>? {
        val h0 = hp.trimEnd('/')
        val i = h0.lastIndexOf(':')
        if (i <= 0) return null
        val port = h0.substring(i + 1).toIntOrNull() ?: return null
        val host = h0.substring(0, i).trim('[', ']')
        if (host.isBlank() || port !in 1..65535) return null
        return host to port
    }

    private fun parseOne(t0: String): ProxyProfile? {
        var t = t0
        var type = ProxyType.AUTO
        val m = schemeRx.find(t)
        if (m != null) {
            t = m.groupValues[2]
            type = when (m.groupValues[1].lowercase()) {
                "socks4", "socks4a" -> ProxyType.SOCKS4
                "http", "https" -> ProxyType.HTTP
                else -> ProxyType.SOCKS5
            }
        } else if (t.contains("://")) return null
        var name: String? = null
        if (t.contains('#')) {
            name = Uri.decode(t.substringAfter('#')).ifBlank { null }
            t = t.substringBefore('#')
        }
        val host: String
        val port: Int
        var user = ""
        var pass = ""
        if (t.contains('@')) {
            val (h, p) = hostPort(t.substringAfterLast('@')) ?: return null
            host = h; port = p
            val cred = t.substringBeforeLast('@')
            user = Uri.decode(cred.substringBefore(':'))
            pass = Uri.decode(cred.substringAfter(':', ""))
        } else {
            val parts = t.split(':', limit = 4)
            when (parts.size) {
                2 -> { host = parts[0]; port = parts[1].toIntOrNull() ?: return null }
                4 -> {
                    host = parts[0]; port = parts[1].toIntOrNull() ?: return null
                    user = parts[2]; pass = parts[3]
                }
                else -> return null
            }
        }
        if (host.isBlank() || port !in 1..65535) return null
        return ProxyProfile(name = name ?: "$host:$port", host = host, port = port, username = user, password = pass, type = type)
    }

    fun toUri(p: ProxyProfile): String =
        (when (p.type) { ProxyType.SOCKS4 -> "socks4"; ProxyType.HTTP -> "http"; else -> "socks5" }) + "://" + (if (p.username.isNotEmpty()) Uri.encode(p.username) + ":" + Uri.encode(p.password) + "@" else "") +
            "${p.host}:${p.port}#" + Uri.encode(p.name)

    /** Downloads a subscription (https only). Accepts plain lists or base64-encoded lists. */
    fun fetchSubscription(url: String): String {
        if (!url.trim().startsWith("https://", ignoreCase = true)) throw IllegalArgumentException("الرابط يجب أن يبدأ بـ https://")
        val c = URL(url.trim()).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 15000
        try {
            val raw = c.inputStream.readBytes().toString(Charsets.UTF_8).trim()
            if (raw.length < 4_000_000 && !raw.contains(':') && raw.matches(Regex("^[A-Za-z0-9+/=_\\r\\n-]+$"))) {
                return try { String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8) } catch (e: Exception) { raw }
            }
            return raw
        } finally {
            c.disconnect()
        }
    }
}
