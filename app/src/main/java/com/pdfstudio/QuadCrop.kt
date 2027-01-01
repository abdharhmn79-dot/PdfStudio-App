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
import android.widget.Toast

val fullPage = listOf(Offset(0f, 0f), Offset(1f, 0f), Offset(1f, 1f), Offset(0f, 1f))
private val inset = listOf(Offset(0.05f, 0.05f), Offset(0.95f, 0.05f), Offset(0.95f, 0.95f), Offset(0.05f, 0.95f))

// يكتشف الورقة: فصل الفاتح عن الخلفية، ثم أكبر منطقة متصلة، ثم زواياها الأربع
fun detectPage(source: Bitmap): List<Offset>? {
    val scale = 320f / maxOf(source.width, source.height)
    val w = (source.width * scale).toInt().coerceAtLeast(3)
    val h = (source.height * scale).toInt().coerceAtLeast(3)
    val px = IntArray(w * h)
    Bitmap.createScaledBitmap(source, w, h, true).getPixels(px, 0, w, 0, 0, w, h)
    val v = IntArray(w * h) {
        val p = px[it]
        (((p shr 16) and 255) * 30 + ((p shr 8) and 255) * 59 + (p and 255) * 11) / 100
    }
    val hist = IntArray(256)
    v.forEach { hist[it]++ }
    val sumAll = (0..255).sumOf { it.toDouble() * hist[it] }
    var count = 0; var sum = 0.0; var best = 0.0; var threshold = 127
    for (t in 0..255) {
        count += hist[t]
        if (count == 0 || count == v.size) continue
        sum += t.toDouble() * hist[t]
        val diff = sum / count - (sumAll - sum) / (v.size - count)
        val variance = count.toDouble() * (v.size - count) * diff * diff
        if (variance > best) { best = variance; threshold = t }
    }
    var mask = BooleanArray(w * h) { v[it] > threshold }
    repeat(2) {
        val m = mask
        mask = BooleanArray(w * h) { i ->
            m[i] && i % w > 0 && i % w < w - 1 && i >= w && i < w * (h - 1) && m[i - 1] && m[i + 1] && m[i - w] && m[i + w]
        }
    }
    val seen = BooleanArray(w * h)
    val queue = IntArray(w * h)
    var biggest = IntArray(0)
    for (start in 0 until w * h) {
        if (!mask[start] || seen[start]) continue
        var head = 0; var tail = 0
        queue[tail++] = start; seen[start] = true
        while (head < tail) {
            val i = queue[head++]
            for (j in intArrayOf(i - 1, i + 1, i - w, i + w)) {
                if (j in 0 until w * h && mask[j] && !seen[j]) { seen[j] = true; queue[tail++] = j }
            }
        }
        if (tail > biggest.size) biggest = queue.copyOf(tail)
    }
    if (biggest.size < w * h * 0.12f) return null
    fun corner(score: (Int, Int) -> Int, dx: Int, dy: Int): Offset {
        val i = biggest.minBy { score(it % w, it / w) }
        return Offset(((i % w + dx).toFloat() / w).coerceIn(0f, 1f), ((i / w + dy).toFloat() / h).coerceIn(0f, 1f))
    }
    return listOf(corner({ x, y -> x + y }, -2, -2), corner({ x, y -> y - x }, 2, -2),
        corner({ x, y -> -x - y }, 2, 2), corner({ x, y -> x - y }, -2, 2))
}

// إطار بست نقاط: أربع زوايا (أعلى يسار، أعلى يمين، أسفل يمين، أسفل يسار) ونقطتا انحناء
// sides = false: النقطتان للحافتين العليا والسفلى، وإلا لليسرى واليمنى
data class PageShape(val c: List<Offset>, val m: List<Offset>, val sides: Boolean) {
    constructor(c: List<Offset>, sides: Boolean = c[3].y - c[0].y < c[1].x - c[0].x) : this(
        c, if (sides) listOf((c[0] + c[3]) / 2f, (c[1] + c[2]) / 2f) else listOf((c[0] + c[1]) / 2f, (c[3] + c[2]) / 2f), sides)

    // الحافتان المنحنيتان، كل منهما: بداية، وسط، نهاية
    val first get() = if (sides) listOf(c[0], m[0], c[3]) else listOf(c[0], m[0], c[1])
    val second get() = if (sides) listOf(c[1], m[1], c[2]) else listOf(c[3], m[1], c[2])
}

private fun curve(p: List<Offset>, t: Float) =
    p[0] * ((1 - t) * (1 - 2 * t)) + p[1] * (4 * t * (1 - t)) + p[2] * (t * (2 * t - 1))

