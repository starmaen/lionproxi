package com.starsyria.lionproxi

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Opens a connection to host:port through the profile's proxy, whatever its type. */
object Upstream {
    fun connect(p: ProxyProfile, host: String, port: Int, timeoutMs: Int = 10000): Socket = when (p.type) {
        ProxyType.AUTO -> detect(p, host, port, timeoutMs).second
        else -> connectAs(p, p.type, host, port, timeoutMs)
    }

    fun connectAs(p: ProxyProfile, type: ProxyType, host: String, port: Int, timeoutMs: Int): Socket = when (type) {
        ProxyType.SOCKS5 -> Socks5Client.connect(p, host, port, timeoutMs)
        ProxyType.SOCKS4 -> Socks4Client.connect(p, host, port, timeoutMs)
        ProxyType.HTTP -> HttpConnectClient.connect(p, host, port, timeoutMs)
        ProxyType.AUTO -> detect(p, host, port, timeoutMs).second
    }

    /** Tries SOCKS5, then HTTP CONNECT, then SOCKS4. Returns the first type that works plus the open socket. */
    fun detect(p: ProxyProfile, host: String, port: Int, timeoutMs: Int): Pair<ProxyType, Socket> {
        for (t in listOf(ProxyType.SOCKS5, ProxyType.HTTP, ProxyType.SOCKS4)) {
            try {
                return t to connectAs(p, t, host, port, timeoutMs)
            } catch (_: Exception) {
            }
        }
        throw IOException("لم يتعرف التطبيق على نوع البروكسي (جُرّب SOCKS5 وHTTP وSOCKS4)")
    }
}

object Socks4Client {
    private val ipv4Regex = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    /** SOCKS4 (SOCKS4a for host names). The username is sent as the user id. */
    fun connect(p: ProxyProfile, host: String, port: Int, timeoutMs: Int = 10000): Socket {
        val s = Socket()
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(p.host, p.port), timeoutMs)
            s.soTimeout = timeoutMs
            val isIp = ipv4Regex.matches(host)
            val req = ByteArrayOutputStream()
            req.write(4); req.write(1)
            req.write(port shr 8); req.write(port and 0xff)
            if (isIp) req.write(InetAddress.getByName(host).address) else req.write(byteArrayOf(0, 0, 0, 1))
            req.write(p.username.toByteArray()); req.write(0)
            if (!isIp) { req.write(host.toByteArray()); req.write(0) }
            s.getOutputStream().write(req.toByteArray())
            s.getOutputStream().flush()
            val r = s.getInputStream().readN(8)
            if (r[0].toInt() != 0) throw IOException("رد غير صالح من البروكسي")
            if ((r[1].toInt() and 0xff) != 90) throw IOException("البروكسي رفض الاتصال بالهدف (رمز ${r[1].toInt() and 0xff})")
            s.soTimeout = 0
            return s
        } catch (e: Exception) {
            closeQuiet(s)
            throw e
        }
    }
}

object HttpConnectClient {
    private fun readHead(i: InputStream): String {
        val b = ByteArrayOutputStream()
        while (b.size() < 8192) {
            val c = i.read()
            if (c < 0) throw IOException("رد غير صالح من البروكسي")
            b.write(c)
            val a = b.toByteArray()
            val n = a.size
            if (n >= 4 && a[n - 4].toInt() == 13 && a[n - 3].toInt() == 10 && a[n - 2].toInt() == 13 && a[n - 1].toInt() == 10) break
        }
        return b.toString("ISO-8859-1")
    }

    /** HTTP proxy tunnel using the CONNECT method (Basic auth if a username is set). */
    fun connect(p: ProxyProfile, host: String, port: Int, timeoutMs: Int = 10000): Socket {
        val s = Socket()
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(p.host, p.port), timeoutMs)
            s.soTimeout = timeoutMs
            val hp = if (host.contains(':')) "[$host]:$port" else "$host:$port"
            val sb = StringBuilder("CONNECT $hp HTTP/1.1\r\nHost: $hp\r\n")
            if (p.username.isNotEmpty()) {
                val cred = Base64.encodeToString("${p.username}:${p.password}".toByteArray(), Base64.NO_WRAP)
                sb.append("Proxy-Authorization: Basic $cred\r\n")
            }
            sb.append("Proxy-Connection: Keep-Alive\r\n\r\n")
            s.getOutputStream().write(sb.toString().toByteArray(Charsets.ISO_8859_1))
            s.getOutputStream().flush()
            val head = readHead(s.getInputStream())
            val status = head.lineSequence().firstOrNull()?.split(" ")?.getOrNull(1)?.toIntOrNull()
                ?: throw IOException("رد غير صالح من البروكسي")
            if (status == 407) throw IOException("اسم المستخدم أو كلمة المرور مرفوضة")
            if (status !in 200..299) throw IOException("البروكسي رفض الاتصال بالهدف (رمز $status)")
            s.soTimeout = 0
            return s
        } catch (e: Exception) {
            closeQuiet(s)
            throw e
        }
    }
}
