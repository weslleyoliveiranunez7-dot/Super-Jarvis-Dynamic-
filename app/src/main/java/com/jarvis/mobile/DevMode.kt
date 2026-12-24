package com.jarvis.mobile

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

/*
 * Modo desenvolvedor: "Jarvis, ativar modo desenvolvedor" / "desativar modo desenvolvedor".
 * O anel continua no centro; em volta aparecem FPS, temperatura, memória, bateria, ondas de áudio,
 * os comandos que acontecem (com a rota usada e o tempo de resposta) e os acertos e erros.
 * Fica desligado ao abrir o app e pesa pouco: as medidas são lidas 1 vez por segundo.
 */

/** Registro central: qualquer parte do app chama DevLog.xxx(); o painel só mostra quando está ligado. */
object DevLog {
    enum class Kind { CMD, OK, ERR, INFO }

    class Entry(val id: Long, val time: String, val kind: Kind, val text: String)

    /** Painel ligado? (lido pela tela principal) */
    var enabled by mutableStateOf(false)

    val entries = mutableStateListOf<Entry>()
    var cmdCount by mutableIntStateOf(0)
    var okCount by mutableIntStateOf(0)
    var errCount by mutableIntStateOf(0)
    var lastLatencyMs by mutableLongStateOf(-1L)
    var lastRoute by mutableStateOf("—")

    private const val MAX_ENTRIES = 40
    private val main = Handler(Looper.getMainLooper())
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private var nextId = 0L
    private var lastCmdAt = 0L

    private fun push(kind: Kind, text: String) {
        val stamp = clock.format(Date())
        main.post {
            entries.add(Entry(nextId++, stamp, kind, text))
            while (entries.size > MAX_ENTRIES) entries.removeAt(0)
        }
    }

    /** O que você falou. Começa a contar o tempo de resposta. */
    fun cmd(text: String) {
        lastCmdAt = SystemClock.elapsedRealtime()
        main.post { cmdCount++ }
        push(Kind.CMD, "\"" + text.trim().take(70) + "\"")
    }

    /** Qual caminho tratou o pedido (agenda, Wikipédia, Gemini...). */
    fun route(name: String) {
        main.post { lastRoute = name }
        push(Kind.INFO, "rota: $name")
    }

    /** O Jarvis falou algo: acerto. Mostra quanto tempo levou desde o pedido, se houver. */
    fun answer(text: String) {
        val started = lastCmdAt
        lastCmdAt = 0L
        val ms = if (started > 0L) SystemClock.elapsedRealtime() - started else -1L
        main.post { okCount++; if (ms >= 0) lastLatencyMs = ms }
        push(Kind.OK, (if (ms >= 0) "$ms ms · " else "") + text.trim().take(60))
    }

    fun err(text: String) {
        lastCmdAt = 0L
        main.post { errCount++ }
        push(Kind.ERR, text.take(90))
    }

    fun info(text: String) = push(Kind.INFO, text)

    /** "ativar modo desenvolvedor" -> true, "desativar/sair do modo desenvolvedor" -> false, outra coisa -> null. */
    fun parseCommand(spoken: String): Boolean? {
        val clean = Normalizer.normalize(spoken.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
        val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 8) return null
        if (words.none { it.startsWith("desenvolv") || it == "dev" }) return null
        if (words.none { it == "modo" }) return null
        return when {
            words.any { it.startsWith("desativ") || it.startsWith("deslig") || it.startsWith("fech") ||
                it.startsWith("sai") || it.startsWith("encerr") || it.startsWith("par") } -> false
            words.any { it.startsWith("ativ") || it.startsWith("abr") || it.startsWith("lig") ||
                it.startsWith("entr") || it.startsWith("mostr") } -> true
            else -> null
        }
    }
}

private val HudCyan = Color(0xFF19D9FF)
private val HudGreen = Color(0xFF28C840)
private val HudRed = Color(0xFFFF5F57)
private val HudYellow = Color(0xFFFEBC2E)
private val HudDim = Color(0xFF6F8CA3)
private val HudPanel = Color(0xCC070D16)
private val Mono = FontFamily.Monospace