private fun convex(p: List<Offset>): Boolean = (0..3).all {
    val a = p[it]; val b = p[(it + 1) % 4]; val c = p[(it + 2) % 4]
    (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) > 0f
}

// تسوية الورقة: لكل نقطة في الناتج نحسب موضعها بين الحافتين المنحنيتين
fun warp(bitmap: Bitmap, shape: PageShape): Bitmap {
    val sw = bitmap.width; val sh = bitmap.height
    val src = IntArray(sw * sh).also { bitmap.getPixels(it, 0, sw, 0, 0, sw, sh) }
    fun scaled(p: List<Offset>) = p.map { Offset(it.x * (sw - 1), it.y * (sh - 1)) }
    val a = scaled(shape.first); val b = scaled(shape.second); val c = scaled(shape.c)
    fun length(p: List<Offset>) = (p[1] - p[0]).getDistance() + (p[2] - p[1]).getDistance()
    val curved = maxOf(length(a), length(b))
    val straight = if (shape.sides) maxOf((c[1] - c[0]).getDistance(), (c[2] - c[3]).getDistance())
        else maxOf((c[3] - c[0]).getDistance(), (c[2] - c[1]).getDistance())
    val rawW = if (shape.sides) straight else curved
    val rawH = if (shape.sides) curved else straight
    val scale = minOf(1f, 2600f / maxOf(rawW, rawH, 1f))
    val w = (rawW * scale).toInt().coerceAtLeast(2)
    val h = (rawH * scale).toInt().coerceAtLeast(2)
    val steps = if (shape.sides) h else w
    val from = Array(steps) { curve(a, it / (steps - 1f)) }
    val to = Array(steps) { curve(b, it / (steps - 1f)) }
    val out = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        val i = if (shape.sides) y else x
        val t = if (shape.sides) x / (w - 1f) else y / (h - 1f)
        val px = (from[i].x + (to[i].x - from[i].x) * t).coerceIn(0f, sw - 1f)
        val py = (from[i].y + (to[i].y - from[i].y) * t).coerceIn(0f, sh - 1f)
        val x0 = px.toInt(); val y0 = py.toInt()
        val x1 = minOf(x0 + 1, sw - 1); val y1 = minOf(y0 + 1, sh - 1)
        val fx = px - x0; val fy = py - y0
        val p0 = src[y0 * sw + x0]; val p1 = src[y0 * sw + x1]; val p2 = src[y1 * sw + x0]; val p3 = src[y1 * sw + x1]
        fun channel(shift: Int): Int {
            val top = ((p0 shr shift) and 255) * (1 - fx) + ((p1 shr shift) and 255) * fx
            val bottom = ((p2 shr shift) and 255) * (1 - fx) + ((p3 shr shift) and 255) * fx
            return (top * (1 - fy) + bottom * fy).toInt()
        }
        out[y * w + x] = (255 shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

@Composable
fun QuadCrop(uri: Uri, close: () -> Unit, done: (Uri) -> Unit) {
    val ctx = LocalContext.current
    val bitmap = remember(uri) { decode(ctx, uri, 2600) }
    QuadEditor(bitmap, null, close) { shape ->
        val out = warp(bitmap, shape)
        val file = java.io.File(ctx.cacheDir, "crop_${System.nanoTime()}.jpg")
        file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        done(Uri.fromFile(file))
    }
}

@Composable
fun QuadEditor(bitmap: Bitmap, initial: PageShape?, close: () -> Unit, done: (PageShape) -> Unit) {
    val ctx = LocalContext.current
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    var shape by remember(bitmap) { mutableStateOf(initial ?: PageShape(runCatching { detectPage(bitmap) }.getOrNull() ?: inset)) }
    var active by remember { mutableIntStateOf(-1) }
    BackHandler(onBack = close)
    fun say(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show()

    Column(Modifier.fillMaxSize().background(Color(0xFF0B1418)).systemBarsPadding().padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text("ضع الزوايا على أطراف الورقة، ونقطتي الوسط على انحنائها", color = Color.White)
        Box(Modifier.weight(1f).fillMaxWidth().padding(14.dp), Alignment.Center) {
            Canvas(Modifier.aspectRatio(bitmap.width.toFloat() / bitmap.height).pointerInput(bitmap) {
                detectDragGestures(
                    onDragStart = { p ->
                        val handles = (shape.c + shape.m).map { Offset(it.x * size.width, it.y * size.height) }
                        val near = handles.indices.minBy { (handles[it] - p).getDistance() }
                        active = if ((handles[near] - p).getDistance() < 56.dp.toPx()) near else 6
                    },
                    onDragEnd = { active = -1 }, onDragCancel = { active = -1 }
                ) { _, drag ->
                    val d = Offset(drag.x / size.width, drag.y / size.height)
                    fun inside(o: Offset) = Offset(o.x.coerceIn(0f, 1f), o.y.coerceIn(0f, 1f))
                    val s = shape
                    shape = when {
                        active == 6 -> s.copy(c = s.c.map { inside(it + d) }, m = s.m.map { inside(it + d) })
                        active >= 4 -> s.copy(m = s.m.mapIndexed { i, o -> if (i == active - 4) inside(o + d) else o })
                        else -> {
                            // تتحرك نقطة الوسط المجاورة بنصف المسافة للحفاظ على الانحناء
                            val mid = if (s.sides) (if (active == 0 || active == 3) 0 else 1) else (if (active < 2) 0 else 1)
                            s.copy(c = s.c.mapIndexed { i, o -> if (i == active) inside(o + d) else o },
                                m = s.m.mapIndexed { i, o -> if (i == mid) inside(o + d / 2f) else o })
                        }
                    }
                }
            }) {
                drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                fun screen(o: Offset) = Offset(o.x * size.width, o.y * size.height)
                val a = List(25) { screen(curve(shape.first, it / 24f)) }
                val b = List(25) { screen(curve(shape.second, it / 24f)) }
                val outline = Path().apply {
                    moveTo(a[0].x, a[0].y)
                    a.forEach { lineTo(it.x, it.y) }
                    b.asReversed().forEach { lineTo(it.x, it.y) }
                    close()
                }
                val shade = Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(Offset.Zero, size)); addPath(outline) }
                drawPath(shade, Color.Black.copy(alpha = 0.5f))
                drawPath(outline, Color(0xFF55D6BC), style = Stroke(2.5f.dp.toPx()))
                shape.c.forEach { drawCircle(Color.White, 12.dp.toPx(), screen(it)); drawCircle(Jade, 8.dp.toPx(), screen(it)) }
                shape.m.forEach { drawCircle(Color.White, 11.dp.toPx(), screen(it)); drawCircle(Coral, 7.dp.toPx(), screen(it)) }
                if (active in 0..5) {
                    val point = (shape.c + shape.m)[active]
                    val r = 58.dp.toPx()
                    val center = Offset(if (point.x < 0.5f) size.width - r else r, r)
                    val half = (minOf(bitmap.width, bitmap.height) / 12).coerceIn(1, minOf(bitmap.width, bitmap.height) / 2)
                    val sx = ((point.x * bitmap.width).toInt() - half).coerceIn(0, (bitmap.width - half * 2).coerceAtLeast(0))
                    val sy = ((point.y * bitmap.height).toInt() - half).coerceIn(0, (bitmap.height - half * 2).coerceAtLeast(0))
                    val sw = (half * 2).coerceAtMost(bitmap.width - sx).coerceAtLeast(1)
                    val sh = (half * 2).coerceAtMost(bitmap.height - sy).coerceAtLeast(1)
                    val lens = Path().apply { addOval(Rect(center, r)) }
                    clipPath(lens) {
                        drawRect(Color.Black, Offset(center.x - r, center.y - r), Size(r * 2, r * 2))
                        drawImage(image,
                            srcOffset = IntOffset(sx, sy),
                            srcSize = IntSize(sw, sh),
                            dstOffset = IntOffset((center.x - r).toInt(), (center.y - r).toInt()),
                            dstSize = IntSize((r * 2).toInt(), (r * 2).toInt()))
                    }
                    drawPath(lens, Color.White, style = Stroke(2.dp.toPx()))
                    drawLine(Coral, center - Offset(r / 3, 0f), center + Offset(r / 3, 0f), 2.dp.toPx())
                    drawLine(Coral, center - Offset(0f, r / 3), center + Offset(0f, r / 3), 2.dp.toPx())
                }
            }
        }
        TextButton({ shape = PageShape(shape.c, !shape.sides) }) {
            Text(if (shape.sides) "نقطتا الانحناء: على الجانبين ⇄" else "نقطتا الانحناء: أعلى وأسفل ⇄", color = Color.White)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(close) { Text("إلغاء", color = Color.White) }
            TextButton({ detectPage(bitmap)?.let { shape = PageShape(it) } ?: say("لم أتعرف على الورقة، اضبط النقاط يدوياً") }) {
                Text("تلقائي", color = Color.White)
            }
            TextButton({ shape = PageShape(fullPage) }) { Text("الكاملة", color = Color.White) }
            Button({ if (convex(shape.c)) done(shape) else say("رتّب الزوايا دون تقاطع") }) { Text("قص") }
        }
    }
}
