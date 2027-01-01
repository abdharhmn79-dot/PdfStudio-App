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
