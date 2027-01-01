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

enum class Filter(val title: String) {
    ORIGINAL("الأصلي"), MAGIC("✨ سحري"), BW("أبيض وأسود"), GRAY("رمادي"), VIVID("ألوان حيوية"), LIGHT("تفتيح")
}

fun decode(c: Context, u: Uri, max: Int) =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val s = minOf(1f, max.toFloat() / maxOf(info.size.width, info.size.height))
        d.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
    }

// تقدير إضاءة الورقة لإزالة الظلال
private fun background(src: Bitmap): Bitmap {
    val w = maxOf(1, src.width / 24)
    val h = maxOf(1, src.height / 24)
    val small = Bitmap.createScaledBitmap(src, w, h, true)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    for (y in 0 until h) for (x in 0 until w) {
        var r = 1; var g = 1; var b = 1
        for (j in maxOf(0, y - 1)..minOf(h - 1, y + 1)) for (i in maxOf(0, x - 1)..minOf(w - 1, x + 1)) {
            val p = small.getPixel(i, j)
            r = maxOf(r, Color.red(p)); g = maxOf(g, Color.green(p)); b = maxOf(b, Color.blue(p))
        }
        out.setPixel(x, y, Color.rgb(r, g, b))
    }
    return Bitmap.createScaledBitmap(out, src.width, src.height, true)
}

fun applyFilter(src: Bitmap, f: Filter): Bitmap {
    if (f == Filter.ORIGINAL) return src
    val w = src.width
    val out = Bitmap.createBitmap(w, src.height, Bitmap.Config.ARGB_8888)
    val bg = if (f == Filter.MAGIC || f == Filter.BW) background(src) else null
    val row = IntArray(w)
    val light = IntArray(w)
    fun clip(v: Float) = v.toInt().coerceIn(0, 255)
    fun lum(r: Int, g: Int, b: Int) = 0.299f * r + 0.587f * g + 0.114f * b
    for (y in 0 until src.height) {
        src.getPixels(row, 0, w, 0, y, w, 1)
        bg?.getPixels(light, 0, w, 0, y, w, 1)
        for (x in 0 until w) {
            var r = Color.red(row[x]); var g = Color.green(row[x]); var b = Color.blue(row[x])
            if (bg != null) {
                r = minOf(255, r * 255 / maxOf(1, Color.red(light[x])))
                g = minOf(255, g * 255 / maxOf(1, Color.green(light[x])))
                b = minOf(255, b * 255 / maxOf(1, Color.blue(light[x])))
            }
            val l = lum(r, g, b)
            fun boost(v: Int) = clip((v - 128) * 1.35f + 123)
            row[x] = when (f) {
                Filter.MAGIC -> Color.rgb(boost(r), boost(g), boost(b))
                Filter.BW -> clip((l - 180) * 5 + 128).let { Color.rgb(it, it, it) }
                Filter.GRAY -> clip((l - 128) * 1.2f + 135).let { Color.rgb(it, it, it) }
                Filter.VIVID -> {
                    fun v(c: Int) = clip((l + (c - l) * 1.35f - 128) * 1.15f + 128)
                    Color.rgb(v(r), v(g), v(b))
                }
                else -> Color.rgb(clip(r * 1.15f + 20), clip(g * 1.15f + 20), clip(b * 1.15f + 20))
            }
        }
        out.setPixels(row, 0, w, 0, y, w, 1)
    }
    return out
}

private fun stamp() = "scan_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

private fun exportPdf(c: Context, uris: List<Uri>, f: Filter, t: Template): Uri = PDDocument().use { doc ->
    uris.chunked(maxOf(1, t.slots.size)).forEach { group ->
        val images = group.map { applyFilter(decode(c, it, 2200), f) }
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
    var pages by remember { mutableStateOf(emptyList<Uri>()) }
    var busy by remember { mutableStateOf(false) }
    var ocr by remember { mutableStateOf<String?>(null) }
    ocr?.let { TextResult(it) { ocr = null } }
    BackHandler(onBack = close)
    fun say(m: String) { scope.launch { snack.showSnackbar(m) } }

    val scanner = rememberLauncherForActivityResult(StartIntentSenderForResult()) { r ->
        GmsDocumentScanningResult.fromActivityResultIntent(r.data)?.pages?.let { list -> pages = list.map { it.imageUri } }
    }
    fun scan() {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(template.limit)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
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
                    val preview by produceState<Bitmap?>(null, u, filter) {
                        value = null
                        value = withContext(Dispatchers.Default) { runCatching { applyFilter(decode(ctx, u, 900), filter) }.getOrNull() }
                    }
                    Box(Modifier.fillParentMaxWidth(0.85f).fillParentMaxHeight(), Alignment.Center) {
                        preview?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) } ?: CircularProgressIndicator()
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (pages.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(Filter.entries) { f -> FilterChip(filter == f, { filter = f }, { Text(f.title) }) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({
                        export {
                            val uri = exportPdf(ctx, pages, filter, template)
                            scope.launch { open(uri) }
                        }
                    }, Modifier.weight(1f), enabled = !busy) { Text("حفظ PDF") }
                    OutlinedButton({
                        export {
                            val name = stamp()
                            pages.forEachIndexed { i, u ->
                                val b = applyFilter(decode(ctx, u, 2200), filter)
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
