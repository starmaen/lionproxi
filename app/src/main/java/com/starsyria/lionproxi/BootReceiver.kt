package com.starsyria.lionproxi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

/** Optional auto-connect after the phone boots (needs VPN permission granted once from the app). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val s = Store.settings.value
        if (!s.autoOnBoot || Store.activeProfile() == null) return
        if (VpnService.prepare(context) != null) return
        try {
            startVpn(context)
        } catch (e: Exception) {
            AppLog.add("تعذر الاتصال التلقائي عند التشغيل: ${e.message}")
        }
    }
}
