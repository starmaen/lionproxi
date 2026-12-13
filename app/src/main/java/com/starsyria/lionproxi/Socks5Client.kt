package com.starsyria.lionproxi

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Minimal SOCKS5 client (CONNECT only, username/password auth) used by the tester and the hotspot relay. */
object Socks5Client {
    private val ipv4Regex = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    fun connect(p: ProxyProfile, host: String, port: Int, timeoutMs: Int = 10000): Socket {
        val s = Socket()
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(p.host, p.port), timeoutMs)
            s.soTimeout = timeoutMs
            val o = s.getOutputStream()
            val i = s.getInputStream()
            val useAuth = p.username.isNotEmpty()

            o.write(if (useAuth) byteArrayOf(5, 2, 0, 2) else byteArrayOf(5, 1, 0))
            o.flush()
            val r = i.readN(2)
            if (r[0].toInt() != 5) throw IOException("الخادم لا يتحدث SOCKS5 (تحقق من المنفذ/النوع)")
            when (r[1].toInt() and 0xff) {
                0 -> {}
                2 -> {
                    if (!useAuth) throw IOException("البروكسي يتطلب اسم مستخدم وكلمة مرور")
                    val u = p.username.toByteArray()
                    val pw = p.password.toByteArray()
                    o.write(byteArrayOf(1, u.size.toByte()) + u + byteArrayOf(pw.size.toByte()) + pw)
                    o.flush()
                    val a = i.readN(2)
                    if (a[1].toInt() != 0) throw IOException("اسم المستخدم أو كلمة المرور مرفوضة")
                }
                0xff -> throw IOException("البروكسي رفض طرق المصادقة")
                else -> throw IOException("طريقة مصادقة غير مدعومة")
            }

            val req = java.io.ByteArrayOutputStream()
            req.write(byteArrayOf(5, 1, 0))
            when {
                ipv4Regex.matches(host) -> {
                    req.write(1); req.write(InetAddress.getByName(host).address)
                }
                host.contains(':') -> {
                    req.write(4); req.write(InetAddress.getByName(host).address)
                }
                else -> {
                    val hb = host.toByteArray()
                    req.write(3); req.write(hb.size); req.write(hb)
                }
            }
            req.write(port shr 8); req.write(port and 0xff)
            o.write(req.toByteArray())
            o.flush()

            val h = i.readN(4)
            if (h[1].toInt() != 0) throw IOException("البروكسي رفض الاتصال بالهدف (رمز ${h[1].toInt() and 0xff})")
            when (h[3].toInt()) {
                1 -> i.readN(4 + 2)
                3 -> { val l = i.read(); if (l < 0) throw IOException(); i.readN(l + 2) }
                4 -> i.readN(16 + 2)
                else -> throw IOException("رد غير صالح من البروكسي")
            }
            s.soTimeout = 0
            return s
        } catch (e: Exception) {
            closeQuiet(s)
            throw e
        }
    }
}

object ProxyTester {
    data class Result(val ok: Boolean, val message: String)

    fun test(p: ProxyProfile): Result {
        val t0 = System.nanoTime()
        return try {
            val s = Socks5Client.connect(p, "example.com", 80, 10000)
            try {
                s.soTimeout = 10000
                s.getOutputStream().write("HEAD / HTTP/1.1\r\nHost: example.com\r\nConnection: close\r\n\r\n".toByteArray())
                s.getOutputStream().flush()
                val line = BufferedReader(InputStreamReader(s.getInputStream())).readLine()
                val ms = (System.nanoTime() - t0) / 1_000_000
                if (line != null && line.startsWith("HTTP/")) Result(true, "البروكسي يعمل ✓ (${ms}ms)")
                else Result(false, "البروكسي اتصل لكنه لم يمرر البيانات")
            } finally {
                closeQuiet(s)
            }
        } catch (e: Exception) {
            Result(false, e.message ?: e.javaClass.simpleName)
        }
    }
}
