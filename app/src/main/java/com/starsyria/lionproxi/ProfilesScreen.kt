package com.starsyria.lionproxi

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Box
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProfilesScreen(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val profiles by Store.profiles.collectAsState()
    val activeId by Store.activeId.collectAsState()
    val latency by VpnState.latency.collectAsState()
    var editing by remember { mutableStateOf<ProxyProfile?>(null) }
    var adding by remember { mutableStateOf(false) }
    var bulk by remember { mutableStateOf(false) }
    var qrFor by remember { mutableStateOf<ProxyProfile?>(null) }
    var askExportPass by remember { mutableStateOf(false) }
    var exportPass by remember { mutableStateOf<String?>(null) }
    var importUri by remember { mutableStateOf<Uri?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pass = exportPass
        exportPass = null
        if (uri != null && pass != null) {
            try {
                val enc = Backup.encrypt(Backup.toJson(Store.profiles.value), pass.toCharArray())
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(enc.toByteArray()) }
                showToast(ctx, "تم التصدير (مشفّر)")
            } catch (e: Exception) {
                showToast(ctx, "فشل التصدير: ${e.message}")
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importUri = uri
    }

    Box(modifier.fillMaxSize()) {
        if (profiles.isEmpty()) {
            Text(
                "لا توجد ملفات بروكسي.\nاضغط + لإدخال بيانات اشتراكك (SOCKS5).",
                Modifier.align(Alignment.Center).padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = profiles.isNotEmpty(), onClick = {
                        showToast(ctx, "جارٍ فحص كل البروكسيات…")
                        scope.launch {
                            profiles.forEach { p ->
                                val r = withContext(Dispatchers.IO) { ProxyTester.test(p) }
                                VpnState.latency.update { it + (p.id to (if (r.ok) r.ms else -1L)) }
                            }
                            showToast(ctx, "اكتمل الفحص")
                        }
                    }) { Text("فحص الكل") }
                    TextButton(enabled = profiles.isNotEmpty(), onClick = { askExportPass = true }) { Text("تصدير") }
                    TextButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text("استيراد") }
                    TextButton(onClick = { bulk = true }) { Text("استيراد جماعي") }
                }
            }
            items(profiles, key = { it.id }) { p ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = p.id == activeId, onClick = { Store.setActive(p.id) })
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${p.host}:${p.port}" + if (p.username.isNotEmpty()) "  •  مصادقة" else "",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                                )
                                latency[p.id]?.let { ms ->
                                    Text(
                                        if (ms >= 0) "الاستجابة: ${ms}ms" else "آخر فحص: فشل",
                                        fontSize = 12.sp, color = if (ms >= 0) Green else Red,
                                    )
                                }
                                expiryText(p.expiry)?.let { t ->
                                    val d = daysLeft(p.expiry) ?: 99
                                    Text(t, fontSize = 12.sp, color = if (d <= 3) Red else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = {
                                showToast(ctx, "جارٍ الفحص…")
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) { ProxyTester.test(p) }
                                    VpnState.latency.update { it + (p.id to (if (r.ok) r.ms else -1L)) }
                                    showToast(ctx, r.message)
                                }
                            }) { Text("فحص") }
                            TextButton(onClick = { qrFor = p }) { Text("QR") }
                            TextButton(onClick = { editing = p }) { Text("تعديل") }
                            TextButton(onClick = { Store.deleteProfile(p.id) }) { Text("حذف") }
                        }
                    }
                }
            }
            item { Box(Modifier.padding(40.dp)) }
        }
        FloatingActionButton(onClick = { adding = true }, modifier = Modifier.align(Alignment.BottomStart).padding(20.dp)) {
            Icon(Icons.Default.Add, contentDescription = "إضافة")
        }
    }

    if (askExportPass) {
        PasswordDialog("كلمة مرور لحماية النسخة", { askExportPass = false }) { pw ->
            exportPass = pw
            askExportPass = false
            exportLauncher.launch("lionproxi-backup.lpx")
        }
    }
    importUri?.let { uri ->
        PasswordDialog("كلمة مرور النسخة", { importUri = null }) { pw ->
            importUri = null
            try {
                val text = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                val list = Backup.fromJson(Backup.decrypt(text, pw.toCharArray()))
                list.forEach { Store.saveProfile(it) }
                showToast(ctx, "تم استيراد ${list.size} بروكسي")
            } catch (e: Exception) {
                showToast(ctx, e.message ?: "فشل الاستيراد")
            }
        }
    }

    if (bulk) {
        BulkImportDialog(onDismiss = { bulk = false }) { n ->
            bulk = false
            showToast(ctx, "تمت إضافة $n بروكسي")
        }
    }
    qrFor?.let { QrDialog(it) { qrFor = null } }

    if (adding || editing != null) {
        ProfileDialog(
            initial = editing,
            onDismiss = { adding = false; editing = null },
            onSave = { Store.saveProfile(it); adding = false; editing = null },
        )
    }
}

