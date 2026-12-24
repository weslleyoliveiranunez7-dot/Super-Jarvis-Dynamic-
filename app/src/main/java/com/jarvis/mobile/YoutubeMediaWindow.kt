package com.jarvis.mobile

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URLEncoder

private val MediaCyan = Color(0xFF24DFFF)
private val MediaPanel = Color(0xF0091728)

/**
 * Janela multimídia do Jarvis. O conteúdo é servido pelo YouTube; o Jarvis não baixa
 * nem redistribui mídia. A janela permanece independente da conversa/voz principal.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YoutubeMediaWindow(
    query: String,
    kind: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "media-equalizer")
    val levels = (0..19).map { i ->
        val phase by transition.animateFloat(
            initialValue = 0.18f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(
                animation = tween(420 + (i % 5) * 115, delayMillis = i * 37),
                repeatMode = RepeatMode.Reverse
            ),
            label = "bar-$i"
        )
        phase
    }
    val encoded = runCatching { URLEncoder.encode(query, "UTF-8") }.getOrDefault("")
    val target = "https://www.youtube.com/results?search_query=$encoded"

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MediaPanel)
            .border(1.dp, MediaCyan.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(MediaCyan))
            Column(Modifier.weight(1f).padding(start = 9.dp)) {
                BasicText("JARVIS • CENTRAL MULTIMÍDIA",
                    style = TextStyle(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold))
                BasicText(if (kind == "MÚSICA") "YOUTUBE MUSIC / PESQUISA" else "YOUTUBE VIDEO / PESQUISA",
                    style = TextStyle(color = MediaCyan, fontSize = 9.sp, fontWeight = FontWeight.SemiBold))
            }
            BasicText("FECHAR  ×", modifier = Modifier.clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onClose).padding(7.dp),
                style = TextStyle(color = MediaCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold))
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF07111E)).padding(horizontal = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicText(if (kind == "MÚSICA") "♫  $query" else "▶  $query",
                style = TextStyle(color = Color(0xFFD8F7FF), fontSize = 11.sp),
                modifier = Modifier.weight(1f))
            BasicText("LIVE SEARCH", style = TextStyle(color = MediaCyan, fontSize = 8.sp, fontWeight = FontWeight.Bold))
        }
        Spacer(Modifier.height(8.dp))
        AndroidView(
            modifier = Modifier.fillMaxWidth().height(350.dp)
                .clip(RoundedCornerShape(10.dp)),
            factory = { context ->
                WebView(context).apply {
                    setBackgroundColor(AndroidColor.rgb(7, 17, 30))
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = true
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.loadsImagesAutomatically = true
                    webChromeClient = WebChromeClient()
                    webViewClient = WebViewClient()
                    loadUrl(target)
                }
            },
            update = { view ->
                val current = view.url.orEmpty()
                if (!current.contains("search_query=$encoded")) view.loadUrl(target)
            },
            onRelease = { it.stopLoading(); it.destroy() }
        )
        Spacer(Modifier.height(9.dp))
        Row(
            Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(7.dp))
                .background(Color(0xFF07111E)).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            levels.forEach { level ->
                Box(
                    Modifier.weight(1f).padding(horizontal = 1.dp)
                        .height((5 + level * 19).dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MediaCyan.copy(alpha = 0.45f + level * 0.55f))
                )
            }
        }
        BasicText(
            "Equalizador visual • letras sincronizadas reservadas para atualização futura",
            style = TextStyle(color = Color(0xFF8BA8BC), fontSize = 9.sp),
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)
        )
    }
}
