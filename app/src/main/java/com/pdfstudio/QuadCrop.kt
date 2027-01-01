package com.pdfstudio

import android.graphics.Bitmap
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import kotlin.math.hypot

// قص منظوري بأربع زوايا حرة مع عدسة مكبرة
@Composable
fun QuadCrop(uri: Uri, close: () -> Unit, done: (Uri) -> Unit) {
    val ctx = LocalContext.current
    val bitmap = remember(uri) { decode(ctx, uri, 2200) }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val full = listOf(Offset(0f, 0f), Offset(1f, 0f), Offset(1f, 1f), Offset(0f, 1f))
    var points by remember { mutableStateOf(listOf(Offset(0.05f, 0.05f), Offset(0.95f, 0.05f), Offset(0.95f, 0.95f), Offset(0.05f, 0.95f))) }
    var active by remember { mutableIntStateOf(-1) }
    BackHandler(onBack = close)

    fun apply() {
        val src = FloatArray(8) { val p = points[it / 2]; if (it % 2 == 0) p.x * bitmap.width else p.y * bitmap.height }
        fun side(a: Int, b: Int) = hypot(src[a * 2] - src[b * 2], src[a * 2 + 1] - src[b * 2 + 1])
        val w = maxOf(side(0, 1), side(3, 2)).coerceAtLeast(1f)
        val h = maxOf(side(0, 3), side(1, 2)).coerceAtLeast(1f)
        val matrix = android.graphics.Matrix()
        matrix.setPolyToPoly(src, 0, floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h), 0, 4)
        val out = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).drawBitmap(bitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        val file = java.io.File(ctx.cacheDir, "crop_${System.nanoTime()}.jpg")
        file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        done(Uri.fromFile(file))
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF0B1418)).systemBarsPadding().padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text("اسحب الزوايا إلى أطراف الورقة", color = Color.White)
        Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp), Alignment.Center) {
            Canvas(Modifier.aspectRatio(bitmap.width.toFloat() / bitmap.height).pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { p ->
                        active = points.indices.minBy { hypot(points[it].x * size.width - p.x, points[it].y * size.height - p.y) }
                    },
                    onDragEnd = { active = -1 }, onDragCancel = { active = -1 }
                ) { _, d ->
                    points = points.mapIndexed { i, o ->
                        if (i != active) o else Offset((o.x + d.x / size.width).coerceIn(0f, 1f), (o.y + d.y / size.height).coerceIn(0f, 1f))
                    }
                }
            }) {
                drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                val q = points.map { Offset(it.x * size.width, it.y * size.height) }
                val quad = Path().apply { moveTo(q[0].x, q[0].y); q.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                val shade = Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(Offset.Zero, size)); addPath(quad) }
                drawPath(shade, Color.Black.copy(alpha = 0.5f))
                drawPath(quad, Color(0xFF55D6BC), style = Stroke(3.dp.toPx()))
                q.forEach { drawCircle(Color.White, 11.dp.toPx(), it); drawCircle(Jade, 7.dp.toPx(), it) }
                if (active >= 0) {
                    val r = 58.dp.toPx()
                    val center = Offset(if (points[active].x < 0.5f) size.width - r else r, r)
                    val half = bitmap.width / 12
                    val lens = Path().apply { addOval(Rect(center, r)) }
                    clipPath(lens) {
                        drawRect(Color.Black, Offset(center.x - r, center.y - r), Size(r * 2, r * 2))
                        drawImage(image,
                            srcOffset = IntOffset((points[active].x * bitmap.width).toInt() - half, (points[active].y * bitmap.height).toInt() - half),
                            srcSize = IntSize(half * 2, half * 2),
                            dstOffset = IntOffset((center.x - r).toInt(), (center.y - r).toInt()),
                            dstSize = IntSize((r * 2).toInt(), (r * 2).toInt()))
                    }
                    drawPath(lens, Color.White, style = Stroke(2.dp.toPx()))
                    drawLine(Coral, center - Offset(r / 3, 0f), center + Offset(r / 3, 0f), 2.dp.toPx())
                    drawLine(Coral, center - Offset(0f, r / 3), center + Offset(0f, r / 3), 2.dp.toPx())
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(close) { Text("إلغاء", color = Color.White) }
            TextButton({ points = full }) { Text("الصفحة كاملة", color = Color.White) }
            Button({ apply() }) { Text("قص") }
        }
    }
}
