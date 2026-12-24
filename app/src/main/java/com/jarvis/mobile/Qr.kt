package com.jarvis.mobile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/** Pedido de QR code: [close] = fechar a janela; senão [text] é o conteúdo do QR. */
class QrCommand(val close: Boolean, val text: String)

/**
 * QR code pela API pública QR Server (grátis, sem chave).
 * Exemplos: "gerar QR code do link github.com" · "crie um QR code com meu pix" · "fechar QR code"
 * O Jarvis abre uma janelinha com a imagem do QR.
 */
object QrService {
    private val MAKE = Regex(
        """^(?:jarvis[, ]+)?(?:gera(?:r)?|gere|cri(?:e|ar|a)|faz(?:er)?|fa[çc]a|me d[êe])\s+(?:um |o )?(?:qr ?-?code|c[óo]digo qr)\s*(?:d[eoa]s?|para|com|sobre|que (?:diz|leva))?\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )

    fun parse(spoken: String): QrCommand? {
        val trimmed = spoken.trim().trimEnd('?', '!').trim()
        MAKE.find(trimmed)?.let { m ->
            val t = m.groupValues[1].trim().take(300)
            if (t.isNotEmpty()) return QrCommand(false, t)
        }
        val clean = Normalizer.normalize(spoken.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
        val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isNotEmpty() && words.size <= 6 &&
            words.any { it.startsWith("qr") } && words.any { it.startsWith("fech") }
        ) return QrCommand(true, "")
        return null
    }

    suspend fun fetch(text: String): Bitmap? = withContext(Dispatchers.IO) {
        var c: HttpURLConnection? = null
        try {
            val url = "https://api.qrserver.com/v1/create-qr-code/?size=400x400&margin=12&format=png&data=" +
                URLEncoder.encode(text, "UTF-8")
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.setRequestProperty("User-Agent", "JarvisMobile/1.0")
            if (c.responseCode !in 200..299) return@withContext null
            c.inputStream.use { BitmapFactory.decodeStream(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            c?.disconnect()
        }
    }
}

private val QrBody = Color(0xF00A1220)
private val QrBar = Color(0xFF10223A)
private val QrLine = Color(0xFF19D9FF)
private val QrMuted = Color(0xFF8AA4BF)
private val QrAmber = Color(0xFFFFB84D)

/** Janela do QR code. [version] sobe a cada pedido para gerar de novo. */
@Composable
fun QrWindow(text: String, version: Int, onClose: () -> Unit, modifier: Modifier = Modifier) {
    var bitmap by remember(version) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(version) { mutableStateOf(false) }

    LaunchedEffect(version) {
        val b = QrService.fetch(text)
        bitmap = b
        failed = b == null
    }

    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(QrBody)
            .border(1.dp, QrLine.copy(alpha = 0.55f), shape)
            // um toque na janela não interrompe o Jarvis
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Row(
            Modifier.fillMaxWidth().background(QrBar).padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(Color(0xFFFF5F57), Color(0xFFFEBC2E), Color(0xFF28C840)).forEach {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(it))
                }
            }
            BasicText(
                "QR Code",
                style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(start = 12.dp).weight(1f)
            )
            BasicText(
                "FECHAR",
                style = TextStyle(color = QrLine, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier
                    .pointerInput(Unit) { detectTapGestures { onClose() } }
                    .padding(horizontal = 6.dp, vertical = 10.dp)
            )
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            val bmp = bitmap
            when {
                bmp != null -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "QR code",
                        modifier = Modifier.size(220.dp).clip(RoundedCornerShape(6.dp)).background(Color.White)
                    )
                }
                failed -> BasicText(
                    "Sem conexão: não consegui gerar o QR code agora.",
                    style = TextStyle(color = QrAmber, fontSize = 14.sp)
                )
                else -> BasicText("Gerando o QR code…", style = TextStyle(color = QrMuted, fontSize = 14.sp))
            }
            BasicText(
                text,
                style = TextStyle(color = QrMuted, fontSize = 12.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}
