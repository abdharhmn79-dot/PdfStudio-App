@file:OptIn(ExperimentalMaterial3Api::class)
package com.pdfstudio

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.net.Uri
import androidx.activity.compose.*
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.documentscanner.*
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

// slot = x, y, width, height بوحدة النقطة على صفحة A4
private fun slot(x: Int, y: Int, w: Int, h: Int) = intArrayOf(x, y, w, h)

enum class Template(val title: String, val limit: Int, val slots: List<IntArray>) {
    A4("مستند A4", 30, listOf(slot(0, 0, 595, 842))),
    ID("هوية (وجهان)", 2, listOf(slot(176, 480, 243, 153), slot(176, 260, 243, 153))),
    PASSPORT("جواز سفر", 1, listOf(slot(120, 296, 354, 249))),
    TWO("صفحتان في ورقة", 30, listOf(slot(30, 431, 535, 381), slot(30, 30, 535, 381))),
    RECEIPT("إيصال", 10, emptyList())
}

fun decode(c: Context, u: Uri, max: Int) =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val s = minOf(1f, max.toFloat() / maxOf(info.size.width, info.size.height))
        d.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
    }

private fun rotate(c: Context, u: Uri, degrees: Float): Uri {
    val b = decode(c, u, 2600)
    val out = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(degrees) }, true)
    val file = java.io.File(c.cacheDir, "page_${System.nanoTime()}.jpg")
    file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    return Uri.fromFile(file)
}

private fun stamp() = "scan_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

private fun exportPdf(c: Context, uris: List<Uri>, f: Filter, strength: Float, t: Template): Uri = PDDocument().use { doc ->
    uris.chunked(maxOf(1, t.slots.size)).forEach { group ->
        val images = group.map { applyFilter(decode(c, it, 2200), f, strength) }
        val size = if (t.slots.isEmpty()) PDRectangle(226f, 226f * images[0].height / images[0].width)
            else PDRectangle.A4
        val page = PDPage(size)
        doc.addPage(page)
        PDPageContentStream(doc, page).use { cs ->
            images.forEachIndexed { i, b ->
                val s = t.slots.getOrNull(i) ?: intArrayOf(0, 0, size.width.toInt(), size.height.toInt())
                val k = minOf(s[2].toFloat() / b.width, s[3].toFloat() / b.height)
                val w = b.width * k
                val h = b.height * k
                cs.drawImage(JPEGFactory.createFromImage(doc, b, 0.88f), s[0] + (s[2] - w) / 2, s[1] + (s[3] - h) / 2, w, h)
            }
        }
    }
    PdfOps.save(c, stamp() + ".pdf", "application/pdf") { doc.save(it) }
}

@Composable
fun ScanScreen(close: () -> Unit, open: (Uri) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var template by remember { mutableStateOf(Template.A4) }
    var filter by remember { mutableStateOf(Filter.MAGIC) }
    var strength by remember { mutableFloatStateOf(1f) }
    var cropping by remember { mutableStateOf<Uri?>(null) }
    var pages by remember { mutableStateOf(emptyList<Uri>()) }
    var busy by remember { mutableStateOf(false) }
    var ocr by remember { mutableStateOf<String?>(null) }
    ocr?.let { TextResult(it) { ocr = null } }
    BackHandler(onBack = close)
    fun say(m: String) { scope.launch { snack.showSnackbar(m) } }

    val scanner = rememberLauncherForActivityResult(StartIntentSenderForResult()) { r ->
        GmsDocumentScanningResult.fromActivityResultIntent(r.data)?.pages?.let { list ->
            val scanned = list.map { it.imageUri }
            pages = scanned
            scope.launch {
                busy = true
                pages = withContext(Dispatchers.Default) {
                    scanned.map { u -> runCatching { if (Ocr.upsideDown(ctx, u)) rotate(ctx, u, 180f) else u }.getOrDefault(u) }
                }
                busy = false
            }
        }
    }
    fun scan() {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(template.limit)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_BASE)
            .build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(ctx as Activity)
            .addOnSuccessListener { scanner.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { say("تعذّر تشغيل الماسح: ${it.message}") }
    }
    fun export(work: () -> Unit) {
        scope.launch {
            busy = true
            val error = withContext(Dispatchers.Default) { runCatching(work).exceptionOrNull() }
            busy = false
            if (error != null) say("تعذّر الحفظ: ${error.message}")
        }
    }

    val target = cropping
    if (target != null) {
        QuadCrop(target, { cropping = null }) { new -> pages = pages.map { if (it == target) new else it }; cropping = null }
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = { TopAppBar(title = { Text("الماسح الضوئي") }, navigationIcon = { TextButton(close) { Text("رجوع") } }) }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Template.entries) { t ->
                    TemplateCard(t, template == t) { if (template != t) { template = t; pages = emptyList() } }
                }
            }
            if (pages.isEmpty()) EmptyState(Modifier.weight(1f).fillMaxWidth(), Ic.scan, "امسح مستندك",
                "اختر القالب ثم ضع الورقة على سطح داكن بإضاءة جيدة")
            else LazyRow(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(pages) { u ->
                    val preview by produceState<Bitmap?>(null, u, filter, strength) {
                        value = null
                        value = withContext(Dispatchers.Default) { runCatching { applyFilter(decode(ctx, u, 900), filter, strength) }.getOrNull() }
                    }
                    Box(Modifier.fillParentMaxWidth(0.85f).fillParentMaxHeight(), Alignment.Center) {
                        preview?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) } ?: CircularProgressIndicator()
                        Row(Modifier.align(Alignment.BottomCenter), Arrangement.spacedBy(8.dp)) {
                            fun turn(degrees: Float) = export { pages = pages.map { if (it == u) rotate(ctx, it, degrees) else it } }
                            FilledTonalButton({ cropping = u }, enabled = !busy) { Text("قص") }
                            FilledTonalButton({ turn(180f) }, enabled = !busy) { Text("قلب 180°") }
                            FilledTonalIconButton({ turn(90f) }, enabled = !busy) { Icon(Ic.rotate, "تدوير") }
                        }
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (pages.isNotEmpty()) {
                val small by produceState<Bitmap?>(null, pages.first()) {
                    value = withContext(Dispatchers.Default) { runCatching { decode(ctx, pages.first(), 240) }.getOrNull() }
                }
                FilterStrip(small, filter) { filter = it; strength = 1f }
                if (filter != Filter.ORIGINAL) Strength(strength) { strength = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({
                        export {
                            val uri = exportPdf(ctx, pages, filter, strength, template)
                            scope.launch { open(uri) }
                        }
                    }, Modifier.weight(1f), enabled = !busy) { Text("حفظ PDF") }
                    OutlinedButton({
                        export {
                            val name = stamp()
                            pages.forEachIndexed { i, u ->
                                val b = applyFilter(decode(ctx, u, 2200), filter, strength)
                                PdfOps.save(ctx, "${name}_${i + 1}.jpg", "image/jpeg") { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                            }
                            say("تم حفظ الصور في Download/PdfStudio")
                        }
                    }, Modifier.weight(1f), enabled = !busy) { Text("حفظ صور") }
                }
            }
            if (pages.isNotEmpty()) FilledTonalButton({ export { ocr = Ocr.recognize(ctx, pages) } },
                Modifier.fillMaxWidth(), enabled = !busy) { Text("استخراج النص (OCR)") }
            Button({ scan() }, Modifier.fillMaxWidth(), enabled = !busy) {
                Text(if (pages.isEmpty()) "ابدأ المسح" else "مسح من جديد")
            }
        }
    }
}