private fun mono(size: Int, color: Color = Color.White, bold: Boolean = false) =
    TextStyle(color = color, fontSize = size.sp, fontFamily = Mono, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

/** Medidas do aparelho, atualizadas 1 vez por segundo (só enquanto o painel está aberto). */
private class Metrics {
    var fps by mutableIntStateOf(0)
    var tempC by mutableFloatStateOf(0f)
    var thermal by mutableStateOf("—")
    var batteryPct by mutableIntStateOf(0)
    var charging by mutableStateOf(false)
    var appMb by mutableIntStateOf(0)
    var freeMb by mutableIntStateOf(0)
    var uptime by mutableStateOf("00:00")
    val fpsHist = mutableStateListOf<Float>()
    val tempHist = mutableStateListOf<Float>()
    val ramHist = mutableStateListOf<Float>()
}

private fun pushHist(list: MutableList<Float>, v: Float, max: Int = 40) {
    list.add(v)
    while (list.size > max) list.removeAt(0)
}

private fun readMetrics(ctx: Context, m: Metrics, startedAt: Long) {
    val bat: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    if (bat != null) {
        val t = bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
        m.tempC = t
        val level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        m.batteryPct = if (level >= 0 && scale > 0) level * 100 / scale else 0
        val status = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        m.charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }
    if (Build.VERSION.SDK_INT >= 29) {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        m.thermal = when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "NORMAL"
            PowerManager.THERMAL_STATUS_LIGHT -> "LEVE"
            PowerManager.THERMAL_STATUS_MODERATE -> "MODERADO"
            PowerManager.THERMAL_STATUS_SEVERE -> "SEVERO"
            PowerManager.THERMAL_STATUS_CRITICAL, PowerManager.THERMAL_STATUS_EMERGENCY, PowerManager.THERMAL_STATUS_SHUTDOWN -> "CRÍTICO"
            else -> "—"
        }
    }
    val rt = Runtime.getRuntime()
    m.appMb = ((rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)).toInt()
    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    m.freeMb = (info.availMem / (1024 * 1024)).toInt()
    val sec = (SystemClock.elapsedRealtime() - startedAt) / 1000
    m.uptime = "%02d:%02d".format(sec / 60, sec % 60)
    pushHist(m.tempHist, m.tempC)
    pushHist(m.ramHist, m.appMb.toFloat())
}

/**
 * Painel do modo desenvolvedor, desenhado por cima do anel (que fica no centro).
 * [waveMode]: 0 descanso, 1 ouvindo (microfone), 2 pensando, 3 falando, 4 erro.
 * Em paisagem: métricas à esquerda e comandos à direita (como no desenho). Em retrato: métricas em cima, ondas e comandos embaixo.
 */
@Composable
fun DevHud(stateLabel: String, waveMode: Int, level: () -> Float, wide: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val metrics = remember { Metrics() }
    val startedAt = remember { SystemClock.elapsedRealtime() }
    val currentLevel by rememberUpdatedState(level)
    val currentMode by rememberUpdatedState(waveMode)
    val wave = remember { mutableStateListOf<Float>().apply { repeat(48) { add(0f) } } }
    var clockText by remember { mutableStateOf("") }

    // FPS: conta os quadros que o Android realmente desenhou e publica a cada segundo.
    LaunchedEffect(Unit) {
        var frames = 0
        var windowStart = withFrameNanosCompat()
        while (true) {
            val now = withFrameNanosCompat()
            frames++
            if (now - windowStart >= 1_000_000_000L) {
                metrics.fps = (frames * 1_000_000_000L / (now - windowStart)).toInt()
                pushHist(metrics.fpsHist, metrics.fps.toFloat())
                frames = 0
                windowStart = now
            }
        }
    }
    // Temperatura, memória, bateria e relógio: 1 vez por segundo.
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        while (true) {
            readMetrics(ctx, metrics, startedAt)
            clockText = fmt.format(Date())
            delay(1000)
        }
    }
    // Ondas: microfone quando ouve; onda simulada quando fala (o Android não entrega o áudio da voz dele).
    LaunchedEffect(Unit) {
        var t = 0f
        while (true) {
            t += 0.35f
            val v = when (currentMode) {
                1 -> currentLevel()
                3 -> (0.18f + 0.62f * abs(sin(t * 1.7f)) * (0.55f + 0.45f * abs(sin(t * 0.53f + 1f)))).coerceIn(0f, 1f)
                2 -> 0.12f + 0.08f * abs(sin(t))
                else -> 0.03f
            }
            wave.add(v)
            while (wave.size > 48) wave.removeAt(0)
            delay(70)
        }
    }

    val waveLabel = when (waveMode) {
        1 -> "ENTRADA · MICROFONE"
        3 -> "SAÍDA · VOZ (SIMULADA)"
        2 -> "PROCESSANDO"
        4 -> "ERRO"
        else -> "SILÊNCIO"
    }
    val waveColor = if (waveMode == 4) HudRed else HudCyan

    if (wide) {
        Row(modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.fillMaxHeight().weight(0.27f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HudHeader(clockText)
                MetricsGrid(metrics, 2)
                StatsPanel(stateLabel)
            }
            Box(Modifier.weight(0.46f))
            Column(Modifier.fillMaxHeight().weight(0.27f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WaveStrip(wave, waveLabel, waveColor, 46.dp)
                LogPanel(Modifier.weight(1f), maxLines = 14)
            }
        }
    } else {
        Column(modifier.fillMaxSize().statusBarsPadding().padding(10.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HudHeader(clockText)
                MetricsGrid(metrics, 2)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatsPanel(stateLabel)
                WaveStrip(wave, waveLabel, waveColor, 38.dp)
                LogPanel(Modifier, maxLines = 7)
            }
        }
    }
}

