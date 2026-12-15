package com.starsyria.lionproxi

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProfilesScreen(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val profiles by Store.profiles.collectAsState()
    val trash by Store.trash.collectAsState()
    val activeId by Store.activeId.collectAsState()
    val latency by VpnState.latency.collectAsState()
    var editing by remember { mutableStateOf<ProxyProfile?>(null) }
    var adding by remember { mutableStateOf(false) }
    var bulk by remember { mutableStateOf(false) }
    var qrFor by remember { mutableStateOf<ProxyProfile?>(null) }
    var askExportPass by remember { mutableStateOf(false) }
    var exportPass by remember { mutableStateOf<String?>(null) }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var selMode by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var pendingDelete by remember { mutableStateOf<Set<String>?>(null) }
    var showTrash by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Store.cleanupExpired() } }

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

    val invalidIds = profiles.filter { !it.isValid() }.map { it.id }.toSet()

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
                Column {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!selMode) {
                            TextButton(enabled = profiles.isNotEmpty() && progress == null, onClick = {
                                progress = 0 to profiles.size
                                scope.launch {
                                    val sum = withContext(Dispatchers.IO) { ProxyTesting.testAll(profiles) { d, t -> progress = d to t } }
                                    progress = null
                                    showToast(ctx, "اكتمل الفحص: صالح ${sum.ok} • فاشل ${sum.failed} • مستبعد ${sum.excluded} • محذوف ${sum.deleted}")
                                }
                            }) { Text("فحص الكل") }
                            TextButton(enabled = profiles.isNotEmpty(), onClick = { selMode = true; selected = emptySet() }) { Text("تحديد") }
                            TextButton(onClick = { bulk = true }) { Text("استيراد جماعي") }
                            TextButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text("استيراد") }
                            TextButton(enabled = profiles.isNotEmpty(), onClick = { askExportPass = true }) { Text("تصدير") }
                            if (invalidIds.isNotEmpty()) {
                                TextButton(onClick = { pendingDelete = invalidIds }) { Text("حذف غير الصالحة (${invalidIds.size})") }
                            }
                            if (trash.isNotEmpty()) {
                                TextButton(onClick = { showTrash = true }) { Text("المحذوفات (${trash.size})") }
                            }
                        } else {
                            TextButton(onClick = { selected = profiles.map { it.id }.toSet() }) { Text("تحديد الكل") }
                            TextButton(onClick = { selected = emptySet() }) { Text("إلغاء التحديد") }
                            TextButton(enabled = selected.isNotEmpty(), onClick = { pendingDelete = selected }) {
                                Text("حذف المحدد (${selected.size})", color = if (selected.isNotEmpty()) Red else Color.Unspecified)
                            }
                            TextButton(onClick = { selMode = false; selected = emptySet() }) { Text("إنهاء") }
                        }
                    }
                    progress?.let { (d, t) ->
                        Text("جارٍ الفحص… $d/$t", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(progress = { if (t == 0) 0f else d.toFloat() / t }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            items(profiles, key = { it.id }) { p ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = if (selMode) {
                        Modifier.clickable { selected = if (p.id in selected) selected - p.id else selected + p.id }
                    } else Modifier,
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (selMode) {
                                Checkbox(checked = p.id in selected, onCheckedChange = { c ->
                                    selected = if (c) selected + p.id else selected - p.id
                                })
                            } else {
                                RadioButton(selected = p.id == activeId, onClick = { Store.setActive(p.id) })
                            }
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("${p.host}:${p.port}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                                    Text(p.type.label, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    if (p.username.isNotEmpty()) Text("مصادقة", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                                }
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
                                if (p.disabled) {
                                    Text("مستبعد بعد ${p.fails} إخفاقات", fontSize = 12.sp, color = Red, fontWeight = FontWeight.SemiBold)
                                } else if (p.fails > 0) {
                                    Text("إخفاقات متتالية: ${p.fails}", fontSize = 12.sp, color = Color(0xFFE0A030))
                                }
                            }
                        }
                        if (!selMode) {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = {
                                    showToast(ctx, "جارٍ الفحص…")
                                    scope.launch {
                                        val r = withContext(Dispatchers.IO) { ProxyTester.test(p) }
                                        Store.recordTest(p.id, r)
                                        VpnState.latency.update { it + (p.id to (if (r.ok) r.ms else -1L)) }
                                        showToast(ctx, r.message)
                                    }
                                }) { Text("فحص") }
                                if (p.disabled) TextButton(onClick = { Store.reenable(setOf(p.id)) }) { Text("إعادة تفعيل") }
                                TextButton(onClick = { qrFor = p }) { Text("QR") }
                                TextButton(onClick = { editing = p }) { Text("تعديل") }
                                TextButton(onClick = { pendingDelete = setOf(p.id) }) { Text("حذف") }
                            }
                        }
                    }
                }
            }
            item { Box(Modifier.padding(40.dp)) }
        }
        if (!selMode) {
            FloatingActionButton(onClick = { adding = true }, modifier = Modifier.align(Alignment.BottomStart).padding(20.dp)) {
                Icon(Icons.Default.Add, contentDescription = "إضافة")
            }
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

    pendingDelete?.let { ids ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("تأكيد الحذف") },
            text = { Text("سيتم حذف ${ids.size} بروكسي. يمكنك استعادتها من «المحذوفات».") },
            confirmButton = {
                Button(onClick = {
                    val n = Store.moveToTrash(ids)
                    pendingDelete = null
                    selected = emptySet()
                    selMode = false
                    showToast(ctx, "حُذف $n بروكسي")
                }) { Text("حذف") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("إلغاء") } },
        )
    }

    if (showTrash) {
        AlertDialog(
            onDismissRequest = { showTrash = false },
            title = { Text("المحذوفات") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (trash.isEmpty()) Text("لا توجد محذوفات.")
                    trash.forEach { t ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t.name, fontSize = 14.sp)
                                Text("${t.host}:${t.port}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = {
                                val n = Store.restoreFromTrash(setOf(t.id))
                                showToast(ctx, "استُعيد $n بروكسي")
                            }) { Text("استعادة") }
                        }
                    }
                }
            },
            confirmButton = {
                Row {
                    TextButton(enabled = trash.isNotEmpty(), onClick = {
                        val n = Store.restoreFromTrash(trash.map { it.id }.toSet())
                        showToast(ctx, "استُعيد $n بروكسي")
                        showTrash = false
                    }) { Text("استعادة الكل") }
                    TextButton(enabled = trash.isNotEmpty(), onClick = { Store.emptyTrash(); showTrash = false }) { Text("تفريغ المحذوفات") }
                }
            },
            dismissButton = { TextButton(onClick = { showTrash = false }) { Text("إغلاق") } },
        )
    }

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

    var type by remember { mutableStateOf(initial?.type ?: ProxyType.SOCKS5) }

    fun parseLink(text: String) {
        val pp = ProxyParser.parse(text).firstOrNull()
        if (pp == null) {
            error = "الرابط غير صالح. الصيغة: socks5://user:pass@host:port"
            return
        }
        host = pp.host
        port = pp.port.toString()
        user = pp.username
        pass = pp.password
        type = pp.type
        if (name.isBlank()) name = pp.name
        error = null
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
                Text("النوع", fontWeight = FontWeight.SemiBold)
                listOf(listOf(ProxyType.SOCKS5, ProxyType.SOCKS4), listOf(ProxyType.HTTP, ProxyType.AUTO)).forEach { row ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        row.forEach { t ->
                            RadioButton(selected = type == t, onClick = { type = t })
                            Text(
                                if (t == ProxyType.AUTO) "تلقائي (يكتشف النوع)" else t.label,
                                Modifier.clickable { type = t }.padding(end = 12.dp),
                            )
                        }
                    }
                }
                Text(
                    "البروكسيات المجانية قد تراقب أو تعدّل حركتك. لا تُدخل كلمات مرور أو بيانات حساسة عبرها.",
                    fontSize = 12.sp, color = Red,
                )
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
                            host = host, port = p, username = user, password = pass, expiry = ex, type = type,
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
                Text(
                    "السطور بلا مخطط (مثل host:port) يُكتشف نوعها تلقائياً: SOCKS5 ثم HTTP ثم SOCKS4.",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "البروكسيات المجانية قد تراقب أو تعدّل حركتك. لا تُدخل كلمات مرور أو بيانات حساسة عبرها.",
                    fontSize = 11.sp, color = Red,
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
