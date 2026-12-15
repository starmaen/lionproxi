package com.starsyria.lionproxi

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.Closeable
import java.io.EOFException
import java.io.InputStream

fun InputStream.readN(n: Int): ByteArray {
    val b = ByteArray(n)
    var o = 0
    while (o < n) {
        val r = read(b, o, n - o)
        if (r < 0) throw EOFException()
        o += r
    }
    return b
}

fun closeQuiet(c: Closeable?) {
    try {
        c?.close()
    } catch (_: Exception) {
    }
}

fun formatBytes(b: Long): String {
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        b >= gb -> String.format("%.2f GB", b / gb)
        b >= mb -> String.format("%.1f MB", b / mb)
        b >= kb -> String.format("%.0f KB", b / kb)
        else -> "$b B"
    }
}

/** True if some real (non-VPN) network currently has validated internet. */
@Suppress("DEPRECATION")
fun hasRealInternet(ctx: Context): Boolean {
    val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
    return cm.allNetworks.any {
        val c = cm.getNetworkCapabilities(it)
        c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
