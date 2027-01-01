@file:OptIn(ExperimentalMaterial3Api::class)
package com.pdfstudio

import android.graphics.Canvas
import android.graphics.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.GetContent
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory

enum class PhotoSize(val title: String, val w: Int, val h: Int) {
    P35("3.5×4.5", 35, 45), P34("3×4", 30, 40), P46("4×6", 40, 60), P55("5.1×5.1", 51, 51)
}
enum class Paper(val title: String, val w: Int, val h: Int) {
    A4("A4", 210, 297), A5("A5", 148, 210), A6("A6", 105, 148), PHOTO("10×15", 102, 152), LETTER("Letter", 216, 279)
}
enum class Back(val title: String, val color: Int?) {
    WHITE("أبيض", -1), BLUE("أزرق فاتح", 0xFFBFD9F2.toInt()), GRAY("رمادي", 0xFFE6E6E6.toInt()),
    RED("أحمر", 0xFFC62828.toInt()), NONE("الأصلية", null)
}
private data class Framing(val cx: Float, val cy: Float, val h: Float)
private class Person(val original: Bitmap, val cut: Bitmap, val auto: Framing, val face: Boolean)
private class Sheet(val pw: Int, val ph: Int, val cols: Int, val rows: Int)

private fun layout(p: Paper, s: PhotoSize): Sheet {
    fun fit(w: Int, h: Int) = Sheet(w, h, (w - 8) / (s.w + 2), (h - 8) / (s.h + 2))
    val a = fit(p.w, p.h); val b = fit(p.h, p.w)
    return if (b.cols * b.rows > a.cols * a.rows) b else a
}
enum class Guide(val title: String) { MARKS("علامات قص"), FRAME("إطار"), BOTH("الاثنان"), NONE("بدون") }

// خطوط قصيرة في الهوامش على امتداد كل خط قص: x1, y1, x2, y2 بالملليمتر
private fun marks(g: Sheet, s: PhotoSize, n: Int): List<FloatArray> {
    val all = spots(g, s, n)
    val xs = all.flatMap { listOf(it.first, it.first + s.w) }
    val ys = all.flatMap { listOf(it.second, it.second + s.h) }
    val left = xs.min(); val right = xs.max(); val top = ys.min(); val bottom = ys.max()
    return xs.distinct().flatMap { listOf(floatArrayOf(it, top - 4.5f, it, top - 0.8f), floatArrayOf(it, bottom + 0.8f, it, bottom + 4.5f)) } +
        ys.distinct().flatMap { listOf(floatArrayOf(left - 4.5f, it, left - 0.8f, it), floatArrayOf(right + 0.8f, it, right + 4.5f, it)) }
}

private fun spots(g: Sheet, s: PhotoSize, n: Int): List<Pair<Float, Float>> {
    val rows = (n + g.cols - 1) / g.cols
    val left = (g.pw - g.cols * (s.w + 2) + 2) / 2f
    val top = (g.ph - rows * (s.h + 2) + 2) / 2f
    return List(n) { (left + it % g.cols * (s.w + 2)) to (top + it / g.cols * (s.h + 2)) }
}

private fun mean(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
    fun pass(a: FloatArray, n: Int, lines: Int, step: Int, stride: Int): FloatArray {
        val out = FloatArray(a.size)
        for (line in 0 until lines) {
            val base = line * stride
            var sum = 0f; var count = 0
            for (i in 0..minOf(r, n - 1)) { sum += a[base + i * step]; count++ }
            for (i in 0 until n) {
                out[base + i * step] = sum / count
                if (i + r + 1 < n) { sum += a[base + (i + r + 1) * step]; count++ }
                if (i - r >= 0) { sum -= a[base + (i - r) * step]; count-- }
            }
        }
        return out
    }
    return pass(pass(src, w, h, 1, w), h, w, w, 1)
}

