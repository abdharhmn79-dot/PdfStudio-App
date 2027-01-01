package com.pdfstudio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas

val Jade = Color(0xFF0B8F78)
val Ink = Color(0xFF0F2A33)
val Coral = Color(0xFFE8694A)
val Violet = Color(0xFF5A67D8)
val Amber = Color(0xFFC98A0C)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val mint = Color(0xFFD3F3EA); val deep = Color(0xFF00382D)
    val colors = if (isSystemInDarkTheme()) darkColorScheme(
        primary = Color(0xFF55D6BC), onPrimary = deep, primaryContainer = Color(0xFF0D5345), onPrimaryContainer = mint,
        secondaryContainer = Color(0xFF0D5345), onSecondaryContainer = mint,
        background = Color(0xFF0B1418), surface = Color(0xFF0B1418), surfaceContainerLow = Color(0xFF142127),
        surfaceContainer = Color(0xFF142127), surfaceContainerHigh = Color(0xFF1A2A31), surfaceContainerHighest = Color(0xFF22343C))
    else lightColorScheme(
        primary = Jade, onPrimary = Color.White, primaryContainer = mint, onPrimaryContainer = deep,
        secondaryContainer = mint, onSecondaryContainer = deep, onSurface = Ink, onBackground = Ink,
        background = Color(0xFFF5F7F8), surface = Color(0xFFF5F7F8), surfaceVariant = Color(0xFFE8EEF0),
        surfaceContainerLow = Color.White, surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
        surfaceContainerHighest = Color(0xFFEEF2F4), outlineVariant = Color(0xFFD5DEE1))
    val font = FontFamily(Font(R.font.tajawal_regular), Font(R.font.tajawal_bold, FontWeight.Bold))
    val t = Typography()
    val type = Typography(
        headlineSmall = t.headlineSmall.copy(fontFamily = font), titleLarge = t.titleLarge.copy(fontFamily = font),
        titleMedium = t.titleMedium.copy(fontFamily = font), titleSmall = t.titleSmall.copy(fontFamily = font),
        bodyLarge = t.bodyLarge.copy(fontFamily = font), bodyMedium = t.bodyMedium.copy(fontFamily = font),
        bodySmall = t.bodySmall.copy(fontFamily = font), labelLarge = t.labelLarge.copy(fontFamily = font),
        labelMedium = t.labelMedium.copy(fontFamily = font), labelSmall = t.labelSmall.copy(fontFamily = font))
    MaterialTheme(colorScheme = colors, typography = type, content = content)
}

private fun line(d: String) = ImageVector.Builder("i", 24.dp, 24.dp, 24f, 24f).addPath(
    addPathNodes(d), stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()

object Ic {
    val scan = line("M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M3 12h18")
    val doc = line("M6 3h8l5 5v13H6zM14 3v5h5M9 13h7M9 17h5")
    val grid = line("M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z")
    val id = line("M3 5h18v14H3zM9 9a2 2 0 1 0 0.1 0M6 16c1-3 5-3 6 0M15 10h3M15 14h3")
    val folder = line("M3 6h6l2 3h10v10H3z")
    val edit = line("M4 20l1-4L16 5l3 3L8 19zM14 7l3 3")
    val share = line("M12 15V4M8 8l4-4 4 4M5 13v7h14v-7")
    val moon = line("M20 14A8 8 0 0 1 10 4a8 8 0 1 0 10 10z")
    val merge = line("M7 4v5l5 5 5-5V4M12 14v6")
    val cut = line("M7 2v15h15M2 7h15v15")
    val trash = line("M4 7h16M9 7V4h6v3M6 7l1 14h10l1-14")
    val rotate = line("M19 12a7 7 0 1 1-2-5M17 2v5h-5")
    val image = line("M3 4h18v16H3zM3 16l5-5 5 5 3-3 5 5M15 9h1")
    val text = line("M5 6V4h14v2M12 4v16M9 20h6")
    val lock = line("M6 11h12v10H6zM8 11V7a4 4 0 0 1 8 0v4")
    val unlock = line("M6 11h12v10H6zM8 11V7a4 4 0 0 1 8-1")
    val drop = line("M12 3c4 5 6 8 6 11a6 6 0 0 1-12 0c0-3 2-6 6-11z")
    val next = line("M15 5l-7 7 7 7")
    val back = line("M9 5l7 7-7 7")
    val all = line("M4 12l4 4 6-8M12 16l1 1 7-9")
    val undo = line("M9 5L4 10l5 5M4 10h10a6 6 0 0 1 0 12")
}

val Tool.art: ImageVector get() = when (this) {
    Tool.OCR -> Ic.text; Tool.MERGE -> Ic.merge; Tool.EXTRACT -> Ic.cut; Tool.DELETE -> Ic.trash
    Tool.ROTATE -> Ic.rotate; Tool.IMG2PDF -> Ic.image; Tool.PDF2IMG -> Ic.doc
    Tool.LOCK -> Ic.lock; Tool.UNLOCK -> Ic.unlock; Tool.MARK -> Ic.drop; Tool.TEXT -> Ic.doc
}

@Composable
fun Tile(icon: ImageVector, color: Color, title: String, click: () -> Unit) {
    Column(Modifier.clickable(onClick = click).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(60.dp).background(color.copy(alpha = 0.14f), RoundedCornerShape(20.dp)), Alignment.Center) {
            Icon(icon, null, Modifier.size(28.dp), tint = color)
        }
        Spacer(Modifier.height(6.dp))
        Text(title, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
fun EmptyState(modifier: Modifier, icon: ImageVector, title: String, hint: String) {
    Column(modifier.padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Box(Modifier.size(120.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(40.dp)), Alignment.Center) {
            Icon(icon, null, Modifier.size(60.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(hint, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.outline)
    }
}

// رسم مصغر لتوزيع القالب على الورقة
@Composable
fun TemplateCard(t: Template, on: Boolean, pick: () -> Unit) {
    Column(Modifier.clickable(onClick = pick), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(72.dp, 100.dp).border(if (on) 3.dp else 1.dp,
            if (on) Jade else Color.LightGray, RoundedCornerShape(10.dp)).padding(5.dp)) {
            drawRect(Color.White)
            if (t.slots.isEmpty()) drawRect(Jade.copy(alpha = 0.35f), Offset(size.width * 0.3f, 0f), Size(size.width * 0.4f, size.height))
            else t.slots.forEach {
                drawRoundRect(Jade.copy(alpha = 0.35f), Offset(it[0] / 595f * size.width, (842 - it[1] - it[3]) / 842f * size.height),
                    Size(it[2] / 595f * size.width, it[3] / 842f * size.height), CornerRadius(6f))
            }
        }
        Text(t.title, style = MaterialTheme.typography.labelSmall, color = if (on) Jade else MaterialTheme.colorScheme.outline)
    }
}
