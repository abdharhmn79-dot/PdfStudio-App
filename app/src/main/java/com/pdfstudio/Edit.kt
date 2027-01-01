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
import androidx.compose.ui.geometry.Offset
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.*
import java.util.Collections

data class Edit(val src: Int, val rot: Int = 0, val filter: Filter = Filter.ORIGINAL,
    val quad: PageShape? = null, val strength: Float = 1f)

private fun turned(source: Bitmap, degrees: Int): Bitmap =
    Bitmap.createBitmap(source, 0, 0, source.width, source.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)

private fun transform(source: Bitmap, e: Edit): Bitmap {
    val x = turned(source, e.rot)
    return applyFilter(e.quad?.let { warp(x, it) } ?: x, e.filter, e.strength)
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
                if (e.filter == Filter.ORIGINAL && e.quad == null) p.apply { rotation = k * 90 }
                else {
                    val source = render.render(e.src, 2200)!!
                    val image = transform(source, e)
                    val box = p.cropBox
                    val ratio = (if (k % 2 == 1) box.height else box.width) / (if (e.rot % 180 == 0) source.width else source.height)
                    val page = PDPage(PDRectangle(image.width * ratio, image.height * ratio))
                    PDPageContentStream(doc, page).use {
                        it.drawImage(JPEGFactory.createFromImage(doc, image, 0.9f), 0f, 0f, page.mediaBox.width, page.mediaBox.height)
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
                value = withContext(Dispatchers.Default) { runCatching { transform(doc.render(e.src, 1100)!!, e) }.getOrNull() }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                preview?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) } ?: CircularProgressIndicator()
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            PageStrip(doc, edits, index) { index = it }
            run {
                val small by produceState<Bitmap?>(null, e.src, e.rot) {
                    value = withContext(Dispatchers.Default) { runCatching { transform(doc.render(e.src, 240)!!, Edit(e.src, e.rot)) }.getOrNull() }
                }
                FilterStrip(small, e.filter) { change(e.copy(filter = it, strength = 1f)) }
                if (e.filter != Filter.ORIGINAL) Strength(e.strength) { change(e.copy(strength = it)) }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Tile(Ic.cut, Jade, "قص") { cropping = true }
                Tile(Ic.scan, Jade, "تلقائي للكل") {
                    scope.launch {
                        busy = true
                        edits = withContext(Dispatchers.Default) {
                            edits.map { page -> page.copy(quad = doc.render(page.src, 700)?.let { detectPage(turned(it, page.rot))?.let { corners -> PageShape(corners) } }) }
                        }
                        busy = false
                    }
                }
                Tile(Ic.rotate, Violet, "تدوير") { change(e.copy(rot = (e.rot + 90) % 360, quad = null)) }
                Tile(Ic.all, Amber, "على الكل") { edits = edits.map { e.copy(src = it.src, rot = it.rot) } }
                Tile(Ic.back, Violet, "تقديم") { move(-1) }
                Tile(Ic.next, Violet, "تأخير") { move(1) }
                Tile(Ic.trash, Coral, "حذف") { if (edits.size > 1) { edits = edits - e; index = minOf(index, edits.lastIndex) } }
                Tile(Ic.undo, Jade, "تراجع") { change(Edit(e.src)) }
            }
        }
    }

    if (cropping && doc != null && e != null) {
        androidx.compose.ui.window.Dialog({ cropping = false },
            androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
            val page by produceState<Result<Bitmap>?>(null, e.src, e.rot) {
                value = withContext(Dispatchers.Default) { runCatching { turned(doc.render(e.src, 1600)!!, e.rot) } }
            }
            Surface(Modifier.fillMaxSize()) {
                val result = page
                val shown = result?.getOrNull()
                if (shown != null) QuadEditor(shown, e.quad, { cropping = false }) { change(e.copy(quad = it)); cropping = false }
                else Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                    if (result == null) CircularProgressIndicator()
                    else Text("تعذّر تجهيز الصفحة: ${result.exceptionOrNull()?.message}", Modifier.padding(24.dp))
                    TextButton({ cropping = false }) { Text("إلغاء") }
                }
            }
        }
    }
}