// تنعيم حواف القناع بمرشح موجَّه بالصورة للحفاظ على تفاصيل الشعر
private fun cutout(src: Bitmap): Bitmap {
    val w = src.width; val h = src.height
    val segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build())
    val mask = try {
        val m = Tasks.await(segmenter.process(InputImage.fromBitmap(src, 0)))
        val buffer = m.buffer.also { it.rewind() }
        FloatArray(w * h) { buffer.float }
    } finally { segmenter.close() }
    val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
    val g = FloatArray(w * h) { (Color.red(px[it]) + Color.green(px[it]) + Color.blue(px[it])) / 765f }
    val mg = mean(g, w, h, 8); val mm = mean(mask, w, h, 8)
    val gm = mean(FloatArray(w * h) { g[it] * mask[it] }, w, h, 8)
    val gg = mean(FloatArray(w * h) { g[it] * g[it] }, w, h, 8)
    val a = FloatArray(w * h) { (gm[it] - mg[it] * mm[it]) / (gg[it] - mg[it] * mg[it] + 0.0004f) }
    val b = FloatArray(w * h) { mm[it] - a[it] * mg[it] }
    val ma = mean(a, w, h, 8); val mb = mean(b, w, h, 8)
    for (i in px.indices) {
        val alpha = (((ma[i] * g[i] + mb[i]) - 0.5f) * 1.8f + 0.5f).coerceIn(0f, 1f)
        px[i] = (px[i] and 0xFFFFFF) or ((alpha * 255).toInt() shl 24)
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}

private fun prepare(c: Context, u: Uri): Person {
    val src = decode(c, u, 1400)
    val detector = FaceDetection.getClient()
    val face = try {
        Tasks.await(detector.process(InputImage.fromBitmap(src, 0))).maxByOrNull { it.boundingBox.width() }?.boundingBox
    } finally { detector.close() }
    val auto = if (face == null) Framing(src.width / 2f, src.height / 2f, src.height.toFloat()) else {
        val h = face.height() * 1.8f
        Framing(face.exactCenterX(), face.top - 0.25f * face.height() - 0.09f * h + h / 2, h)
    }
    return Person(src, cutout(src), auto, face != null)
}

private fun render(p: Person, s: PhotoSize, f: Framing, back: Back, light: Float, contrast: Float, angle: Float, sat: Float, warm: Float): Bitmap {
    val outH = s.h * 600 * 10 / 254
    val outW = s.w * 600 * 10 / 254
    val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(back.color ?: Color.WHITE)
    val k = outH / f.h
    val m = Matrix().apply { postTranslate(-f.cx, -f.cy); postRotate(angle); postScale(k, k); postTranslate(outW / 2f, outH / 2f) }
    val shift = 128 * (1 - contrast) + light
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        val matrix = ColorMatrix().apply { setSaturation(sat) }
        matrix.postConcat(ColorMatrix(floatArrayOf(
            contrast, 0f, 0f, 0f, shift + warm, 0f, contrast, 0f, 0f, shift, 0f, 0f, contrast, 0f, shift - warm, 0f, 0f, 0f, 1f, 0f)))
        colorFilter = ColorMatrixColorFilter(matrix)
    }
    canvas.drawBitmap(if (back.color == null) p.original else p.cut, m, paint)
    return out
}

