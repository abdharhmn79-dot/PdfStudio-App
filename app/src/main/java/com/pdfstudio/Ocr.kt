package com.pdfstudio

import android.content.*
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

object Ocr {
    private fun prepare(c: Context): String {
        val dir = File(c.filesDir, "tessdata").apply { mkdirs() }
        for (lang in listOf("ara", "eng")) {
            val file = File(dir, "$lang.traineddata")
            if (file.exists()) continue
            val tmp = File(dir, "$lang.tmp")
            c.assets.open("tessdata/$lang.traineddata").use { input -> tmp.outputStream().use { input.copyTo(it) } }
            check(tmp.renameTo(file)) { "تعذّر تجهيز ملفات اللغة" }
        }
        return c.filesDir.absolutePath
    }

    fun upsideDown(c: Context, u: Uri): Boolean {
        val tess = TessBaseAPI()
        try {
            if (!tess.init(prepare(c), "ara+eng")) return false
            val page = applyFilter(decode(c, u, 1600), Filter.MAGIC)
            fun score(b: android.graphics.Bitmap): Int {
                tess.setImage(b)
                tess.getUTF8Text()
                val sure = tess.wordConfidences()?.filter { it > 60 }?.sum() ?: 0
                tess.clear()
                return sure
            }
            val flipped = android.graphics.Bitmap.createBitmap(page, 0, 0, page.width, page.height,
                android.graphics.Matrix().apply { postRotate(180f) }, true)
            return score(flipped) > score(page) * 1.2 + 60
        } finally { tess.recycle() }
    }

    fun recognize(c: Context, uris: List<Uri>): String {
        val tess = TessBaseAPI()
        try {
            check(tess.init(prepare(c), "ara+eng")) { "تعذّر تشغيل محرك التعرف" }
            val out = StringBuilder()
            fun read(b: android.graphics.Bitmap) {
                val clean = applyFilter(b, Filter.MAGIC)
                tess.setImage(clean)
                out.appendLine(tess.getUTF8Text().orEmpty().trim()).appendLine()
                tess.clear()
                clean.recycle()
                b.recycle()
            }
            uris.forEach { u ->
                if (c.contentResolver.getType(u) == "application/pdf") {
                    val doc = PdfDoc(c, u)
                    try { for (i in 0 until doc.count) read(doc.render(i, 2000)!!) } finally { doc.close() }
                } else read(decode(c, u, 2500))
            }
            val text = out.toString().trim()
            require(text.isNotEmpty()) { "لم يتم العثور على نص" }
            return text
        } finally { tess.recycle() }
    }
}

@Composable
fun TextResult(initial: String, close: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf(initial) }
    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show()
    AlertDialog(
        onDismissRequest = {},
        title = { Text("النص المستخرج") },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().height(360.dp)) },
        confirmButton = {
            Row {
                TextButton({
                    val clip = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clip.setPrimaryClip(ClipData.newPlainText("OCR", text))
                    toast("تم النسخ")
                }) { Text("نسخ") }
                TextButton({
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                    runCatching { ctx.startActivity(Intent.createChooser(send, "مشاركة")) }
                }) { Text("مشاركة") }
                TextButton({
                    runCatching {
                        PdfOps.save(ctx, "ocr_${System.currentTimeMillis()}.txt", "text/plain") { it.write(text.toByteArray()) }
                    }.onSuccess { toast("حُفظ في Download/PdfStudio") }.onFailure { toast("تعذّر الحفظ") }
                }) { Text("حفظ") }
            }
        },
        dismissButton = { TextButton(close) { Text("إغلاق") } }
    )
}
