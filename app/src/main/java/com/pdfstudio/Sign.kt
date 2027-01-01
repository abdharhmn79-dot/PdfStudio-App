@file:OptIn(ExperimentalMaterial3Api::class)
package com.pdfstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.*

// يقص التوقيع إلى حدوده ويحوله إلى صورة بخلفية شفافة
private fun signatureBitmap(strokes: List<List<Offset>>, color: Int): Bitmap {
    val points = strokes.flatten()
    val pad = 10f
    val left = points.minOf { it.x } - pad
    val top = points.minOf { it.y } - pad
    val out = Bitmap.createBitmap((points.maxOf { it.x } - left + pad).toInt(), (points.maxOf { it.y } - top + pad).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.STROKE; strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    strokes.forEach { s ->
        val path = android.graphics.Path()
        path.moveTo(s[0].x - left, s[0].y - top)
        s.forEach { path.lineTo(it.x - left, it.y - top) }
        canvas.drawPath(path, paint)
    }
    return out
}

private fun stamp(c: Context, uri: Uri, index: Int, sign: Bitmap, at: Offset, width: Float): Uri =
    c.contentResolver.openInputStream(uri)!!.use { PDDocument.load(it) }.use { doc ->
        val page = doc.getPage(index)
        val box = page.cropBox
        val k = (page.rotation % 360 + 360) % 360 / 90
        val shownW = if (k % 2 == 1) box.height else box.width
        val shownH = if (k % 2 == 1) box.width else box.height
        val x0 = box.lowerLeftX
        val y0 = box.lowerLeftY
        val turn = when (k) {
            1 -> Matrix(0f, 1f, -1f, 0f, x0 + box.width, y0)
            2 -> Matrix(-1f, 0f, 0f, -1f, x0 + box.width, y0 + box.height)
            3 -> Matrix(0f, -1f, 1f, 0f, x0, y0 + box.height)
            else -> Matrix(1f, 0f, 0f, 1f, x0, y0)
        }
        val w = shownW * width
        val h = w * sign.height / sign.width
        val image = LosslessFactory.createFromImage(doc, sign)
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use {
            it.transform(turn)
            it.drawImage(image, at.x * shownW - w / 2, (1 - at.y) * shownH - h / 2, w, h)
        }
        PdfOps.save(c, "signed_${System.currentTimeMillis()}.pdf", "application/pdf") { doc.save(it) }
    }

@Composable
fun SignScreen(uri: Uri, index: Int, close: () -> Unit, saved: (Uri) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var strokes by remember { mutableStateOf(emptyList<List<Offset>>()) }
    var sign by remember { mutableStateOf<Bitmap?>(null) }
    var blue by remember { mutableStateOf(true) }
    var at by remember { mutableStateOf(Offset(0.5f, 0.8f)) }
    var width by remember { mutableFloatStateOf(0.3f) }
    var busy by remember { mutableStateOf(false) }
    val page by produceState<Bitmap?>(null, uri, index) {
        value = withContext(Dispatchers.Default) {
            runCatching { val d = PdfDoc(ctx, uri); try { d.render(index, 1200) } finally { d.close() } }.getOrNull()
        }
    }
    BackHandler(onBack = close)
    val ink = if (blue) Color(0xFF12308C) else Color.Black

    Scaffold(topBar = { TopAppBar(title = { Text("التوقيع") }, navigationIcon = { TextButton(close) { Text("رجوع") } }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), Arrangement.spacedBy(10.dp)) {
            val ready = sign
            if (ready == null) {
                Text("ارسم توقيعك داخل المربع")
                Canvas(Modifier.fillMaxWidth().height(240.dp).background(Color.White).border(2.dp, Jade)
                    .pointerInput(Unit) {
                        detectDragGestures(onDragStart = { strokes = strokes + listOf(listOf(it)) }) { change, _ ->
                            val p = Offset(change.position.x.coerceIn(0f, size.width.toFloat()), change.position.y.coerceIn(0f, size.height.toFloat()))
                            strokes = strokes.dropLast(1) + listOf(strokes.last() + p)
                        }
                    }) {
                    strokes.forEach { s ->
                        val path = Path().apply { moveTo(s[0].x, s[0].y); s.forEach { lineTo(it.x, it.y) } }
                        drawPath(path, ink, style = Stroke(6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(blue, { blue = true }, { Text("أزرق") })
                    FilterChip(!blue, { blue = false }, { Text("أسود") })
                    TextButton({ strokes = emptyList() }) { Text("مسح") }
                }
                Button({ sign = signatureBitmap(strokes, ink.toArgb()) }, Modifier.fillMaxWidth(), enabled = strokes.isNotEmpty()) {
                    Text("اعتماد التوقيع")
                }
            } else {
                Text("المس الصفحة أو اسحب لتحديد مكان التوقيع")
                Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                    val b = page
                    if (b == null) CircularProgressIndicator()
                    else Canvas(Modifier.aspectRatio(b.width.toFloat() / b.height)
                        .pointerInput(Unit) { detectTapGestures { at = Offset(it.x / size.width, it.y / size.height) } }
                        .pointerInput(Unit) {
                            detectDragGestures { change, _ ->
                                at = Offset((change.position.x / size.width).coerceIn(0f, 1f), (change.position.y / size.height).coerceIn(0f, 1f))
                            }
                        }) {
                        drawImage(b.asImageBitmap(), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                        val w = size.width * width
                        val h = w * ready.height / ready.width
                        drawImage(ready.asImageBitmap(), dstOffset = IntOffset((at.x * size.width - w / 2).toInt(), (at.y * size.height - h / 2).toInt()),
                            dstSize = IntSize(w.toInt(), h.toInt()))
                    }
                }
                Text("الحجم")
                Slider(width, { width = it }, valueRange = 0.1f..0.7f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ sign = null; strokes = emptyList() }) { Text("توقيع جديد") }
                    Button({
                        scope.launch {
                            busy = true
                            withContext(Dispatchers.Default) { runCatching { stamp(ctx, uri, index, ready, at, width) } }
                                .onSuccess(saved).onFailure { Toast.makeText(ctx, "تعذّر الحفظ: ${it.message}", Toast.LENGTH_LONG).show() }
                            busy = false
                        }
                    }, Modifier.weight(1f), enabled = !busy) { Text("حفظ المستند الموقّع") }
                }
            }
        }
    }
}
