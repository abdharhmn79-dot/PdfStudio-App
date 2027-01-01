@file:OptIn(ExperimentalMaterial3Api::class)
package com.pdfstudio

import android.content.ClipData
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class Item(val uri: Uri, val name: String, val size: Long, val date: Long)

private fun library(c: Context): List<Item> = runCatching {
    val base = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    c.contentResolver.query(base, arrayOf("_id", "_display_name", "_size", "date_added"),
        "mime_type=? AND relative_path LIKE ?", arrayOf("application/pdf", "%PdfStudio%"), "date_added DESC")!!.use { q ->
        buildList { while (q.moveToNext()) add(Item(ContentUris.withAppendedId(base, q.getLong(0)), q.getString(1), q.getLong(2), q.getLong(3))) }
    }
}.getOrDefault(emptyList())

private fun friendly(n: String): String {
    val names = mapOf("scan" to "مستند ممسوح", "img2pdf" to "صور إلى PDF", "merge" to "ملفات مدمجة", "edited" to "مستند معدّل",
        "photos" to "صور معاملات", "extract" to "صفحات مستخرجة", "delete" to "مستند منقّح", "rotate" to "مستند مُدوّر",
        "signed" to "مستند موقّع", "ocr" to "نص مستخرج", "lock" to "مستند محمي", "unlock" to "مستند مفتوح القفل", "mark" to "مستند بعلامة مائية")
    val auto = Regex("[a-z0-9]+_[0-9_]+\\.pdf").matches(n)
    return (if (auto) names[n.substringBefore('_')] else null) ?: n.removeSuffix(".pdf")
}

@Composable
fun Shell(scan: () -> Unit, edit: (Uri) -> Unit, photo: () -> Unit, open: (Uri) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    BackHandler(tab == 1) { tab = 0 }
    Scaffold(bottomBar = {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 16.dp) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(8.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                @Composable fun nav(i: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, name: String) {
                    val c = if (tab == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    TextButton({ tab = i }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(icon, null, tint = c); Text(name, color = c) }
                    }
                }
                nav(0, Ic.folder, "مستنداتي")
                FloatingActionButton(scan, Modifier.size(68.dp), shape = androidx.compose.foundation.shape.CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary) { Icon(Ic.scan, "مسح", Modifier.size(32.dp)) }
                nav(1, Ic.grid, "الأدوات")
            }
        }
    }) { pad ->
        Box(Modifier.padding(pad)) {
            if (tab == 0) Library(edit, photo, open, { tab = 1 }, scan) else Home(scan, edit, photo, open)
        }
    }
}

@Composable
private fun Library(edit: (Uri) -> Unit, photo: () -> Unit, open: (Uri) -> Unit, tools: () -> Unit, scan: () -> Unit) {
    val ctx = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    val all by produceState(emptyList<Item>(), version) { value = withContext(Dispatchers.IO) { library(ctx) } }
    var query by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Item?>(null) }
    var deleting by remember { mutableStateOf<Item?>(null) }
    val shown = all.filter { it.name.contains(query, ignoreCase = true) }

    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { u -> if (u != null) open(u) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Ink, Jade)),
                androidx.compose.foundation.shape.RoundedCornerShape(28.dp)).padding(20.dp)) {
                val white = androidx.compose.ui.graphics.Color.White
                Text("PDF Studio", color = white, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text("${all.size} مستند  •  ${all.sumOf { it.size } / 1024} ك.ب", color = white.copy(alpha = 0.8f))
                Spacer(Modifier.height(14.dp))
                TextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge, placeholder = { Text("ابحث في مستنداتك") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    colors = TextFieldDefaults.colors(focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent))
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                Tile(Ic.scan, Jade, "مسح", scan)
                Tile(Ic.id, Coral, "صور رسمية", photo)
                Tile(Ic.folder, Violet, "فتح ملف") { picker.launch(arrayOf("application/pdf")) }
                Tile(Ic.grid, Amber, "الأدوات", tools)
            }
        }
        item { Text("الأخيرة", fontWeight = FontWeight.Bold, fontSize = 20.sp) }
        if (shown.isEmpty()) item { EmptyState(Modifier.fillMaxWidth(), Ic.doc, "مكتبتك فارغة", "اضغط زر المسح لإنشاء أول مستند") }
        items(shown, key = { it.uri.toString() }) { d ->
            var menu by remember { mutableStateOf(false) }
            val thumb by produceState<Bitmap?>(null, d.uri) {
                value = withContext(Dispatchers.IO) {
                    runCatching { val p = PdfDoc(ctx, d.uri); try { p.render(0, 160) } finally { p.close() } }.getOrNull()
                }
            }
            ElevatedCard({ open(d.uri) }) {
                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(60.dp, 78.dp), Alignment.Center) {
                        thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) } ?: Icon(Ic.doc, null)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(friendly(d.name), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val date = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date(d.date * 1000))
                        Text("$date  •  ${d.size / 1024} ك.ب", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "خيارات") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("مشاركة") }, {
                                menu = false
                                val send = Intent(Intent.ACTION_SEND).setType("application/pdf")
                                    .putExtra(Intent.EXTRA_STREAM, d.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                send.clipData = ClipData.newRawUri("", d.uri)
                                runCatching { ctx.startActivity(Intent.createChooser(send, "مشاركة")) }
                            })
                            DropdownMenuItem({ Text("تعديل") }, { menu = false; edit(d.uri) })
                            DropdownMenuItem({ Text("إعادة تسمية") }, { menu = false; renaming = d })
                            DropdownMenuItem({ Text("حذف") }, { menu = false; deleting = d })
                        }
                    }
                }
            }
        }
    }

    renaming?.let { d ->
        var name by remember(d) { mutableStateOf(d.name.removeSuffix(".pdf")) }
        AlertDialog({ renaming = null }, title = { Text("إعادة تسمية") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                Button({
                    val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.pdf") }
                    runCatching { ctx.contentResolver.update(d.uri, values, null, null) }
                    renaming = null; version++
                }, enabled = name.isNotBlank()) { Text("حفظ") }
            })
    }
    deleting?.let { d ->
        AlertDialog({ deleting = null }, title = { Text("حذف المستند؟") }, text = { Text(d.name) },
            confirmButton = { Button({ runCatching { ctx.contentResolver.delete(d.uri, null, null) }; deleting = null; version++ }) { Text("حذف") } },
            dismissButton = { TextButton({ deleting = null }) { Text("إلغاء") } })
    }
}
