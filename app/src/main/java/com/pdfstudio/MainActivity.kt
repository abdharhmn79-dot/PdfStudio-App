@file:OptIn(ExperimentalMaterial3Api::class)
package com.pdfstudio

import android.content.*
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.*
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.*

private val PDF = arrayOf("application/pdf")

enum class Tool(val title: String, val icon: String, val ask: String? = null, val multi: Boolean = false) {
    OCR("التعرف على النص", "🔎"),
    MERGE("دمج الملفات", "🧩", multi = true),
    EXTRACT("استخراج صفحات", "✂️", "الصفحات، مثل 1-3,5"),
    DELETE("حذف صفحات", "🗑️", "الصفحات، مثل 2,4-6"),
    ROTATE("تدوير 90°", "🔄"),
    IMG2PDF("صور إلى PDF", "🖼️", multi = true),
    PDF2IMG("PDF إلى صور", "📸"),
    LOCK("قفل بكلمة سر", "🔒", "كلمة السر الجديدة"),
    UNLOCK("فك القفل", "🔓", "كلمة السر الحالية"),
    MARK("علامة مائية", "💧", "نص العلامة"),
    TEXT("استخراج النص", "📝")
}

class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<Uri?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val report = java.io.File(filesDir, "crash.txt")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { report.writeText(error.stackTraceToString().take(4000)) }
            previous?.uncaughtException(thread, error)
        }
        val lastCrash = if (report.exists()) report.readText().also { report.delete() } else null
        PDFBoxResourceLoader.init(applicationContext)
        incoming = intent?.data
        setContent {
            AppTheme {
                var crash by remember { mutableStateOf(lastCrash) }
                crash?.let { text ->
                    AlertDialog({ crash = null }, title = { Text("توقف التطبيق في المرة السابقة") },
                        text = { Text(text.take(700)) },
                        confirmButton = {
                            Button({
                                val clip = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clip.setPrimaryClip(ClipData.newPlainText("crash", text))
                                crash = null
                            }) { Text("نسخ التقرير") }
                        },
                        dismissButton = { TextButton({ crash = null }) { Text("إغلاق") } })
                }
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    val uri = incoming
                    var scanning by remember { mutableStateOf(false) }
                    var editing by remember { mutableStateOf<Uri?>(null) }
                    var photos by remember { mutableStateOf(false) }
                    val target = editing
                    if (target != null) Editor(target, { editing = null }) { editing = null; incoming = it }
                    else if (uri != null) Viewer(uri, { editing = uri }, { incoming = it }) { incoming = null }
                    else if (photos) PhotoScreen({ photos = false }) { incoming = it }
                    else if (scanning) ScanScreen({ scanning = false }) { incoming = it }
                    else Shell({ scanning = true }, { editing = it }, { photos = true }) { incoming = it }
                }
            }
        }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); incoming = intent.data }
}

private fun fileName(c: Context, u: Uri) = runCatching {
    c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)!!
        .use { it.moveToFirst(); it.getString(0) }
}.getOrDefault("ملف PDF")

