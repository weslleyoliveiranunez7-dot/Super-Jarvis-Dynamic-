package com.jarvis.mobile

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Núcleo holográfico do Jarvis (Etapa 1): reator arc do Homem de Ferro com anéis de HUD.
 *
 * mode: 0 = descanso, 1 = ouvindo, 2 = pensando, 3 = respondendo, 4 = erro
 * (mesmos números do waveMode do DevHud).
 *
 * Feito para o Galaxy A04: 30 quadros por segundo em uso, 15 em descanso,
 * um único Path reaproveitado e nenhum objeto novo por quadro além de Offsets pequenos.
 */
@Composable
fun HoloCore(
    color: () -> Color,
    mode: Int,
    level: () -> Float,
    modifier: Modifier = Modifier
) {
    val currentMode by rememberUpdatedState(mode)
    val currentLevel by rememberUpdatedState(level)

    var t by remember { mutableFloatStateOf(0f) }      // tempo em segundos
    var spin by remember { mutableFloatStateOf(0f) }   // ângulo acumulado (radianos)
    var smooth by remember { mutableFloatStateOf(0f) } // volume suavizado da voz
    val tri = remember { Path() }

    LaunchedEffect(Unit) {
        val twoPi = 2f * PI.toFloat()
        var last = withFrameNanos { it }
        var acc = 0f
        while (true) {
            val now = withFrameNanos { it }
            acc += (now - last) / 1_000_000_000f
            last = now
            val interval = if (currentMode == 0) 1f / 15f else 1f / 30f
            if (acc < interval) continue
            val dt = acc.coerceAtMost(0.2f)
            acc = 0f
            val speed = when (currentMode) {
                0 -> 0.35f
                2 -> 2.2f
                4 -> 0.6f
                else -> 1.0f
            }
            t += dt
            // período de 8π: os multiplicadores dos anéis (0,5 / 1 / 2 / 3) fecham a volta sem "pulo"
            spin = (spin + dt * speed) % (8f * twoPi / 2f)
            smooth += (currentLevel() - smooth) * 0.35f
        }
    }

    Canvas(modifier) {
        val c = color()
        val m = currentMode
        val active = m != 0
        val cx = size.width / 2f
        val cy = size.height / 2f
        val center = Offset(cx, cy)
        val r = size.minDimension / 2f * 0.92f
        val tt = t
        val sp = spin
        val spDeg = sp * 180f / PI.toFloat()
        val lv = smooth

        // brilho geral do holograma: tremida leve de projeção; no erro, pisca forte
        var a = if (active) 1f else 0.55f
        a *= 0.94f + 0.06f * sin(tt * 17f)
        if (m == 4) a *= 0.6f + 0.4f * sin(tt * 30f)

        val hair = 1.dp.toPx()
        val mid = 1.6.dp.toPx()
        val heavy = 3.dp.toPx()

        // 1) halo de fundo
        drawCircle(
            brush = Brush.radialGradient(
                listOf(c.copy(alpha = ((if (active) 0.24f else 0.10f) + lv * 0.12f) * a), Color.Transparent),
                center = center, radius = r * 1.12f
            ),
            radius = r * 1.12f,
            center = center
        )

        // 2) anel externo de marcações (gira devagar)
        val ticks = 72
        for (i in 0 until ticks) {
            val ang = i * (2f * PI.toFloat() / ticks) + sp * 0.5f
            val long = i % 6 == 0
            val r1 = r * (if (long) 0.93f else 0.955f)
            val r2 = r * 0.985f
            drawLine(
                color = c.copy(alpha = (if (long) 0.85f else 0.4f) * a),
                start = Offset(cx + cos(ang) * r1, cy + sin(ang) * r1),
                end = Offset(cx + cos(ang) * r2, cy + sin(ang) * r2),
                strokeWidth = if (long) mid else hair
            )
        }

        // 3) barras de áudio em volta (sua voz ouvindo; "voz" simulada quando ele fala)
        if (active) {
            val bars = 48
            val amp = when (m) {
                3 -> 0.5f + 0.25f * sin(tt * 5f)
                1 -> lv
                2 -> 0.12f
                else -> 0.1f
            }
            for (i in 0 until bars) {
                val ang = i * (2f * PI.toFloat() / bars) - sp * 0.25f
                val h = 0.25f + 0.75f * (0.5f + 0.5f * sin(i * 0.9f + tt * 6f))
                val len = r * (0.012f + 0.075f * h * amp.coerceIn(0f, 1f))
                val r0 = r * 0.865f
                drawLine(
                    color = c.copy(alpha = 0.75f * a),
                    start = Offset(cx + cos(ang) * r0, cy + sin(ang) * r0),
                    end = Offset(cx + cos(ang) * (r0 + len), cy + sin(ang) * (r0 + len)),
                    strokeWidth = mid,
                    cap = StrokeCap.Round
                )
            }
        }

        // 4) três arcos grossos girando ao contrário
        run {
            val rr = r * 0.76f
            for (k in 0 until 3) {
                drawArc(
                    color = c.copy(alpha = 0.9f * a),
                    startAngle = -spDeg + k * 120f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(cx - rr, cy - rr),
                    size = Size(rr * 2f, rr * 2f),
                    style = Stroke(width = heavy)
                )
            }
        }

        // 5) anel tracejado (36 traços), gira no sentido oposto
        run {
            val rr = r * 0.67f
            for (k in 0 until 36) {
                drawArc(
                    color = c.copy(alpha = 0.55f * a),
                    startAngle = spDeg * 2f + k * 10f,
                    sweepAngle = 5f,
                    useCenter = false,
                    topLeft = Offset(cx - rr, cy - rr),
                    size = Size(rr * 2f, rr * 2f),
                    style = Stroke(width = hair)
                )
            }
        }

        // 6) círculo fino de apoio
        drawCircle(color = c.copy(alpha = 0.35f * a), radius = r * 0.6f, center = center, style = Stroke(width = hair))

        // 7) radar de "pensando"
        if (m == 2) {
            rotate(degrees = spDeg * 2f, pivot = center) {
                drawCircle(
                    brush = Brush.sweepGradient(
                        listOf(Color.Transparent, c.copy(alpha = 0.38f)),
                        center = center
                    ),
                    radius = r * 0.72f,
                    center = center
                )
            }
        }

        // 8) as 10 bobinas do reator (arcos grossos); pulsam com a voz
        run {
            val rr = r * 0.39f
            val coilAlpha = (0.55f + 0.25f * sin(tt * 3f) + lv * 0.2f).coerceIn(0.3f, 1f)
            for (k in 0 until 10) {
                drawArc(
                    color = c.copy(alpha = coilAlpha * a),
                    startAngle = k * 36f + 5f + (if (m == 2) spDeg else 0f),
                    sweepAngle = 26f,
                    useCenter = false,
                    topLeft = Offset(cx - rr, cy - rr),
                    size = Size(rr * 2f, rr * 2f),
                    style = Stroke(width = r * 0.10f)
                )
            }
        }

        // 9) aro interno + triângulo invertido do reator
        drawCircle(color = c.copy(alpha = 0.9f * a), radius = r * 0.27f, center = center, style = Stroke(width = mid))
        tri.reset()
        val tr = r * 0.2f
        for (k in 0 until 3) {
            val ang = (PI.toFloat() / 2f) + k * (2f * PI.toFloat() / 3f)
            val x = cx + cos(ang) * tr
            val y = cy + sin(ang) * tr
            if (k == 0) tri.moveTo(x, y) else tri.lineTo(x, y)
        }
        tri.close()
        drawPath(tri, Color.White.copy(alpha = 0.75f * a), style = Stroke(width = mid))

        // 10) núcleo brilhante
        val coreR = r * 0.12f * (1f + lv * 0.5f + 0.08f * sin(tt * 3f))
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color.White.copy(alpha = a), c.copy(alpha = 0.55f * a), Color.Transparent),
                center = center, radius = coreR * 2.2f
            ),
            radius = coreR * 2.2f,
            center = center
        )

        // 11) partículas em órbita
        for (i in 0 until 10) {
            val ang = i * 2.399963f + tt * (0.3f + (i % 3) * 0.15f)
            val rad = r * (0.35f + ((i * 37) % 50) / 100f)
            drawCircle(
                color = Color.White.copy(alpha = 0.65f * a),
                radius = 1.3.dp.toPx(),
                center = Offset(cx + cos(ang) * rad, cy + sin(ang) * rad)
            )
        }

        // 12) varredura de hologramas: linhas finas + uma faixa que sobe e desce
        val bandY = cy - r + ((tt * 0.35f) % 1f) * 2f * r
        val dyBand = bandY - cy
        val hwBand = sqrt((r * r - dyBand * dyBand).coerceAtLeast(0f))
        drawLine(
            color = c.copy(alpha = 0.32f * a),
            start = Offset(cx - hwBand, bandY),
            end = Offset(cx + hwBand, bandY),
            strokeWidth = mid
        )
        val step = r / 14f
        var y = cy - r + step
        while (y < cy + r) {
            val dy = y - cy
            val hw = sqrt((r * r - dy * dy).coerceAtLeast(0f))
            drawLine(
                color = c.copy(alpha = 0.05f * a),
                start = Offset(cx - hw, y),
                end = Offset(cx + hw, y),
                strokeWidth = hair
            )
            y += step
        }
    }
}

