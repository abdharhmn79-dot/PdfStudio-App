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

@Composable
fun Shell(scan: () -> Unit, edit: (Uri) -> Unit, photo: () -> Unit, open: (Uri) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    BackHandler(tab == 1) { tab = 0 }
    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.Home, null) }, label = { Text("مستنداتي") })
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Default.Build, null) }, label = { Text("الأدوات") })
            }
        },
        floatingActionButton = {
            if (tab == 0) ExtendedFloatingActionButton(scan, containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary) { Text("📷  مسح جديد", fontWeight = FontWeight.Bold) }
        }
    ) { pad ->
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

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 90.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                shape = MaterialTheme.shapes.extraLarge, placeholder = { Text("ابحث في مستنداتك") },
                leadingIcon = { Icon(Icons.Default.Search, null) })
        }
        item {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                listOf(Triple("📷", "مسح", scan), Triple("🪪", "صور رسمية", photo), Triple("🧰", "كل الأدوات", tools))
                    .forEach { (icon, title, action) ->
                        Column(Modifier.clickable { action() }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                                Text(icon, Modifier.padding(16.dp), fontSize = 26.sp)
                            }
                            Text(title, fontSize = 13.sp)
                        }
                    }
            }
        }
        item { Text("المستندات (${shown.size})", fontWeight = FontWeight.Bold, fontSize = 18.sp) }
        if (shown.isEmpty()) item { Text("لا توجد مستندات بعد. اضغط «مسح جديد» لتبدأ.", Modifier.padding(24.dp)) }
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
                        thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) } ?: Text("📄", fontSize = 30.sp)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(d.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val date = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date(d.date * 1000))
                        Text("$date  •  ${d.size / 1024} KB", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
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
