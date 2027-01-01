@file:OptIn(ExperimentalMaterial3Api::class)
package com.pdfstudio

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.GetContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.*
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions

// المقاسات بالملليمتر
enum class PhotoSize(val title: String, val w: Int, val h: Int) {
    P35("3.5×4.5", 35, 45), P34("3×4", 30, 40), P46("4×6", 40, 60), P55("5.1×5.1", 51, 51)
}
enum class Paper(val title: String, val w: Int, val h: Int) {
    A4("A4", 210, 297), A5("A5", 148, 210), A6("A6", 105, 148), PHOTO("10×15", 102, 152), LETTER("Letter", 216, 279)
}

private class Sheet(val pw: Int, val ph: Int, val cols: Int, val rows: Int)
private fun layout(p: Paper, s: PhotoSize): Sheet {
    fun fit(w: Int, h: Int) = Sheet(w, h, (w - 10 + 2) / (s.w + 2), (h - 10 + 2) / (s.h + 2))
    val a = fit(p.w, p.h)
    val b = fit(p.h, p.w)
    return if (b.cols * b.rows > a.cols * a.rows) b else a
}

private fun whiten(src: Bitmap): Bitmap {
    val segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build())
    try {
        val mask = Tasks.await(segmenter.process(InputImage.fromBitmap(src, 0)))
        val buffer = mask.buffer.also { it.rewind() }
        val px = IntArray(src.width * src.height)
        src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
        for (i in px.indices) {
            val a = ((buffer.float - 0.3f) / 0.5f).coerceIn(0f, 1f)
            fun mix(c: Int) = (c * a + 255 * (1 - a)).toInt()
            px[i] = Color.rgb(mix(Color.red(px[i])), mix(Color.green(px[i])), mix(Color.blue(px[i])))
        }
        return Bitmap.createBitmap(px, src.width, src.height, Bitmap.Config.ARGB_8888)
    } finally { segmenter.close() }
}

private fun frame(src: Bitmap, s: PhotoSize, zoom: Float, x: Float, y: Float): Bitmap {
    val ratio = s.w.toFloat() / s.h
    val w = (minOf(src.width.toFloat(), src.height * ratio) / zoom).toInt().coerceAtLeast(1)
    val h = (w / ratio).toInt().coerceIn(1, src.height)
    return Bitmap.createBitmap(src, ((src.width - w) * x).toInt(), ((src.height - h) * y).toInt(), w, h)
}

private fun saveSheet(c: Context, photo: Bitmap, s: PhotoSize, p: Paper, copies: Int): Uri = PDDocument().use { doc ->
    val mm = 72f / 25.4f
    val sheet = layout(p, s)
    val page = PDPage(PDRectangle(sheet.pw * mm, sheet.ph * mm))
    doc.addPage(page)
    val image = JPEGFactory.createFromImage(doc, photo, 0.95f)
    val left = (sheet.pw - sheet.cols * (s.w + 2) + 2) / 2f
    PDPageContentStream(doc, page).use { cs ->
        cs.setStrokingColor(180, 180, 180)
        cs.setLineWidth(0.3f)
        for (i in 0 until copies) {
            val x = (left + (i % sheet.cols) * (s.w + 2)) * mm
            val y = (sheet.ph - 5 - s.h - (i / sheet.cols) * (s.h + 2)) * mm
            cs.drawImage(image, x, y, s.w * mm, s.h * mm)
            cs.addRect(x, y, s.w * mm, s.h * mm)
            cs.stroke()
        }
    }
    PdfOps.save(c, "photos_${System.currentTimeMillis()}.pdf", "application/pdf") { doc.save(it) }
}

@Composable
fun PhotoScreen(close: () -> Unit, saved: (Uri) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var images by remember { mutableStateOf<Pair<Bitmap, Bitmap>?>(null) }
    var white by remember { mutableStateOf(true) }
    var size by remember { mutableStateOf(PhotoSize.P35) }
    var paper by remember { mutableStateOf(Paper.A4) }
    var wanted by remember { mutableIntStateOf(100) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var x by remember { mutableFloatStateOf(0.5f) }
    var y by remember { mutableFloatStateOf(0.3f) }
    var busy by remember { mutableStateOf(false) }
    BackHandler(onBack = close)
    fun say(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()
    val picker = rememberLauncherForActivityResult(GetContent()) { u ->
        if (u != null) scope.launch {
            busy = true
            withContext(Dispatchers.Default) { runCatching { decode(ctx, u, 1600).let { it to whiten(it) } } }
                .onSuccess { images = it }.onFailure { say("تعذّرت معالجة الصورة: ${it.message}") }
            busy = false
        }
    }
    val max = layout(paper, size).let { it.cols * it.rows }
    val copies = wanted.coerceIn(1, max)
    val photo = images?.let { frame(if (white) it.second else it.first, size, zoom, x, y) }

    Scaffold(topBar = { TopAppBar(title = { Text("صور المعاملات") }, navigationIcon = { TextButton(close) { Text("رجوع") } }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            Button({ picker.launch("image/*") }, enabled = !busy) { Text("🖼️ اختر صورة شخصية") }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(PhotoSize.entries) { s -> FilterChip(size == s, { size = s }, { Text(s.title + " سم") }) }
            }
            if (photo != null) {
                Image(photo.asImageBitmap(), null, Modifier.height(260.dp).border(1.dp, MaterialTheme.colorScheme.outline))
                Row(verticalAlignment = Alignment.CenterVertically) { Text("خلفية بيضاء "); Switch(white, { white = it }) }
                Text("التكبير"); Slider(zoom, { zoom = it }, valueRange = 1f..3f)
                Text("الموضع الأفقي"); Slider(x, { x = it })
                Text("الموضع العمودي"); Slider(y, { y = it })
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(Paper.entries) { p -> FilterChip(paper == p, { paper = p }, { Text(p.title) }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ wanted = (copies - 1).coerceAtLeast(1) }) { Text("➖") }
                    Text("$copies نسخة (الأقصى $max)")
                    TextButton({ wanted = copies + 1 }) { Text("➕") }
                }
                Button({
                    scope.launch {
                        busy = true
                        withContext(Dispatchers.Default) { runCatching { saveSheet(ctx, photo, size, paper, copies) } }
                            .onSuccess(saved).onFailure { say("تعذّر الحفظ: ${it.message}") }
                        busy = false
                    }
                }, Modifier.fillMaxWidth(), enabled = !busy) { Text("حفظ ورقة الطباعة PDF") }
            }
        }
    }
}
