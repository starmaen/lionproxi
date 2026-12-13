package com.starsyria.lionproxi

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat

fun startVpn(ctx: Context) {
    ContextCompat.startForegroundService(ctx, Intent(ctx, LionVpnService::class.java).setAction(LionVpnService.ACTION_START))
}

fun stopVpn(ctx: Context) {
    ctx.startService(Intent(ctx, LionVpnService::class.java).setAction(LionVpnService.ACTION_STOP))
}

fun startRelay(ctx: Context) {
    ContextCompat.startForegroundService(ctx, Intent(ctx, RelayService::class.java).setAction(RelayService.ACTION_START))
}

fun stopRelay(ctx: Context) {
    ctx.startService(Intent(ctx, RelayService::class.java).setAction(RelayService.ACTION_STOP))
}

class MainActivity : ComponentActivity() {
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent { LionTheme { AppRoot() } }
    }
}

@Composable
fun AppRoot() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val items = listOf(
        "الرئيسية" to Icons.Default.Home,
        "البروكسي" to Icons.Default.Person,
        "التطبيقات" to Icons.Default.List,
        "البث" to Icons.Default.Share,
        "الإعدادات" to Icons.Default.Settings,
    )
    Scaffold(
        bottomBar = {
            NavigationBar {
                items.forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label) },
                    )
                }
            }
        },
    ) { pad ->
        val m = Modifier.padding(pad)
        when (tab) {
            0 -> HomeScreen(m)
            1 -> ProfilesScreen(m)
            2 -> AppsScreen(m)
            3 -> HotspotScreen(m)
            else -> SettingsScreen(m)
        }
    }
}