private fun sheetImage(photo: Bitmap, s: PhotoSize, p: Paper, n: Int, dpi: Int, guide: Guide): Bitmap {
    val g = layout(p, s); val k = dpi / 25.4f
    val out = Bitmap.createBitmap((g.pw * k).toInt(), (g.ph * k).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out).apply { drawColor(Color.WHITE) }
    val line = Paint().apply { style = Paint.Style.STROKE; color = Color.LTGRAY }
    spots(g, s, n).forEach { (x, y) ->
        val r = RectF(x * k, y * k, (x + s.w) * k, (y + s.h) * k)
        canvas.drawBitmap(photo, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
        if (guide == Guide.FRAME || guide == Guide.BOTH) canvas.drawRect(r, line)
    }
    if (guide == Guide.MARKS || guide == Guide.BOTH) {
        val mark = Paint().apply { color = Color.BLACK; strokeWidth = maxOf(1f, 0.2f * k) }
        marks(g, s, n).forEach { canvas.drawLine(it[0] * k, it[1] * k, it[2] * k, it[3] * k, mark) }
    }
    return out
}

private fun savePdf(c: Context, photo: Bitmap, s: PhotoSize, p: Paper, n: Int, guide: Guide): Uri = PDDocument().use { doc ->
    val mm = 72f / 25.4f
    val g = layout(p, s)
    val page = PDPage(PDRectangle(g.pw * mm, g.ph * mm))
    doc.addPage(page)
    val image = JPEGFactory.createFromImage(doc, photo, 0.95f)
    PDPageContentStream(doc, page).use { cs ->
        cs.setStrokingColor(180, 180, 180)
        cs.setLineWidth(0.3f)
        spots(g, s, n).forEach { (x, y) ->
            cs.drawImage(image, x * mm, (g.ph - y - s.h) * mm, s.w * mm, s.h * mm)
            if (guide == Guide.FRAME || guide == Guide.BOTH) {
                cs.addRect(x * mm, (g.ph - y - s.h) * mm, s.w * mm, s.h * mm)
                cs.stroke()
            }
        }
        if (guide == Guide.MARKS || guide == Guide.BOTH) {
            cs.setStrokingColor(0, 0, 0)
            marks(g, s, n).forEach { cs.moveTo(it[0] * mm, (g.ph - it[1]) * mm); cs.lineTo(it[2] * mm, (g.ph - it[3]) * mm); cs.stroke() }
        }
    }
    PdfOps.save(c, "photos_${System.currentTimeMillis()}.pdf", "application/pdf") { doc.save(it) }
}

@Composable
private fun <T> Chips(all: List<T>, chosen: T, title: (T) -> String, pick: (T) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(all) { FilterChip(it == chosen, { pick(it) }, { Text(title(it)) }) }
    }
}