/**
 * Moldura holográfica (Etapa 2): cantos em colchete + linhas finas de projeção por cima da janela.
 * Desenhada depois do conteúdo, então funciona em qualquer janela sem mexer no corpo dela.
 */
fun Modifier.holoFrame(
    color: Color = Color(0xFF19D9FF),
    arm: Dp = 14.dp,
    lines: Boolean = true
): Modifier = drawWithContent {
    drawContent()
    val w = size.width
    val h = size.height
    val a = minOf(arm.toPx(), w / 3f, h / 3f)
    val sw = 2.dp.toPx()
    val col = color.copy(alpha = 0.95f)
    if (lines) {
        val step = 6.dp.toPx()
        var y = step
        while (y < h) {
            drawLine(color.copy(alpha = 0.05f), Offset(0f, y), Offset(w, y), 1f)
            y += step
        }
    }
    // canto superior esquerdo
    drawLine(col, Offset(0f, 0f), Offset(a, 0f), sw)
    drawLine(col, Offset(0f, 0f), Offset(0f, a), sw)
    // superior direito
    drawLine(col, Offset(w, 0f), Offset(w - a, 0f), sw)
    drawLine(col, Offset(w, 0f), Offset(w, a), sw)
    // inferior esquerdo
    drawLine(col, Offset(0f, h), Offset(a, h), sw)
    drawLine(col, Offset(0f, h), Offset(0f, h - a), sw)
    // inferior direito
    drawLine(col, Offset(w, h), Offset(w - a, h), sw)
    drawLine(col, Offset(w, h), Offset(w, h - a), sw)
}

