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
            var h = 0; var v = 0; var move = false
            detectDragGestures(onDragStart = { p ->
                val x = p.x / size.width; val y = p.y / size.height
                val right = 1 - current.r; val bottom = 1 - current.b
                h = if (kotlin.math.abs(x - current.l) < 0.12f) -1 else if (kotlin.math.abs(x - right) < 0.12f) 1 else 0
                v = if (kotlin.math.abs(y - current.t) < 0.1f) -1 else if (kotlin.math.abs(y - bottom) < 0.1f) 1 else 0
                move = h == 0 && v == 0 && x > current.l && x < right && y > current.t && y < bottom
            }) { _, d ->
                val dx = d.x / size.width; val dy = d.y / size.height
                var n = current
                if (move) {
                    val mx = dx.coerceIn(-n.l, n.r); val my = dy.coerceIn(-n.t, n.b)
                    n = n.copy(l = n.l + mx, r = n.r - mx, t = n.t + my, b = n.b - my)
                }
                if (h < 0) n = n.copy(l = (n.l + dx).coerceIn(0f, 0.9f - n.r))
                if (h > 0) n = n.copy(r = (n.r - dx).coerceIn(0f, 0.9f - n.l))
                if (v < 0) n = n.copy(t = (n.t + dy).coerceIn(0f, 0.9f - n.b))
                if (v > 0) n = n.copy(b = (n.b - dy).coerceIn(0f, 0.9f - n.t))
                update(n)
            }
        }) {
            val left = size.width * e.l; val top = size.height * e.t
            val right = size.width * (1 - e.r); val bottom = size.height * (1 - e.b)
            val dim = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f)
            val white = androidx.compose.ui.graphics.Color.White
            drawRect(dim, Offset.Zero, Size(size.width, top))
            drawRect(dim, Offset(0f, bottom), Size(size.width, size.height - bottom))
            drawRect(dim, Offset(0f, top), Size(left, bottom - top))
            drawRect(dim, Offset(right, top), Size(size.width - right, bottom - top))
            for (i in 1..2) {
                val x = left + (right - left) * i / 3; val y = top + (bottom - top) * i / 3
                drawLine(white.copy(alpha = 0.5f), Offset(x, top), Offset(x, bottom), 1.dp.toPx())
                drawLine(white.copy(alpha = 0.5f), Offset(left, y), Offset(right, y), 1.dp.toPx())
            }
            drawRect(white, Offset(left, top), Size(right - left, bottom - top), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            val len = 22.dp.toPx(); val thick = 6.dp.toPx()
            listOf(left to 1f, right to -1f).forEach { (x, sx) ->
                listOf(top to 1f, bottom to -1f).forEach { (y, sy) ->
                    drawLine(Jade, Offset(x, y), Offset(x + len * sx, y), thick)
                    drawLine(Jade, Offset(x, y), Offset(x, y + len * sy), thick)
                }
                drawLine(Jade, Offset(x, (top + bottom) / 2 - len / 2), Offset(x, (top + bottom) / 2 + len / 2), thick)
            }
            listOf(top, bottom).forEach { drawLine(Jade, Offset((left + right) / 2 - len / 2, it), Offset((left + right) / 2 + len / 2, it), thick) }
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
                Text("${i + 1}", Modifier.align(Alignment.BottomCenter), color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
