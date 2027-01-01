package com.pdfstudio

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs

@Composable
fun CameraCapture(close: () -> Unit, shot: (Uri) -> Unit) {
    val activity = LocalContext.current as ComponentActivity
    var granted by remember { mutableStateOf(activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    BackHandler(onBack = close)
    if (!granted) {
        Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("نحتاج إذن الكاميرا للتصوير")
            Button({ ask.launch(Manifest.permission.CAMERA) }) { Text("منح الإذن") }
            TextButton(close) { Text("رجوع") }
        }
        return
    }
    val controller = remember {
        LifecycleCameraController(activity).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS)
            cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
        }
    }
    val scope = rememberCoroutineScope()
    var hint by remember { mutableStateOf("ضع وجهك داخل الإطار") }
    var ready by remember { mutableStateOf(false) }
    var front by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf(false) }
    var timer by remember { mutableIntStateOf(0) }
    var auto by remember { mutableStateOf(false) }
    var count by remember { mutableIntStateOf(0) }
    var shooting by remember { mutableStateOf(false) }

    DisposableEffect(controller) {
        val executor = Executors.newSingleThreadExecutor()
        val detector = FaceDetection.getClient()
        controller.setImageAnalysisAnalyzer(executor) { image ->
            try {
                val rotation = image.imageInfo.rotationDegrees
                val w = if (rotation % 180 == 0) image.width else image.height
                val h = if (rotation % 180 == 0) image.height else image.width
                val face = Tasks.await(detector.process(InputImage.fromBitmap(image.toBitmap(), rotation)))
                    .maxByOrNull { it.boundingBox.width() }
                val box = face?.boundingBox
                val problem = when {
                    face == null || box == null -> "ضع وجهك داخل الإطار"
                    box.width() < w * 0.3f -> "اقترب قليلاً"
                    box.width() > w * 0.65f -> "ابتعد قليلاً"
                    abs(box.exactCenterX() - w / 2f) > w * 0.12f || abs(box.exactCenterY() - h * 0.47f) > h * 0.12f -> "وسّط وجهك"
                    abs(face.headEulerAngleZ) > 5 -> "لا تُمِل رأسك"
                    abs(face.headEulerAngleY) > 8 -> "انظر إلى الأمام مباشرة"
                    else -> null
                }
                hint = problem ?: "ممتاز، اثبت"
                ready = problem == null
            } catch (_: Exception) {
            } finally { image.close() }
        }
        controller.bindToLifecycle(activity)
        onDispose { controller.clearImageAnalysisAnalyzer(); controller.unbind(); executor.shutdown(); detector.close() }
    }

    fun shoot() {
        if (shooting) return
        shooting = true
        scope.launch {
            for (i in timer downTo 1) { count = i; delay(1000) }
            count = 0
            val file = File(activity.cacheDir, "portrait_${System.currentTimeMillis()}.jpg")
            controller.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), activity.mainExecutor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(results: ImageCapture.OutputFileResults) { shot(Uri.fromFile(file)) }
                    override fun onError(e: ImageCaptureException) { shooting = false; hint = "تعذّر التصوير" }
                })
        }
    }
    LaunchedEffect(ready, auto) { if (auto && ready) { delay(1200); shoot() } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ PreviewView(it).also { view -> view.controller = controller } }, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width * 0.66f
            val oval = Rect(Offset((size.width - w) / 2, size.height * 0.2f), Size(w, w * 1.35f))
            val shade = Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(Offset.Zero, size)); addOval(oval) }
            drawPath(shade, Color.Black.copy(alpha = 0.55f))
            drawOval(if (ready) Color(0xFF3DDC97) else Color.White, oval.topLeft, oval.size, style = Stroke(4.dp.toPx()))
            val eyes = oval.top + oval.height * 0.43f
            drawLine(Color.White.copy(alpha = 0.6f), Offset(oval.left, eyes), Offset(oval.right, eyes), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 16f)))
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), Arrangement.SpaceBetween) {
            @Composable fun option(label: String, click: () -> Unit) = TextButton(click) { Text(label, color = Color.White) }
            option("إغلاق", close)
            option(if (flash) "الفلاش ✓" else "الفلاش ✗") {
                flash = !flash
                controller.imageCaptureFlashMode = if (flash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
            }
            option("المؤقت $timer ث") { timer = when (timer) { 0 -> 3; 3 -> 10; else -> 0 } }
            option("قلب الكاميرا") {
                front = !front
                controller.cameraSelector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            }
        }
        if (count > 0) Text("$count", Modifier.align(Alignment.Center), color = Color.White, fontSize = 96.sp)
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(20.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
            Text(hint, Modifier.background(if (ready) Jade else Color.Black.copy(alpha = 0.6f), CircleShape).padding(18.dp, 8.dp), color = Color.White)
            Box(Modifier.size(80.dp).border(4.dp, Color.White, CircleShape).padding(9.dp)
                .background(if (shooting) Color.Gray else Color.White, CircleShape).clickable { shoot() })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("التقاط تلقائي ", color = Color.White); Switch(auto, { auto = it })
            }
        }
    }
}
