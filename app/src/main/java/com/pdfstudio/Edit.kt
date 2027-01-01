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
import java.util.Collections

data class Edit(val src: Int, val rot: Int = 0, val filter: Filter = Filter.ORIGINAL,
    val l: Float = 0f, val t: Float = 0f, val r: Float = 0f, val b: Float = 0f)

private fun transform(source: Bitmap, e: Edit): Bitmap {
    val m = Matrix().apply { postRotate(e.rot.toFloat()) }
    val x = Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
    val cut = Bitmap.createBitmap(x, (x.width * e.l).toInt(), (x.height * e.t).toInt(),
        (x.width * (1 - e.l - e.r)).toInt().coerceAtLeast(1), (x.height * (1 - e.t - e.b)).toInt().coerceAtLeast(1))
    return applyFilter(cut, e.filter)
}

private fun saveEdits(c: Context, uri: Uri, edits: List<Edit>): Uri {
    val render = PdfDoc(c, uri)
    try {
        c.contentResolver.openInputStream(uri)!!.use { PDDocument.load(it) }.use { doc ->
            val originals = doc.pages.toList()
            originals.forEach { it.mediaBox = it.mediaBox; it.cropBox = it.cropBox; it.rotation = it.rotation; it.resources = it.resources }
            val result = edits.map { e ->
                val p = originals[e.src]
                val k = ((p.rotation + e.rot) % 360 + 360) % 360 / 90
                val box = p.cropBox
                val shown = floatArrayOf(e.l, e.t, e.r, e.b)
                val u = FloatArray(4) { shown[(it + k) % 4] }
                val crop = PDRectangle(box.lowerLeftX + u[0] * box.width, box.lowerLeftY + u[3] * box.height,
                    box.width * (1 - u[0] - u[2]), box.height * (1 - u[1] - u[3]))
                if (e.filter == Filter.ORIGINAL) p.apply { cropBox = crop; rotation = k * 90 }
                else {
                    val image = transform(render.render(e.src, 2000)!!, e)
                    val page = PDPage(if (k % 2 == 1) PDRectangle(crop.height, crop.width) else PDRectangle(crop.width, crop.height))
                    PDPageContentStream(doc, page).use {
                        it.drawImage(JPEGFactory.createFromImage(doc, image, 0.88f), 0f, 0f, page.mediaBox.width, page.mediaBox.height)
                    }
                    page
                }
            }
            while (doc.numberOfPages > 0) doc.removePage(0)
            result.forEach { doc.addPage(it) }
            return PdfOps.save(c, "edited_${System.currentTimeMillis()}.pdf", "application/pdf") { doc.save(it) }
        }
    } finally { render.close() }
}

@Composable
fun Editor(uri: Uri, close: () -> Unit, saved: (Uri) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val doc = remember(uri) { runCatching { PdfDoc(ctx, uri) }.getOrNull() }
    DisposableEffect(uri) { onDispose { doc?.close() } }
    BackHandler(onBack = close)
    var edits by remember { mutableStateOf(List(doc?.count ?: 0) { Edit(it) }) }
    var index by remember { mutableIntStateOf(0) }
    var cropping by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val e = edits.getOrNull(index)
    fun change(n: Edit) { edits = edits.toMutableList().also { it[index] = n } }
    fun move(step: Int) {
        val to = index + step
        if (to in edits.indices) { edits = edits.toMutableList().also { Collections.swap(it, index, to) }; index = to }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("تعديل ${index + 1}/${edits.size}") },
            navigationIcon = { TextButton(close) { Text("رجوع") } },
            actions = {
                Button({
                    scope.launch {
                        busy = true
                        val result = withContext(Dispatchers.Default) { runCatching { saveEdits(ctx, uri, edits) } }
                        busy = false
                        result.onSuccess(saved).onFailure { Toast.makeText(ctx, "تعذّر الحفظ: ${it.message}", Toast.LENGTH_LONG).show() }
                    }
                }, enabled = !busy && e != null) { Text("حفظ") }
            })
    }) { pad ->
        if (doc == null || e == null) Text("تعذّر فتح الملف (قد يكون محمياً)", Modifier.padding(pad).padding(24.dp))
        else Column(Modifier.fillMaxSize().padding(pad).padding(12.dp)) {
            val preview by produceState<Bitmap?>(null, e) {
                value = withContext(Dispatchers.Default) { runCatching { transform(doc.render(e.src, 900)!!, e) }.getOrNull() }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                preview?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) } ?: CircularProgressIndicator()
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (cropping) {
                Text("القص: يسار، أعلى، يمين، أسفل")
                Slider(e.l, { change(e.copy(l = it)) }, valueRange = 0f..0.45f)
                Slider(e.t, { change(e.copy(t = it)) }, valueRange = 0f..0.45f)
                Slider(e.r, { change(e.copy(r = it)) }, valueRange = 0f..0.45f)
                Slider(e.b, { change(e.copy(b = it)) }, valueRange = 0f..0.45f)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Filter.entries) { f -> FilterChip(e.filter == f, { change(e.copy(filter = f)) }, { Text(f.title) }) }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                TextButton({ if (index > 0) index-- }) { Text("السابقة") }
                TextButton({ if (index < edits.lastIndex) index++ }) { Text("التالية") }
                TextButton({ cropping = !cropping }) { Text("✂️ قص") }
                TextButton({ change(e.copy(rot = (e.rot + 90) % 360, l = 0f, t = 0f, r = 0f, b = 0f)) }) { Text("🔄 تدوير") }
                TextButton({ edits = edits.map { e.copy(src = it.src, rot = it.rot) } }) { Text("تطبيق على الكل") }
                TextButton({ move(-1) }) { Text("تقديم الصفحة") }
                TextButton({ move(1) }) { Text("تأخير الصفحة") }
                TextButton({ if (edits.size > 1) { edits = edits - e; index = minOf(index, edits.lastIndex) } }) { Text("🗑️ حذف") }
                TextButton({ change(Edit(e.src)) }) { Text("إلغاء التعديل") }
            }
        }
    }
}