@Composable
fun PhotoScreen(close: () -> Unit, saved: (Uri) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var person by remember { mutableStateOf<Person?>(null) }
    var framing by remember { mutableStateOf(Framing(0f, 0f, 1f)) }
    var size by remember { mutableStateOf(PhotoSize.P35) }
    var paper by remember { mutableStateOf(Paper.PHOTO) }
    var back by remember { mutableStateOf(Back.WHITE) }
    var light by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(1f) }
    var wanted by remember { mutableIntStateOf(100) }
    var busy by remember { mutableStateOf(false) }
    var angle by remember { mutableFloatStateOf(0f) }
    var sat by remember { mutableFloatStateOf(1f) }
    var warm by remember { mutableFloatStateOf(0f) }
    var tab by remember { mutableIntStateOf(0) }
    var guide by remember { mutableStateOf(Guide.MARKS) }
    var camera by remember { mutableStateOf(false) }
    BackHandler(onBack = close)
    fun say(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()
    fun <T> work(job: () -> T, done: (T) -> Unit) {
        scope.launch {
            busy = true
            withContext(Dispatchers.Default) { runCatching(job) }.onSuccess(done).onFailure { say("خطأ: ${it.message}") }
            busy = false
        }
    }
    fun load(u: Uri) = work({ prepare(ctx, u) }) {
        person = it; framing = it.auto; angle = 0f
        if (!it.face) say("لم يُكتشف وجه، اضبط الصورة يدوياً")
    }
    val picker = rememberLauncherForActivityResult(GetContent()) { u -> if (u != null) load(u) }
    if (camera) {
        CameraCapture({ camera = false }) { camera = false; load(it) }
        return
    }
    val max = layout(paper, size).let { it.cols * it.rows }
    val n = wanted.coerceIn(1, max)
    val p = person
    val photo = remember(p, framing, size, back, light, contrast, angle, sat, warm) { p?.let { render(it, size, framing, back, light, contrast, angle, sat, warm) } }

    Scaffold(topBar = { TopAppBar(title = { Text("استوديو صور المعاملات") }, navigationIcon = { TextButton(close) { Text("رجوع") } }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            if (photo != null) {
                // المعاينة خارج منطقة التمرير حتى لا تتعارض مع السحب
                Image(photo.asImageBitmap(), null, Modifier.height(240.dp).aspectRatio(size.w.toFloat() / size.h)
                    .border(1.dp, MaterialTheme.colorScheme.outline)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val k = framing.h / this.size.height
                            framing = Framing(framing.cx - pan.x * k, framing.cy - pan.y * k, framing.h / zoom)
                        }
                    }
                    .drawWithContent {
                        drawContent()
                        val w = this.size.height * 0.52f
                        drawOval(androidx.compose.ui.graphics.Color(0x990E9F85),
                            Offset((this.size.width - w) / 2, this.size.height * 0.09f), Size(w, this.size.height * 0.72f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ camera = true }, enabled = !busy) { Text("التقط صورة") }
                OutlinedButton({ picker.launch("image/*") }, enabled = !busy) { Text("من المعرض") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (photo == null || p == null) EmptyState(Modifier.weight(1f).fillMaxWidth(), Ic.id, "صورة رسمية بثوانٍ",
                "التقط بالكاميرا الموجهة أو اختر من المعرض")
            else {
                TabRow(tab) {
                    listOf("الإطار", "الخلفية", "الألوان", "الطباعة").forEachIndexed { i, name ->
                        Tab(tab == i, { tab = i }, text = { Text(name) })
                    }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    when (tab) {
                        0 -> {
                            Chips(PhotoSize.entries, size, { it.title + " سم" }) { size = it }
                            Adjust("استقامة", angle, -15f..15f, 0f) { angle = it }
                            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                                Tile(Ic.scan, Jade, "تلقائي") { framing = p.auto; angle = 0f }
                                Tile(Ic.image, Violet, "تكبير") { framing = framing.copy(h = framing.h / 1.04f) }
                                Tile(Ic.grid, Violet, "تصغير") { framing = framing.copy(h = framing.h * 1.04f) }
                                Tile(Ic.back, Coral, "يمين") { framing = framing.copy(cx = framing.cx - framing.h * 0.01f) }
                                Tile(Ic.next, Coral, "يسار") { framing = framing.copy(cx = framing.cx + framing.h * 0.01f) }
                            }
                        }
                        1 -> Chips(Back.entries, back, { it.title }) { back = it }
                        2 -> {
                            Adjust("الإضاءة", light, -40f..40f, 0f) { light = it }
                            Adjust("التباين", contrast, 0.8f..1.3f, 1f) { contrast = it }
                            Adjust("التشبع", sat, 0f..1.6f, 1f) { sat = it }
                            Adjust("الدفء", warm, -20f..20f, 0f) { warm = it }
                        }
                        else -> {
                            Chips(Paper.entries, paper, { it.title }) { paper = it }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton({ wanted = (n - 1).coerceAtLeast(1) }) { Text("➖") }
                                Text("$n نسخة من $max")
                                TextButton({ wanted = n + 1 }) { Text("➕") }
                            }
                            Chips(Guide.entries, guide, { it.title }) { guide = it }
                            val sheet = remember(photo, paper, n, guide) { sheetImage(photo, size, paper, n, 100, guide) }
                            Image(sheet.asImageBitmap(), null, Modifier.height(220.dp).border(1.dp, MaterialTheme.colorScheme.outline))
                            Button({ work({ savePdf(ctx, photo, size, paper, n, guide) }, saved) }, Modifier.fillMaxWidth(), enabled = !busy) {
                                Text("حفظ ورقة الطباعة PDF")
                            }
                            OutlinedButton({
                                work({
                                    listOf("sheet" to sheetImage(photo, size, paper, n, 300, guide), "photo" to photo).forEach { (name, b) ->
                                        PdfOps.save(ctx, "${name}_${System.currentTimeMillis()}.jpg", "image/jpeg") { b.compress(Bitmap.CompressFormat.JPEG, 97, it) }
                                    }
                                }) { say("حُفظت الصور في Download/PdfStudio") }
                            }, Modifier.fillMaxWidth(), enabled = !busy) { Text("حفظ صور JPG عالية الدقة") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Adjust(name: String, value: Float, range: ClosedFloatingPointRange<Float>, default: Float, set: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.width(72.dp))
        Slider(value, set, Modifier.weight(1f), valueRange = range)
        IconButton({ set(default) }) { Icon(Ic.undo, "إعادة") }
    }
}