// withFrameNanos sem importar o pacote inteiro de animação nesta função.
private suspend fun withFrameNanosCompat(): Long = androidx.compose.runtime.withFrameNanos { it }

@Composable
private fun HudHeader(clock: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column {
            BasicText("O.J.A.R.V.I.S", style = mono(15, Color.White, true))
            BasicText("MODO DESENVOLVEDOR · v${BuildConfig.VERSION_NAME}", style = mono(8, HudDim))
        }
        BasicText(clock, style = mono(17, Color.White, true))
    }
}

@Composable
private fun MetricsGrid(m: Metrics, columns: Int) {
    val fpsColor = if (m.fps >= 24) HudGreen else if (m.fps >= 15) HudYellow else HudRed
    val tempColor = if (m.tempC < 38f) HudGreen else if (m.tempC < 42f) HudYellow else HudRed
    val batColor = if (m.batteryPct >= 30 || m.charging) HudGreen else if (m.batteryPct >= 15) HudYellow else HudRed
    val tempText = "%.1f".format(Locale.US, m.tempC)
    val batUnit = if (m.charging) "% ⚡" else "%"
    val batBar = m.batteryPct / 100f
    if (columns >= 2) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MetricTile(Modifier.weight(1f), "FPS", "${m.fps}", "", m.fpsHist, fpsColor, 0f, 65f)
                MetricTile(Modifier.weight(1f), "TEMP · ${m.thermal}", tempText, "°C", m.tempHist, tempColor, 25f, 50f)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MetricTile(Modifier.weight(1f), "MEMÓRIA · LIVRE ${m.freeMb} MB", "${m.appMb}", "MB", m.ramHist, HudCyan, 0f, 0f)
                MetricTile(Modifier.weight(1f), "BATERIA", "${m.batteryPct}", batUnit, emptyList(), batColor, 0f, 100f, batBar)
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MetricTile(Modifier.fillMaxWidth(), "FPS", "${m.fps}", "", m.fpsHist, fpsColor, 0f, 65f)
            MetricTile(Modifier.fillMaxWidth(), "TEMPERATURA · ${m.thermal}", tempText, "°C", m.tempHist, tempColor, 25f, 50f)
            MetricTile(Modifier.fillMaxWidth(), "MEMÓRIA DO APP · LIVRE ${m.freeMb} MB", "${m.appMb}", "MB", m.ramHist, HudCyan, 0f, 0f)
            MetricTile(Modifier.fillMaxWidth(), "BATERIA", "${m.batteryPct}", batUnit, emptyList(), batColor, 0f, 100f, batBar)
        }
    }
}

