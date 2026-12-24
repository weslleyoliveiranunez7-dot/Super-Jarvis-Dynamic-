package com.jarvis.mobile

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** Tempo que cada pop-up fica na tela. */
const val POPUP_LIFETIME_MS = 8000L

/** Um pop-up: título curto + resumo simples do que o Jarvis está falando. */
class PopupCard(val id: Long, val title: String, val summary: String, val tag: String = "", val images: List<String> = emptyList(), val lifetimeMs: Long = POPUP_LIFETIME_MS)

private val WindowBody = Color(0xE6061826)
private val WindowBar = Color(0xFF10223A)
private val WindowLine = Color(0xFF19D9FF)

/** Pilha de janelas no topo da tela (no máximo as que a tela principal deixar na lista). */
@Composable
fun PopupStack(cards: List<PopupCard>, onDismiss: (Long) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        cards.forEach { card -> key(card.id) { PopupWindow(card, onDismiss) } }
    }
}

@Composable
private fun PopupWindow(card: PopupCard, onDismiss: (Long) -> Unit) {
    var dragX by remember { mutableFloatStateOf(0f) }
    var shown by remember { mutableStateOf(false) }
    val appear by animateFloatAsState(if (shown) 1f else 0f, tween(220), label = "popup")
    val threshold = with(LocalDensity.current) { 90.dp.toPx() }

    // Some sozinho depois de 8 segundos.
    LaunchedEffect(card.id) {
        shown = true
        delay(card.lifetimeMs)
        onDismiss(card.id)
    }

    val shape = RoundedCornerShape(3.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .offset { IntOffset(dragX.roundToInt(), 0) }
            .graphicsLayer {
                alpha = appear * (1f - min(1f, abs(dragX) / (threshold * 2.5f)))
                // "projeção": a janela abre de cima para baixo, como um holograma ligando
                scaleY = 0.82f + 0.18f * appear
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
            }
            .clip(shape)
            .background(WindowBody)
            .border(1.dp, WindowLine.copy(alpha = 0.4f), shape)
            .holoFrame(WindowLine)
            // puxar para o lado fecha a janela
            .pointerInput(card.id) {
                detectHorizontalDragGestures(
                    onDragEnd = { if (abs(dragX) > threshold) onDismiss(card.id) else dragX = 0f },
                    onDragCancel = { dragX = 0f }
                ) { _, delta -> dragX += delta }
            }
            // um toque na janela não interrompe o Jarvis
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        // barra de título, como janela de computador
        Row(
            Modifier
                .fillMaxWidth()
                .background(WindowBar)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // losango no lugar dos três pontinhos de janela de computador
            Box(Modifier.size(7.dp).graphicsLayer { rotationZ = 45f }.background(WindowLine))
            BasicText(
                card.title,
                style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp).weight(1f)
            )
            if (card.tag.isNotBlank()) {
                BasicText(
                    card.tag.uppercase(),
                    style = TextStyle(color = WindowLine, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
        if (card.summary.isNotBlank()) {
            BasicText(
                card.summary,
                style = TextStyle(color = Color(0xFFD7E6F5), fontSize = 14.sp, lineHeight = 19.sp),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
            )
        }
        // imagens (até 3, lado a lado); as que não carregam somem sem deixar buraco
        val failed = remember(card.id) { mutableStateListOf<String>() }
        val shownImages = card.images.take(3).filter { it !in failed }
        if (shownImages.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                shownImages.forEach { url ->
                    RemoteImage(
                        url,
                        Modifier.weight(1f).height(if (shownImages.size == 1) 150.dp else 110.dp).clip(RoundedCornerShape(6.dp)),
                        onFail = { failed.add(url) }
                    )
                }
            }
        }
    }
}
