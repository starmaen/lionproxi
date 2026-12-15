package com.starsyria.lionproxi

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import hev.htproxy.TProxyService
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Step-by-step "why is there no internet?" wizard. */
object Diagnostics {
    data class Step(val title: String, val ok: Boolean, val detail: String, val hint: String? = null)

    @Suppress("DEPRECATION")
    fun run(ctx: Context, p: ProxyProfile, report: (Step) -> Unit): List<Step> {
        val steps = mutableListOf<Step>()
        fun add(s: Step) { steps += s; report(s) }

        // 1. real network
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val net = cm.allNetworks.any {
            val c = cm.getNetworkCapabilities(it)
            c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        add(
            if (net) Step("اتصال الهاتف بالإنترنت", true, "الشبكة الحقيقية تعمل")
            else Step("اتصال الهاتف بالإنترنت", false, "لا توجد شبكة صالحة", "تأكد من الواي فاي أو بيانات الجوال ثم أعد المحاولة."),
        )
        if (!net) return steps

        // 2. DNS of the proxy host
        val t0 = System.nanoTime()
        val ip = try {
            InetAddress.getByName(p.host)
        } catch (e: Exception) {
            add(Step("تحليل عنوان الخادم", false, "تعذر تحليل ${p.host}", "تحقق من كتابة عنوان الخادم، أو استخدم عنوان IP مباشرة."))
            return steps
        }
        add(Step("تحليل عنوان الخادم", true, "${ip.hostAddress} (${(System.nanoTime() - t0) / 1_000_000}ms)"))

        // 3. TCP reachability
        val t1 = System.nanoTime()
        try {
            Socket().use { it.connect(InetSocketAddress(ip, p.port), 8000) }
            add(Step("الوصول لمنفذ البروكسي", true, "${p.host}:${p.port} (${(System.nanoTime() - t1) / 1_000_000}ms)"))
        } catch (e: Exception) {
            add(Step("الوصول لمنفذ البروكسي", false, e.message ?: e.javaClass.simpleName, "الخادم أو المنفذ لا يستجيب: تحقق من المنفذ، أو أن الاشتراك فعّال، أو أن شبكتك لا تحجب هذا المنفذ."))
            return steps
        }

        // 4. SOCKS5 handshake + authentication + CONNECT
        try {
            val s = Upstream.connect(p, "example.com", if (p.type == ProxyType.HTTP) 443 else 80, 10000)
            closeQuiet(s)
            add(Step("بروتوكول البروكسي والمصادقة", true, "المصادقة مقبولة"))
        } catch (e: Exception) {
            val m = e.message ?: ""
            val hint = when {
                m.contains("كلمة المرور") || m.contains("مصادقة") -> "اسم المستخدم أو كلمة المرور خاطئة، أو انتهى الاشتراك."
                m.contains("SOCKS5") -> "هذا المنفذ ليس SOCKS5: ربما هو HTTP أو منفذ آخر لدى المزوّد."
                m.contains("رفض الاتصال") -> "البروكسي رفض الاتصال بالهدف: قد يكون الرصيد/الحجم انتهى أو الموقع محظور."
                else -> "تحقق من بيانات البروكسي."
            }
            add(Step("بروتوكول البروكسي والمصادقة", false, m, hint))
            return steps
        }

        // 5. real HTTP through the proxy
        val r = ProxyTester.test(p)
        add(
            if (r.ok) Step("تمرير HTTP عبر البروكسي", true, r.message)
            else Step("تمرير HTTP عبر البروكسي", false, r.message, "البروكسي يقبل الاتصال لكنه لا يمرر البيانات: قد يكون محجوباً أو بلا رصيد."),
        )
        if (!r.ok) return steps

        // 6. TLS port
        try {
            closeQuiet(Upstream.connect(p, "1.1.1.1", 443, 10000))
            add(Step("تمرير اتصالات HTTPS (443)", true, "يعمل"))
        } catch (e: Exception) {
            add(Step("تمرير اتصالات HTTPS (443)", false, e.message ?: "", "المنفذ 443 محجوب لدى المزوّد."))
        }

        // 7. exit address
        val lr = LeakTest.run(p)
        add(
            if (lr.exit != null) Step("عنوان الخروج", true, "${lr.exit.ip} — ${lr.exit.country} — ${lr.exit.isp}")
            else Step("عنوان الخروج", false, lr.error ?: "", "تعذر معرفة عنوان الخروج (قد يكون موقع الفحص محظوراً)."),
        )

        // 8. tunnel state
        val st = VpnState.state.value
        val engine = runCatching { TProxyService.TProxyIsRunning() }.getOrDefault(false)
        add(
            when {
                st == ConnState.CONNECTED && engine -> Step("النفق داخل التطبيق", true, "متصل والمحرك يعمل")
                st == ConnState.CONNECTED -> Step("النفق داخل التطبيق", false, "الحالة متصل لكن المحرك متوقف", "افصل ثم اتصل من جديد.")
                else -> Step("النفق داخل التطبيق", true, "غير متصل حالياً — البروكسي نفسه سليم، اضغط للاتصال")
            },
        )
        return steps
    }
}