/** Um quadro de medida: nome, valor grande e minigráfico (ou barra, para a bateria). min/max 0 = escala automática. */
@Composable
private fun MetricTile(
    modifier: Modifier, label: String, value: String, unit: String, history: List<Float>,
    color: Color, minV: Float, maxV: Float, bar: Float = -1f
) {
    val shape = RoundedCornerShape(4.dp)
    Column(
        modifier.background(HudPanel, shape).border(1.dp, color.copy(alpha = 0.35f), shape).padding(7.dp)
    ) {
        BasicText(label, style = mono(8, HudDim), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.Bottom) {
            BasicText(value, style = mono(22, color, true))
            if (unit.isNotEmpty()) BasicText(unit, style = mono(10, HudDim), modifier = Modifier.padding(start = 3.dp, bottom = 3.dp))
        }
        Canvas(Modifier.fillMaxWidth().height(16.dp)) {
            if (bar >= 0f) {
                drawRect(color.copy(alpha = 0.18f))
                drawRect(color, size = androidx.compose.ui.geometry.Size(size.width * bar.coerceIn(0f, 1f), size.height))
            } else if (history.size > 1) {
                val lo = if (minV == maxV) history.min() else minV
                val hi = if (minV == maxV) maxOf(history.max(), lo + 1f) else maxV
                val path = Path()
                history.forEachIndexed { i, v ->
                    val x = size.width * i / (history.size - 1)
                    val y = size.height - (v - lo) / (hi - lo) * size.height
                    val yy = y.coerceIn(0f, size.height)
                    if (i == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
                }
                drawPath(path, color, style = Stroke(width = 1.4.dp.toPx()))
            }
        }
    }
}

@Composable
private fun StatsPanel(stateLabel: String) {
    val shape = RoundedCornerShape(4.dp)
    val latency = DevLog.lastLatencyMs
    val latencyColor = if (latency < 0) HudDim else if (latency < 2500) HudGreen else if (latency < 6000) HudYellow else HudRed
    Column(Modifier.fillMaxWidth().background(HudPanel, shape).border(1.dp, HudCyan.copy(alpha = 0.25f), shape).padding(7.dp)) {
        StatRow("ESTADO", stateLabel, HudCyan)
        StatRow("ROTA", DevLog.lastRoute, Color.White)
        StatRow("RESPOSTA", if (latency < 0) "—" else "$latency ms", latencyColor)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            BasicText("PEDIDOS ${DevLog.cmdCount}", style = mono(9, HudCyan))
            BasicText("ACERTOS ${DevLog.okCount}", style = mono(9, HudGreen))
            BasicText("ERROS ${DevLog.errCount}", style = mono(9, if (DevLog.errCount > 0) HudRed else HudDim))
        }
    }
}

@Composable
private fun StatRow(label: String, value: String, color: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        BasicText(label, style = mono(9, HudDim))
        BasicText(value, style = mono(10, color, true), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun WaveStrip(samples: List<Float>, label: String, color: Color, height: Dp) {
    val shape = RoundedCornerShape(4.dp)
    Column(Modifier.fillMaxWidth().background(HudPanel, shape).border(1.dp, color.copy(alpha = 0.3f), shape).padding(horizontal = 7.dp, vertical = 5.dp)) {
        BasicText(label, style = mono(8, HudDim))
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val n = samples.size
            if (n == 0) return@Canvas
            val step = size.width / n
            val mid = size.height / 2f
            samples.forEachIndexed { i, v ->
                val h = (v.coerceIn(0f, 1f) * mid).coerceAtLeast(1f)
                val x = step * i + step / 2f
                drawLine(
                    color.copy(alpha = 0.35f + 0.65f * (i.toFloat() / n)),
                    Offset(x, mid - h), Offset(x, mid + h), strokeWidth = (step * 0.55f).coerceAtLeast(1.5f)
                )
            }
        }
    }
}

/** Comandos que acontecem, com acertos e erros: o mais novo embaixo. */
@Composable
private fun LogPanel(modifier: Modifier, maxLines: Int) {
    val shape = RoundedCornerShape(4.dp)
    val shown = DevLog.entries.takeLast(maxLines)
    Column(
        modifier.fillMaxWidth().background(HudPanel, shape).border(1.dp, HudCyan.copy(alpha = 0.25f), shape).padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        BasicText("COMANDOS · ACERTOS · ERROS", style = mono(8, HudDim))
        if (shown.isEmpty()) BasicText("aguardando comandos…", style = mono(9, HudDim))
        shown.forEach { e ->
            val (icon, color) = when (e.kind) {
                DevLog.Kind.CMD -> "▶" to HudCyan
                DevLog.Kind.OK -> "✓" to HudGreen
                DevLog.Kind.ERR -> "✗" to HudRed
                DevLog.Kind.INFO -> "·" to HudDim
            }
            BasicText(
                "${e.time} $icon ${e.text}",
                style = mono(9, color),
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}
