package com.jarvis.mobile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/*
 * Olhos do Jarvis: "abrir câmera" mostra um círculo com a câmera dentro do anel.
 * Depois de 3 segundos ele tira a foto, o Gemini analisa e o Jarvis responde.
 * Se aparecer um QR code na imagem, ele lê na hora (sem foto). "ler QR code" abre a câmera só para QR.
 * QR lido pelo ZXing (biblioteca pequena, funciona sem internet).
 */

/** "abrir câmera" -> "abrir", "fechar câmera" -> "fechar", "ler QR code" -> "qr"; qualquer outra coisa -> null. Só frases curtas. */
object CameraCommand {
    fun parse(text: String): String? {
        val clean = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
        val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 8) return null
        val cam = words.any { it.startsWith("camera") }
        val qr = words.any { it.startsWith("qr") }
        if (qr && words.any { it == "ler" || it == "le" || it == "leia" || it.startsWith("escane") || it.startsWith("scan") }) return "qr"
        if (cam && words.any { it.startsWith("fech") || it.startsWith("deslig") || it.startsWith("desativ") }) return "fechar"
        if (cam && words.any { it.startsWith("abr") || it.startsWith("lig") || it.startsWith("ativ") || it.startsWith("mostr") || it.startsWith("us") }) return "abrir"
        if (Regex("""\bo que (?:voce )?(?:esta|ta) vendo\b""").containsMatchIn(clean)) return "abrir"
        return null
    }
}

/** Procura QR code em cada quadro da câmera (no máximo 4 vezes por segundo, para não pesar no A04). */
private class QrAnalyzer(private val onFound: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
    }
    private var last = 0L

    override fun analyze(image: ImageProxy) {
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - last < 250) return
            last = now
            val plane = image.planes[0] // só o brilho (Y) interessa para ler QR
            val buffer = plane.buffer
            val data = ByteArray(buffer.remaining())
            buffer.get(data)
            val source = PlanarYUVLuminanceSource(data, plane.rowStride, image.height, 0, 0, image.width, image.height, false)
            val result = reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))
            result.text?.takeIf { it.isNotBlank() }?.let(onFound)
        } catch (e: Exception) {
            // nenhum QR neste quadro
        } finally {
            reader.reset()
            image.close()
        }
    }
}

/** Foto da câmera -> JPEG girado do jeito certo e reduzido (lado maior ~1024), para enviar rápido ao Gemini. */
private fun toJpeg(image: ImageProxy): ByteArray? {
    val buffer = image.planes[0].buffer
    val raw = ByteArray(buffer.remaining())
    buffer.get(raw)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1024) sample *= 2
    val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val matrix = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
    val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
    val out = ByteArrayOutputStream()
    rotated.compress(Bitmap.CompressFormat.JPEG, 80, out)
    return out.toByteArray()
}

private val EyeCyan = Color(0xFF19D9FF)

/**
 * O círculo da câmera. Se [qrOnly]: só espera um QR code (até 20 s). Senão: contagem 3-2-1, foto e [onPhoto].
 * [onQr] é chamado se um QR code for lido (em qualquer um dos modos). [onClose] se deu erro ou o tempo acabou.
 */
@Composable
fun CameraEye(
    qrOnly: Boolean,
    onPhoto: (ByteArray) -> Unit,
    onQr: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val owner = ctx as? LifecycleOwner
    val photoCb by rememberUpdatedState(onPhoto)
    val qrCb by rememberUpdatedState(onQr)
    val closeCb by rememberUpdatedState(onClose)
    var ready by remember { mutableStateOf(false) }
    var count by remember { mutableIntStateOf(0) } // 3, 2, 1 na tela; 0 = sem número
    val done = remember { AtomicBoolean(false) } // só uma saída: foto, QR ou fechar
    val main = remember { Handler(Looper.getMainLooper()) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    val providerRef = remember { arrayOfNulls<ProcessCameraProvider>(1) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { providerRef[0]?.unbindAll() }
            executor.shutdown()
        }
    }

    // contagem de 3 segundos, depois a foto
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        if (qrOnly) {
            delay(20_000L)
            if (done.compareAndSet(false, true)) closeCb()
            return@LaunchedEffect
        }
        delay(400L) // a câmera acerta a luz
        for (n in 3 downTo 1) {
            count = n
            delay(1000L)
        }
        count = 0
        if (!done.compareAndSet(false, true)) return@LaunchedEffect
        capture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val bytes = try { toJpeg(image) } catch (e: Throwable) { null } finally { image.close() }
                main.post { if (bytes != null) photoCb(bytes) else closeCb() }
            }

            override fun onError(exception: ImageCaptureException) {
                main.post { closeCb() }
            }
        })
    }

    Box(
        modifier
            .clip(CircleShape)
            .border(2.dp, EyeCyan, CircleShape)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                val view = PreviewView(c).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE // permite recortar em círculo
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
                val future = ProcessCameraProvider.getInstance(c)
                future.addListener({
                    try {
                        val provider = future.get()
                        providerRef[0] = provider
                        val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also {
                                it.setAnalyzer(executor, QrAnalyzer { text ->
                                    if (done.compareAndSet(false, true)) main.post { qrCb(text) }
                                })
                            }
                        provider.unbindAll()
                        if (owner == null) throw IllegalStateException("sem lifecycle")
                        if (qrOnly) provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                        else provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture, analysis)
                        ready = true
                    } catch (e: Exception) {
                        if (done.compareAndSet(false, true)) closeCb()
                    }
                }, ContextCompat.getMainExecutor(c))
                view
            }
        )
        if (count > 0) {
            BasicText(
                count.toString(),
                modifier = Modifier.align(Alignment.Center),
                style = TextStyle(color = EyeCyan, fontSize = 72.sp, fontWeight = FontWeight.Bold)
            )
        }
    }
}