@Composable
fun Home(scan: () -> Unit, edit: (Uri) -> Unit, photo: () -> Unit, open: (Uri) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("app", Context.MODE_PRIVATE) }
    val recent = remember { prefs.getString("recent", "")!!.split("\n").filter { it.isNotEmpty() } }
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var tool by remember { mutableStateOf<Tool?>(null) }
    var files by remember { mutableStateOf(emptyList<Uri>()) }
    var asking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    var ocr by remember { mutableStateOf<String?>(null) }
    ocr?.let { TextResult(it) { ocr = null } }

    fun run(input: String) {
        val t = tool ?: return
        scope.launch {
            busy = true
            if (t == Tool.OCR) {
                val result = withContext(Dispatchers.Default) { runCatching { Ocr.recognize(ctx, files) } }
                busy = false
                result.onSuccess { ocr = it }.onFailure { snack.showSnackbar("تعذّر التعرف: ${it.message}") }
                return@launch
            }
            val msg = withContext(Dispatchers.IO) {
                runCatching { PdfOps.run(ctx, t, files, input) }.getOrElse { "تعذّر التنفيذ: ${it.message}" }
            }
            busy = false
            snack.showSnackbar(msg)
        }
    }
    fun received(uris: List<Uri>) {
        if (uris.isEmpty()) return
        files = uris
        if (tool?.ask == null) run("") else asking = true
    }
    val one = rememberLauncherForActivityResult(OpenDocument()) { received(listOfNotNull(it)) }
    val many = rememberLauncherForActivityResult(OpenMultipleDocuments()) { received(it) }
    val viewer = rememberLauncherForActivityResult(OpenDocument()) { u ->
        if (u != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val list = (listOf(u.toString()) + recent).distinct().take(10)
            prefs.edit().putString("recent", list.joinToString("\n")).apply()
            open(u)
        }
    }

    var cropping by remember { mutableStateOf<Uri?>(null) }
    val imagePicker = rememberLauncherForActivityResult(OpenDocument()) { cropping = it }
    cropping?.let { source ->
        androidx.compose.ui.window.Dialog({ cropping = null },
            androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            QuadCrop(source, { cropping = null }) { result ->
                cropping = null
                scope.launch {
                    busy = true
                    val message = withContext(Dispatchers.IO) {
                        runCatching {
                            ctx.contentResolver.openInputStream(result)!!.use { input ->
                                PdfOps.save(ctx, "crop_${System.currentTimeMillis()}.jpg", "image/jpeg") { input.copyTo(it) }
                            }
                            PdfOps.run(ctx, Tool.IMG2PDF, listOf(result), "")
                            "حُفظت الصورة وملف PDF في Download/PdfStudio"
                        }.getOrElse { "تعذّر الحفظ: ${it.message}" }
                    }
                    busy = false
                    snack.showSnackbar(message)
                }
            }
        }
    }
    val editPicker = rememberLauncherForActivityResult(OpenDocument()) { u -> if (u != null) edit(u) }

    fun pick(t: Tool) {
        if (busy) return
        tool = t
        val mime = when (t) {
            Tool.IMG2PDF -> arrayOf("image/*")
            Tool.OCR -> arrayOf("application/pdf", "image/*")
            else -> PDF
        }
        if (t.multi) many.launch(mime) else one.launch(mime)
    }
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), snackbarHost = { SnackbarHost(snack) }) { pad ->
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            fun header(name: String) = item(span = { GridItemSpan(maxLineSpan) }) {
                Text(name, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            }
            fun section(name: String, color: Color, tools: List<Tool>) {
                header(name)
                items(tools) { t -> Tile(t.art, color, t.title) { pick(t) } }
            }
            if (busy) item(span = { GridItemSpan(maxLineSpan) }) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            header("الاستوديو")
            item { Tile(Ic.scan, Jade, "الماسح الضوئي", scan) }
            item { Tile(Ic.edit, Violet, "محرر PDF") { editPicker.launch(PDF) } }
            item { Tile(Ic.id, Coral, "صور المعاملات", photo) }
            item { Tile(Ic.cut, Jade, "قص صورة مستند") { imagePicker.launch(arrayOf("image/*")) } }
            section("الصفحات", Violet, listOf(Tool.MERGE, Tool.EXTRACT, Tool.DELETE, Tool.ROTATE))
            section("التحويل", Coral, listOf(Tool.IMG2PDF, Tool.PDF2IMG, Tool.OCR))
            section("الحماية", Amber, listOf(Tool.LOCK, Tool.UNLOCK, Tool.MARK))
        }
    }

    if (asking) {
        var value by remember { mutableStateOf("") }
        val secret = tool == Tool.LOCK || tool == Tool.UNLOCK
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(tool!!.title) },
            text = {
                OutlinedTextField(value, { value = it }, label = { Text(tool!!.ask!!) }, singleLine = true,
                    visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
            },
            confirmButton = { Button({ asking = false; run(value) }) { Text("تنفيذ") } },
            dismissButton = { TextButton({ asking = false }) { Text("إلغاء") } }
        )
    }
}

@Composable
fun Viewer(uri: Uri, edit: () -> Unit, signed: (Uri) -> Unit, close: () -> Unit) {
    val ctx = LocalContext.current
    val result = remember(uri) { runCatching { PdfDoc(ctx, uri) } }
    val doc = result.getOrNull()
    DisposableEffect(uri) { onDispose { doc?.close() } }
    var signing by remember { mutableStateOf<Int?>(null) }
    val signPage = signing
    if (signPage != null) {
        SignScreen(uri, signPage, { signing = null }) { signing = null; signed(it) }
        return
    }
    BackHandler(onBack = close)
    var night by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    val list = rememberLazyListState()
    val width = LocalConfiguration.current.screenWidthDp.dp
    val invert = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        -1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)))

    Scaffold(topBar = {
        TopAppBar(
            navigationIcon = { TextButton(close) { Text("رجوع") } },
            title = { if (doc != null) Text("${list.firstVisibleItemIndex + 1} / ${doc.count}") },
            actions = {
                IconButton(edit) { Icon(Ic.edit, "تعديل") }
                TextButton({ signing = list.firstVisibleItemIndex }, enabled = doc != null) { Text("توقيع") }
                TextButton({ zoom = if (zoom >= 2f) 1f else zoom + 0.5f }) { Text("${zoom}x") }
                IconButton({ night = !night }) { Icon(Ic.moon, "ليلي") }
                TextButton({
                    val send = Intent(Intent.ACTION_SEND).setType("application/pdf")
                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri("", uri)
                    runCatching { ctx.startActivity(Intent.createChooser(send, "مشاركة")) }
                }) { Icon(Ic.share, "مشاركة") }
            })
    }) { pad ->
        if (doc == null) Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) {
            Text("تعذّر فتح الملف. إن كان محمياً فاستخدم «فك القفل» أولاً.", Modifier.padding(24.dp))
        } else Box(Modifier.fillMaxSize().padding(pad).horizontalScroll(rememberScrollState())) {
            LazyColumn(Modifier.width(width * zoom).fillMaxHeight(), list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(doc.count) { i ->
                    val bitmap by produceState<Bitmap?>(null, uri, i) {
                        value = withContext(Dispatchers.IO) { runCatching { doc.render(i, 1400) }.getOrNull() }
                    }
                    val b = bitmap
                    if (b == null) Box(Modifier.fillMaxWidth().height(480.dp), Alignment.Center) { CircularProgressIndicator() }
                    else Image(b.asImageBitmap(), null, Modifier.fillMaxWidth(),
                        contentScale = androidx.compose.ui.layout.ContentScale.FillWidth,
                        colorFilter = if (night) invert else null)
                }
            }
        }
    }
}
