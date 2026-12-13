package com.starsyria.lionproxi

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(modifier: Modifier = Modifier) {
    val s by Store.settings.collectAsState()
    var mtuText by remember(s.mtu) { mutableStateOf(s.mtu.toString()) }
    var dnsText by remember(s.customDns) { mutableStateOf(s.customDns) }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("الإعدادات", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)

        Text("DNS", fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().clickable { Store.update { it.copy(dnsMode = DnsMode.PROXY) } }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = s.dnsMode == DnsMode.PROXY, onClick = { Store.update { it.copy(dnsMode = DnsMode.PROXY) } })
            Column {
                Text("عبر البروكسي (مُوصى به)")
                Text("يحل الأسماء عند خادم البروكسي، ويعمل حتى لو لم يدعم UDP.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth().clickable { Store.update { it.copy(dnsMode = DnsMode.CUSTOM) } }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = s.dnsMode == DnsMode.CUSTOM, onClick = { Store.update { it.copy(dnsMode = DnsMode.CUSTOM) } })
            Column {
                Text("خوادم DNS مخصصة")
                Text("يتطلب أن يدعم البروكسي UDP.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (s.dnsMode == DnsMode.CUSTOM) {
            OutlinedTextField(
                dnsText, { dnsText = it; Store.update { c -> c.copy(customDns = it) } },
                label = { Text("عناوين DNS مفصولة بفاصلة") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
        }

        OutlinedTextField(
            mtuText,
            { v ->
                mtuText = v.filter(Char::isDigit)
                mtuText.toIntOrNull()?.takeIf { it in 576..1500 }?.let { m -> Store.update { it.copy(mtu = m) } }
            },
            label = { Text("MTU (576–1500)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
        )

        SwitchRow("تمرير IPv6", "فعّله فقط إذا كان البروكسي يدعم IPv6.", s.ipv6) { v -> Store.update { it.copy(ipv6 = v) } }
        SwitchRow("ترحيل UDP عبر SOCKS5", "للألعاب والمكالمات. يحتاج دعم UDP ASSOCIATE من مزود البروكسي.", s.udpRelay) { v -> Store.update { it.copy(udpRelay = v) } }

        Text("التغييرات تُطبَّق عند الاتصال التالي.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("حول التطبيق", fontWeight = FontWeight.SemiBold)
                Text("Lion Proxi 1.0.0")
                Text("Star Syria", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("starsyria2500@gmail.com", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("محرك النفق: hev-socks5-tunnel (رخصة MIT)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
