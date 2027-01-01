package com.pdfstudio

import android.content.*
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.*
import com.tom_roush.pdfbox.pdmodel.graphics.image.*
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.*

class PdfDoc(c: Context, uri: Uri) {
    private val fd = c.contentResolver.openFileDescriptor(uri, "r")!!
    private val renderer = PdfRenderer(fd)
    private var closed = false
    val count = renderer.pageCount

    @Synchronized fun render(i: Int, width: Int): Bitmap? {
        if (closed) return null
        return renderer.openPage(i).use { p ->
            val height = (width.toLong() * p.height / p.width).toInt().coerceIn(1, 4096)
            val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.WHITE)
            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            b
        }
    }
    @Synchronized fun close() { if (!closed) { closed = true; renderer.close(); fd.close() } }
}

object PdfOps {
    fun save(c: Context, name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PdfStudio")
        }
        val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        try { c.contentResolver.openOutputStream(uri)!!.use(write) }
        catch (e: Throwable) { c.contentResolver.delete(uri, null, null); throw e }
        return uri
    }

    private fun pages(s: String, n: Int): Set<Int> {
        val clean = s.map { if (it.isDigit()) Character.digit(it, 10).toString() else it.toString() }
            .joinToString("").replace('،', ',')
        val set = clean.split(',').filter { it.isNotBlank() }.flatMap { part ->
            val r = part.split('-').map { it.trim().toInt() }
            require(r.first() in 1..n && r.last() in 1..n) { "أرقام صفحات غير صحيحة" }
            (r.first()..r.last()).toList()
        }.map { it - 1 }.toSet()
        require(set.isNotEmpty()) { "أدخل أرقام الصفحات" }
        return set
    }

    fun run(c: Context, t: Tool, files: List<Uri>, input: String): String {
        val name = t.name.lowercase() + "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        fun open(u: Uri) = c.contentResolver.openInputStream(u)!!
        fun load(pw: String = "") = open(files[0]).use { PDDocument.load(it, pw) }
        fun savePdf(d: PDDocument) = save(c, "$name.pdf", "application/pdf") { d.save(it) }

        when (t) {
            Tool.OCR -> Unit
            Tool.MERGE -> {
                require(files.size > 1) { "اختر ملفين على الأقل" }
                val merger = PDFMergerUtility()
                val streams = files.map { open(it) }
                try {
                    streams.forEach { merger.addSource(it) }
                    save(c, "$name.pdf", "application/pdf") {
                        merger.destinationStream = it
                        merger.mergeDocuments(MemoryUsageSetting.setupMainMemoryOnly())
                    }
                } finally { streams.forEach { it.close() } }
            }
            Tool.EXTRACT, Tool.DELETE -> load().use { d ->
                val chosen = pages(input, d.numberOfPages)
                val remove = if (t == Tool.DELETE) chosen else (0 until d.numberOfPages).toSet() - chosen
                require(remove.size < d.numberOfPages) { "لا يمكن حذف كل الصفحات" }
                remove.sortedDescending().forEach { d.removePage(it) }
                savePdf(d)
            }
            Tool.ROTATE -> load().use { d -> d.pages.forEach { it.rotation = (it.rotation + 90) % 360 }; savePdf(d) }
            Tool.LOCK -> load().use { d ->
                require(input.isNotEmpty()) { "أدخل كلمة السر" }
                val policy = StandardProtectionPolicy(input, input, AccessPermission())
                policy.encryptionKeyLength = 256
                d.protect(policy); savePdf(d)
            }
            Tool.UNLOCK -> load(input).use { d -> d.isAllSecurityToBeRemoved = true; savePdf(d) }
            Tool.IMG2PDF -> PDDocument().use { d ->
                files.forEach { u ->
                    val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { dec, info, _ ->
                        dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        dec.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / 2000))
                    }
                    val page = PDPage(PDRectangle(b.width.toFloat(), b.height.toFloat()))
                    d.addPage(page)
                    val img = JPEGFactory.createFromImage(d, b, 0.85f)
                    PDPageContentStream(d, page).use { it.drawImage(img, 0f, 0f) }
                    b.recycle()
                }
                savePdf(d)
            }
            Tool.PDF2IMG -> {
                val doc = PdfDoc(c, files[0])
                try {
                    for (i in 0 until doc.count) {
                        val b = doc.render(i, 1600)!!
                        save(c, "${name}_${i + 1}.jpg", "image/jpeg") { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                        b.recycle()
                    }
                } finally { doc.close() }
            }
            Tool.TEXT -> load().use { d ->
                val text = PDFTextStripper().getText(d)
                require(text.isNotBlank()) { "لا يوجد نص قابل للاستخراج (ملف مصوّر)" }
                save(c, "$name.txt", "text/plain") { it.write(text.toByteArray()) }
            }
            Tool.MARK -> load().use { d ->
                require(input.isNotBlank()) { "أدخل نص العلامة" }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 120f; color = Color.argb(75, 110, 110, 110) }
                val b = Bitmap.createBitmap(paint.measureText(input).toInt() + 40, 180, Bitmap.Config.ARGB_8888)
                Canvas(b).drawText(input, 20f, 130f, paint)
                val img = LosslessFactory.createFromImage(d, b)
                d.pages.forEach { page ->
                    val box = page.cropBox
                    val w = box.width * 0.8f
                    val h = w * b.height / b.width
                    PDPageContentStream(d, page, PDPageContentStream.AppendMode.APPEND, true, true).use {
                        it.drawImage(img, box.lowerLeftX + (box.width - w) / 2, box.lowerLeftY + (box.height - h) / 2, w, h)
                    }
                }
                savePdf(d)
            }
        }
        return "تم الحفظ في Download/PdfStudio ✅"
    }
}