/**
 * Fundo holográfico da tela (Etapa 2): anéis concêntricos fracos, colchetes nos cantos e régua lateral.
 * É estático (só redesenha quando a cor do estado muda), então não pesa no A04.
 */
@Composable
fun HoloBackdrop(color: () -> Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val c = color()
        val w = size.width
        val h = size.height
        val center = Offset(w / 2f, h / 2f)
        val base = minOf(w, h)
        val hair = 1.dp.toPx()
        // anéis de profundidade
        for (k in 1..4) {
            drawCircle(
                color = c.copy(alpha = 0.06f),
                radius = base * (0.28f + k * 0.14f),
                center = center,
                style = Stroke(width = hair)
            )
        }
        // cruz fina no centro
        drawLine(c.copy(alpha = 0.05f), Offset(0f, center.y), Offset(w, center.y), hair)
        drawLine(c.copy(alpha = 0.05f), Offset(center.x, 0f), Offset(center.x, h), hair)
        // colchetes nos cantos da tela
        val inset = 16.dp.toPx()
        val arm = 28.dp.toPx()
        val sw = 2.dp.toPx()
        val col = c.copy(alpha = 0.5f)
        drawLine(col, Offset(inset, inset), Offset(inset + arm, inset), sw)
        drawLine(col, Offset(inset, inset), Offset(inset, inset + arm), sw)
        drawLine(col, Offset(w - inset, inset), Offset(w - inset - arm, inset), sw)
        drawLine(col, Offset(w - inset, inset), Offset(w - inset, inset + arm), sw)
        drawLine(col, Offset(inset, h - inset), Offset(inset + arm, h - inset), sw)
        drawLine(col, Offset(inset, h - inset), Offset(inset, h - inset - arm), sw)
        drawLine(col, Offset(w - inset, h - inset), Offset(w - inset - arm, h - inset), sw)
        drawLine(col, Offset(w - inset, h - inset), Offset(w - inset, h - inset - arm), sw)
        // régua lateral (marcações no meio das bordas esquerda e direita)
        val tickStep = 10.dp.toPx()
        val count = 15
        for (i in -count..count) {
            val y = center.y + i * tickStep
            val len = if (i % 5 == 0) 10.dp.toPx() else 5.dp.toPx()
            val al = if (i % 5 == 0) 0.4f else 0.2f
            drawLine(c.copy(alpha = al), Offset(inset, y), Offset(inset + len, y), hair)
            drawLine(c.copy(alpha = al), Offset(w - inset, y), Offset(w - inset - len, y), hair)
        }
    }
}
