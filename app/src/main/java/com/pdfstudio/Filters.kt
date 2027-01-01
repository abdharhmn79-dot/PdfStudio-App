package com.pdfstudio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

enum class Filter(val title: String) {
    ORIGINAL("الأصلي"), MAGIC("سحري"), DEEP("سحري عميق"), CLEAN("إزالة الظلال"), SHARP("فائق الوضوح"), HAND("خط اليد"),
    BW("أبيض وأسود"), COPY("آلة تصوير"), BLUE("حبر أزرق"), BOARD("سبورة"), GRAY("رمادي"),
    VIVID("ألوان حيوية"), LIGHT("تفتيح"), ECO("توفير الحبر"), VINTAGE("ورق عتيق"), INVERT("ليلي معكوس")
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

private fun clip(v: Float) = v.toInt().coerceIn(0, 255)
private fun gray(v: Int) = Color.rgb(v, v, v)
private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
    clip(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
    clip(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
    clip(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t))

fun applyFilter(src: Bitmap, f: Filter, strength: Float = 1f): Bitmap {
    if (f == Filter.ORIGINAL) return src
    val w = src.width
    val h = src.height
    val original = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
    val flat = f in listOf(Filter.MAGIC, Filter.DEEP, Filter.CLEAN, Filter.SHARP, Filter.HAND, Filter.BW, Filter.COPY, Filter.BLUE, Filter.BOARD, Filter.ECO)
    val light = if (flat) IntArray(w * h).also { background(src).getPixels(it, 0, w, 0, 0, w, h) } else null
    var out = IntArray(w * h) { i ->
        var r = Color.red(original[i]); var g = Color.green(original[i]); var b = Color.blue(original[i])
        if (light != null) {
            r = minOf(255, r * 255 / maxOf(1, Color.red(light[i])))
            g = minOf(255, g * 255 / maxOf(1, Color.green(light[i])))
            b = minOf(255, b * 255 / maxOf(1, Color.blue(light[i])))
        }
        val l = 0.299f * r + 0.587f * g + 0.114f * b
        fun paper(v: Int, power: Int): Int {
            val n = minOf(1f, v / 232f)
            var x = n
            repeat(power - 1) { x *= n }
            return clip(x * 255)
        }
        fun saturate(c: Int, s: Float) = clip(l + (c - l) * s)
        when (f) {
            Filter.MAGIC -> Color.rgb(clip((r - 128) * 1.35f + 123), clip((g - 128) * 1.35f + 123), clip((b - 128) * 1.35f + 123))
            Filter.DEEP -> Color.rgb(paper(r, 2), paper(g, 2), paper(b, 2))
            Filter.CLEAN -> Color.rgb(r, g, b)
            Filter.SHARP -> Color.rgb(paper(r, 2), paper(g, 2), paper(b, 2))
            Filter.HAND -> gray(paper(l.toInt(), 3))
            Filter.BW -> gray(clip((l - 205) * 4 + 128))
            Filter.COPY -> gray(clip((l - 185) * 2.2f + 128))
            Filter.BLUE -> mix(Color.rgb(18, 45, 140), Color.WHITE, paper(l.toInt(), 3) / 255f)
            Filter.BOARD -> Color.rgb(paper(saturate(r, 1.8f), 2), paper(saturate(g, 1.8f), 2), paper(saturate(b, 1.8f), 2))
            Filter.ECO -> gray(clip(255 - (255 - paper(l.toInt(), 2)) * 0.65f))
            Filter.GRAY -> gray(clip((l - 128) * 1.2f + 135))
            Filter.VIVID -> Color.rgb(clip((saturate(r, 1.35f) - 128) * 1.15f + 128),
                clip((saturate(g, 1.35f) - 128) * 1.15f + 128), clip((saturate(b, 1.35f) - 128) * 1.15f + 128))
            Filter.LIGHT -> Color.rgb(clip(r * 1.15f + 20), clip(g * 1.15f + 20), clip(b * 1.15f + 20))
            Filter.VINTAGE -> Color.rgb(clip(l * 1.07f + 18), clip(l * 0.96f + 12), clip(l * 0.78f + 6))
            else -> Color.rgb(255 - r, 255 - g, 255 - b)
        }
    }
    // شحذ الحواف، وتسميك الحبر لخط اليد
    if (f == Filter.SHARP || f == Filter.HAND) {
        val base = out
        out = base.copyOf()
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val n = intArrayOf(base[i - 1], base[i + 1], base[i - w], base[i + w])
            out[i] = if (f == Filter.HAND) {
                val darkest = minOf(Color.red(n[0]), Color.red(n[1]), minOf(Color.red(n[2]), Color.red(n[3])))
                mix(base[i], gray(minOf(darkest, Color.red(base[i]))), 0.5f)
            } else {
                fun edge(channel: (Int) -> Int) = clip(channel(base[i]) * 3f - n.sumOf(channel) * 0.5f)
                Color.rgb(edge { Color.red(it) }, edge { Color.green(it) }, edge { Color.blue(it) })
            }
        }
    }
    if (strength < 1f) for (i in out.indices) out[i] = mix(original[i], out[i], strength)
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

@Composable
fun FilterStrip(source: Bitmap?, chosen: Filter, pick: (Filter) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(Filter.entries) { f ->
            val thumb by produceState<Bitmap?>(null, source, f) {
                value = source?.let { withContext(Dispatchers.Default) { applyFilter(it, f) } }
            }
            Column(Modifier.clickable { pick(f) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(64.dp, 78.dp).border(if (f == chosen) 3.dp else 1.dp,
                    if (f == chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(10.dp)).padding(4.dp), Alignment.Center) {
                    thumb?.let { Image(it.asImageBitmap(), f.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Text(f.title, style = MaterialTheme.typography.labelSmall,
                    color = if (f == chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
fun Strength(value: Float, set: (Float) -> Unit) {
    var current by remember(value) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("القوة ${(current * 100).toInt()}%", Modifier.width(84.dp))
        Slider(current, { current = it }, Modifier.weight(1f), valueRange = 0.2f..1f, onValueChangeFinished = { set(current) })
    }
}
