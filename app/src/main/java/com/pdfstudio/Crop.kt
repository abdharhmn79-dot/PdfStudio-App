package com.pdfstudio

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

@Composable
fun CropBox(bitmap: Bitmap, e: Edit, change: (Edit) -> Unit) {
    val current by rememberUpdatedState(e)
    val update by rememberUpdatedState(change)
    Box(Modifier.aspectRatio(bitmap.width.toFloat() / bitmap.height)) {
        Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize().pointerInput(e.src, e.rot) {
            var h = 0; var v = 0
            detectDragGestures(onDragStart = { p ->
                val x = p.x / size.width; val y = p.y / size.height
                h = if (x < (current.l + 1 - current.r) / 2) -1 else 1
                v = if (y < (current.t + 1 - current.b) / 2) -1 else 1
            }) { _, d ->
                val dx = d.x / size.width; val dy = d.y / size.height
                var n = current
                n = if (h < 0) n.copy(l = (n.l + dx).coerceIn(0f, 0.45f)) else n.copy(r = (n.r - dx).coerceIn(0f, 0.45f))
                n = if (v < 0) n.copy(t = (n.t + dy).coerceIn(0f, 0.45f)) else n.copy(b = (n.b - dy).coerceIn(0f, 0.45f))
                update(n)
            }
        }) {
            val a = Offset(size.width * e.l, size.height * e.t)
            val z = Offset(size.width * (1 - e.r), size.height * (1 - e.b))
            val blue = androidx.compose.ui.graphics.Color(0xFF5B3DF5)
            drawRect(blue, a, Size(z.x - a.x, z.y - a.y), style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
            listOf(a, z, Offset(a.x, z.y), Offset(z.x, a.y)).forEach { drawCircle(blue, 10.dp.toPx(), it) }
        }
    }
}

// حدود المحتوى: يسار، أعلى، يمين، أسفل
fun autoCrop(b: Bitmap): FloatArray {
    var l = b.width; var t = b.height; var r = 0; var bottom = 0
    for (y in 0 until b.height step 2) for (x in 0 until b.width step 2) {
        val p = b.getPixel(x, y)
        if (Color.red(p) + Color.green(p) + Color.blue(p) < 660) {
            l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); bottom = maxOf(bottom, y)
        }
    }
    if (r <= l || bottom <= t) return FloatArray(4)
    return floatArrayOf(l.toFloat() / b.width, t.toFloat() / b.height, 1 - r.toFloat() / b.width, 1 - bottom.toFloat() / b.height)
        .map { (it - 0.015f).coerceIn(0f, 0.45f) }.toFloatArray()
}

@Composable
fun PageStrip(doc: PdfDoc, edits: List<Edit>, index: Int, select: (Int) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(edits.size) { i ->
            val src = edits[i].src
            val thumb by produceState<Bitmap?>(null, src) {
                value = withContext(Dispatchers.Default) { runCatching { doc.render(src, 150) }.getOrNull() }
            }
            Box(Modifier.size(52.dp, 70.dp).clickable { select(i) }
                .border(if (i == index) 3.dp else 1.dp, MaterialTheme.colorScheme.primary)) {
                thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().padding(3.dp)) }
                Text("${i + 1}", Modifier.align(Alignment.BottomCenter), color = androidx.compose.ui.graphics.Color.Red)
            }
        }
    }
}