@Composable
private fun ProfileDialog(initial: ProxyProfile?, onDismiss: () -> Unit, onSave: (ProxyProfile) -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember { mutableStateOf(initial?.port?.toString() ?: "") }
    var user by remember { mutableStateOf(initial?.username ?: "") }
    var pass by remember { mutableStateOf(initial?.password ?: "") }
    var expiry by remember { mutableStateOf(formatExpiry(initial?.expiry ?: 0L)) }
    var show by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun parseLink(text: String) {
        try {
            val u = Uri.parse(text.trim())
            if (u.host.isNullOrEmpty() || u.port <= 0) { error = "الرابط غير صالح. الصيغة: socks5://user:pass@host:port"; return }
            host = u.host ?: ""
            port = u.port.toString()
            val ui = u.userInfo
            if (ui != null) {
                user = Uri.decode(ui.substringBefore(':'))
                pass = Uri.decode(ui.substringAfter(':', ""))
            }
            if (name.isBlank()) name = host
            error = null
        } catch (e: Exception) {
            error = "الرابط غير صالح"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "إضافة بروكسي" else "تعديل البروكسي") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    link, { link = it; if (it.contains("://")) parseLink(it) },
                    label = { Text("لصق رابط سريع (اختياري) socks5://user:pass@host:port") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(name, { name = it }, label = { Text("الاسم") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(host, { host = it.trim() }, label = { Text("الخادم (Host / IP)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    port, { port = it.filter(Char::isDigit) }, label = { Text("المنفذ") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(user, { user = it }, label = { Text("اسم المستخدم") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    pass, { pass = it }, label = { Text("كلمة المرور") }, singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    expiry, { expiry = it.trim() }, label = { Text("انتهاء الاشتراك YYYY-MM-DD (اختياري)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { show = !show }) { Text(if (show) "إخفاء كلمة المرور" else "إظهار كلمة المرور") }
                Text("النوع المدعوم: SOCKS5 (مع أو بدون مصادقة).", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (error != null) Text(error!!, color = Red, fontSize = 13.sp)
            }
        },
        confirmButton = {
            Button(onClick = {
                val p = port.toIntOrNull()
                val ex = if (expiry.isBlank()) 0L else parseExpiry(expiry)
                if (host.isBlank() || p == null || p !in 1..65535) {
                    error = "أدخل الخادم ومنفذاً صحيحاً (1–65535)"
                } else if (ex == null) {
                    error = "صيغة التاريخ: 2026-12-31"
                } else {
                    onSave(
                        ProxyProfile(
                            id = initial?.id ?: java.util.UUID.randomUUID().toString(),
                            name = name.ifBlank { host },
                            host = host, port = p, username = user, password = pass, expiry = ex,
                        ),
                    )
                }
            }) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } },
    )
}

@Composable
private fun PasswordDialog(title: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var pass by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                pass, { pass = it }, label = { Text("كلمة المرور (4 أحرف على الأقل)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { Button(enabled = pass.length >= 4, onClick = { onOk(pass) }) { Text("موافق") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } },
    )
}

@Composable
private fun BulkImportDialog(onDismiss: () -> Unit, onDone: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val scan = rememberLauncherForActivityResult(ScanContract()) { r ->
        r.contents?.let { text = (text + "\n" + it).trim() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("استيراد جماعي") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    text, { text = it }, minLines = 4,
                    label = { Text("الصق قائمة بروكسيات (سطر لكل بروكسي)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "الصيغ المدعومة: socks5://user:pass@host:port  •  user:pass@host:port  •  host:port:user:pass  •  host:port",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = {
                    scan.launch(ScanOptions().setOrientationLocked(false).setBeepEnabled(false).setPrompt(tr("وجّه الكاميرا نحو رمز QR")))
                }) { Text("مسح رمز QR") }
                OutlinedTextField(
                    url, { url = it.trim() }, singleLine = true,
                    label = { Text("رابط اشتراك (https)") }, modifier = Modifier.fillMaxWidth(),
                )
                TextButton(enabled = url.isNotBlank() && !busy, onClick = {
                    busy = true
                    msg = null
                    scope.launch {
                        try {
                            val t = withContext(Dispatchers.IO) { ProxyParser.fetchSubscription(url) }
                            text = (text + "\n" + t).trim()
                            msg = "تم جلب القائمة: ${ProxyParser.parse(t).size} بروكسي"
                        } catch (e: Exception) {
                            msg = e.message ?: "فشل الجلب"
                        }
                        busy = false
                    }
                }) { Text(if (busy) "جارٍ الجلب…" else "جلب من الرابط") }
                if (msg != null) Text(msg!!, fontSize = 13.sp)
            }
        },
        confirmButton = {
            Button(onClick = {
                val list = ProxyParser.parse(text)
                if (list.isEmpty()) {
                    msg = "لم يتم العثور على بروكسي صالح"
                } else {
                    list.forEach { Store.saveProfile(it) }
                    onDone(list.size)
                }
            }) { Text("إضافة") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } },
    )
}

private fun makeQr(text: String): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 512, 512)
    val w = m.width
    val h = m.height
    val px = IntArray(w * h) { if (m.get(it % w, it / w)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}

@Composable
private fun QrDialog(p: ProxyProfile, onDismiss: () -> Unit) {
    val bmp = remember(p.id) { makeQr(ProxyParser.toUri(p)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { androidx.compose.material3.Text(p.name) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.size(260.dp))
                Text("الرمز يحتوي اسم المستخدم وكلمة المرور — لا تشاركه علناً.", fontSize = 12.sp, color = Red)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } },
    )
}
