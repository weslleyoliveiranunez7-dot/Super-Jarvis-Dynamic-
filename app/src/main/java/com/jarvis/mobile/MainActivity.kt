package com.jarvis.mobile

import android.Manifest
import android.content.Context
import android.media.AudioManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

// Tempo sem você falar até o Jarvis desligar sozinho.
private const val SILENCE_LIMIT_MS = 12_000L

// Palmas ativam o Jarvis? Desligado: o sensor de palmas rouba o microfone e deixava o "Jarvis" falhando.
// Com a escuta contínua por voz, só "Jarvis" (ou "bom dia") ativa. Mude para true para voltar a alternar voz/palmas.
private const val CLAP_ENABLED = false

// Tempo com o app fora da tela até o Jarvis parar tudo.
private const val BACKGROUND_STOP_MS = 20_000L

// Volume da música do modo bom dia: alto nos intervalos, baixo enquanto o Jarvis fala.
private const val MUSIC_HIGH = 0.7f
private const val MUSIC_LOW = 0.26f

// Velocidade da fala (1.0 = normal). Um pouco mais rápida = respostas que terminam antes.
private const val SPEECH_RATE = 1.08f

/**
 * Fala em streaming: a resposta começa a ser falada frase a frase enquanto o Gemini ainda escreve.
 * Só é mexido na thread principal. Cada frase é uma fala do Android com id "jarvis-GERAÇÃO:N".
 */
private class StreamSpeech {
    var active = false      // há uma resposta sendo falada em streaming
    var token = 0           // sobe a cada pergunta nova ou interrupção: avisos de uma resposta velha são ignorados
    var gen = 0             // geração da fala (mesma de utterGen)
    var queued = 0          // frases enviadas à voz
    var done = 0            // frases que a voz já terminou
    var closed = false      // o Gemini terminou e nada mais será acrescentado
    var reached = 0         // posição do texto até onde a fala já chegou
    val sent = StringBuilder()                // texto já enviado à voz
    val base = HashMap<String, Int>()         // id da frase -> posição onde ela começa no texto todo
    fun begin(newGen: Int) { active = true; gen = newGen; queued = 0; done = 0; closed = false; reached = 0; sent.setLength(0); base.clear() }
    fun cancel() { active = false; token++ }
}

/** Tira símbolos de markdown e espaços repetidos antes de falar. */
private fun cleanForSpeech(text: String): String =
    text.replace(Regex("[*_#`>~]"), "").replace(Regex("\\s+"), " ").trim()

/** Palavras separadas, sem acento e minúsculas. */
private fun normWords(text: String): List<String> =
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^a-z0-9 ]"), " ")
        .split(Regex("\\s+")).filter { it.isNotEmpty() }

/** O reconhecedor escreve "Jarvis" de vários jeitos ("Jarves", "Garvis", "Javis"...): aceita os parecidos. */
private fun isJarvisWord(w: String): Boolean =
    w.startsWith("jarv") || w in setOf("javis", "garvis", "charvis", "jarbis", "jarbas", "djarvis", "jarves", "jarvez")

/** Tira a palavra "Jarvis" da frase e devolve o resto ("Jarvis, que horas são" -> "que horas são"). */
private fun restAfterJarvis(raw: String): String =
    raw.trim().split(Regex("\\s+")).filter { tok -> normWords(tok).none { isJarvisWord(it) } }
        .joinToString(" ").trim()

/** Palavras de "para de falar" que interrompem o Jarvis (além de "Jarvis"). */
private val STOP_WORDS = setOf("pare", "pera", "espera", "espere", "calma", "silencio", "chega", "cala", "calar")

/**
 * Você interrompeu o Jarvis falando? Só vale "Jarvis" ou uma palavra de parar que o próprio Jarvis
 * NÃO esteja dizendo agora (senão o microfone ouviria a voz dele e ele se interromperia sozinho).
 */
private fun isBargeIn(heard: List<String>, spokenNow: String): Boolean {
    val spokenWords = normWords(spokenNow).toSet()
    return heard.any { text ->
        normWords(text).any { (isJarvisWord(it) || it in STOP_WORDS) && it !in spokenWords }
    }
}

/** True se a frase for um comando curto tipo "Jarvis desligar". */
private fun isShutdownCommand(text: String): Boolean {
    val clean = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^a-z0-9 ]"), " ")
    val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
    // só frases curtas, para "como desligar o wi-fi, Jarvis?" não desligar o app
    if (words.isEmpty() || words.size > 4) return false
    return words.any { it.startsWith("jarv") } && words.any { it.startsWith("deslig") }
}

/** Palavras que indicam criar/apagar: nesses casos "hoje" NÃO é um pedido para ver a agenda. */
private val AGENDA_EDIT_WORDS = setOf(
    "cria", "criar", "crie", "marca", "marcar", "marque", "anota", "anotar", "anote",
    "apaga", "apagar", "apague", "cancela", "cancelar", "cancele",
    "desmarca", "desmarcar", "desmarque", "salva", "salvar", "agende", "agendar"
)

/** "ver agendas de hoje", "agenda de hoje", "o que tenho hoje"... -> true. Só frases curtas. */
private fun isTodayAgendaCommand(text: String): Boolean {
    val clean = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
    val words = clean.split(" ").filter { it.isNotEmpty() }
    if (words.isEmpty() || words.size > 8) return false
    if ("hoje" !in words) return false
    if (words.any { it in AGENDA_EDIT_WORDS }) return false
    // "abrir agenda" / "fechar agenda" têm o comando deles
    if (words.any { it.startsWith("abr") || it.startsWith("fech") }) return false
    val about = words.any { it.startsWith("agend") || it.startsWith("compromiss") } ||
        clean.contains("o que tenho hoje") || clean.contains("o que eu tenho hoje")
    return about
}

/** "abrir agenda" -> "abrir", "fechar agenda" -> "fechar"; qualquer outra coisa -> null. Só frases curtas. */
private fun agendaCommand(text: String): String? {
    val clean = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^a-z0-9 ]"), " ")
    val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty() || words.size > 7) return null
    if (words.none { it.startsWith("agend") }) return null
    return when {
        words.any { it.startsWith("fech") } -> "fechar"
        words.any { it.startsWith("abr") || it.startsWith("mostr") || it.startsWith("exib") } -> "abrir"
        else -> null
    }
}

/** "abrir clima" -> "abrir", "fechar clima" -> "fechar"; qualquer outra coisa -> null. Só frases curtas. */
private fun weatherCommand(text: String): String? {
    val clean = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^a-z0-9 ]"), " ")
    val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty() || words.size > 7) return null
    if (words.none { it.startsWith("clima") }) return null
    return when {
        words.any { it.startsWith("fech") } -> "fechar"
        words.any { it.startsWith("abr") || it.startsWith("mostr") || it.startsWith("exib") } -> "abrir"
        else -> null
    }
}

/** "abrir Olho de Deus" -> "abrir", "fechar Olho de Deus" -> "fechar"; qualquer outra coisa -> null. Só frases curtas. */
private fun olhoCommand(text: String): String? {
    val clean = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^a-z0-9 ]"), " ")
    val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty() || words.size > 8) return null
    if (words.none { it.startsWith("olho") } || words.none { it.startsWith("deus") }) return null
    return when {
        words.any { it.startsWith("fech") } -> "fechar"
        words.any { it.startsWith("abr") || it.startsWith("mostr") || it.startsWith("exib") } -> "abrir"
        else -> null
    }
}

/** "ler notificações", "quantas notificações tenho", "resumo das notificações"... -> true. Só frases curtas. */
private fun isNotificationCommand(text: String): Boolean {
    val clean = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^a-z0-9 ]"), " ")
    val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty() || words.size > 9) return false
    if (words.none { it.startsWith("notific") }) return false
    val ask = setOf("le", "ler", "leia", "ver", "veja", "quais", "quantas", "resumo", "resume", "resumir",
        "tenho", "tem", "mostra", "mostrar", "fala", "falar", "diga", "dizer", "novas")
    return words.any { it in ask }
}

// Verdadeiro enquanto o app está aberto na tela (o sensor de palmas só funciona assim).
private val appForeground = mutableStateOf(true)

// INACTIVE = descanso, esperando "Jarvis" ou duas palmas.
private enum class JarvisState { INACTIVE, LISTENING, THINKING, RESPONDING, ERROR }

// Nome do estado para o modo desenvolvedor.
private fun stateLabel(s: JarvisState) = when (s) {
    JarvisState.INACTIVE -> "DESCANSO"
    JarvisState.LISTENING -> "OUVINDO"
    JarvisState.THINKING -> "PENSANDO"
    JarvisState.RESPONDING -> "FALANDO"
    JarvisState.ERROR -> "ERRO"
}

// Número do estado para o núcleo holográfico (Holo.kt), igual ao waveMode do modo desenvolvedor.
private fun stateCode(s: JarvisState) = when (s) {
    JarvisState.INACTIVE -> 0
    JarvisState.LISTENING -> 1
    JarvisState.THINKING -> 2
    JarvisState.RESPONDING -> 3
    JarvisState.ERROR -> 4
}

private val Blue = Color(0xFF168BFF)
private val Cyan = Color(0xFF19D9FF)
private val Amber = Color(0xFFFFC83D)
private val Red = Color(0xFFFF414D)
private val Grey = Color(0xFF777F8D)
private val Background = Color(0xFF02050B)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Tela sempre acesa com o app aberto, para o sensor de palmas continuar ouvindo.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        IslandBus.pending.value = intent?.getStringExtra("cmd")
        setContent { JarvisHome() }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("cmd")?.let { IslandBus.pending.value = it }
    }

    override fun onResume() {
        super.onResume()
        appForeground.value = true
    }

    override fun onPause() {
        appForeground.value = false
        super.onPause()
    }
}

@Composable
private fun JarvisHome() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val main = remember { Handler(Looper.getMainLooper()) }

    var state by remember { mutableStateOf(JarvisState.INACTIVE) }
    var level by remember { mutableFloatStateOf(0f) } // volume da sua voz (0..1), só para animar o anel
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var wakeRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var geminiJob by remember { mutableStateOf<Job?>(null) }
    var delayedStart by remember { mutableStateOf<Job?>(null) }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var agendaOpen by remember { mutableStateOf(false) } // janela da agenda aberta?
    var agendaVersion by remember { mutableIntStateOf(0) } // sobe quando a agenda muda (a janela se atualiza)
    var weatherOpen by remember { mutableStateOf(false) } // pop-up do clima aberto?
    var weatherVersion by remember { mutableIntStateOf(0) } // sobe a cada "abrir clima" (busca o clima de novo)
    var olhoOpen by remember { mutableStateOf(false) } // janela do Olho de Deus aberta?
    var qrOpen by remember { mutableStateOf(false) } // janela do QR code aberta?
    var roboOpen by remember { mutableStateOf(false) } // pop-up com a câmera do robô trabalhando aberto?
    var roboPedido by remember { mutableStateOf(RoboPedido(RoboModo.PROGRAMAR, "")) }
    var roboVersion by remember { mutableIntStateOf(0) } // muda a cada pedido novo
    val casaPrefs = remember { context.getSharedPreferences("robo", Context.MODE_PRIVATE) }
    var casaOpen by remember { mutableStateOf(casaPrefs.getBoolean("casa", false)) } // widget da casa do robô (lembra entre aberturas)
    var casaGrande by remember { mutableStateOf(false) }
    fun setCasa(v: Boolean) { casaOpen = v; casaPrefs.edit().putBoolean("casa", v).apply() }
    var cameraOpen by remember { mutableStateOf(false) } // círculo da câmera aberto?
    var cameraVersion by remember { mutableIntStateOf(0) }
    var cameraQrOnly by remember { mutableStateOf(false) }
    var qrText by remember { mutableStateOf("") }
    var investigateAwaiting by remember { mutableStateOf(false) } // disse só "investigue": o próximo que ele falar é o assunto
    var qrVersion by remember { mutableStateOf(0) }
    // pede a localização só quando você pergunta por lugares perto (Overpass)
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    // Modo bom dia (7h–9h): música + clima + agenda + notificações + notícias + frase
    var morningRunning by remember { mutableStateOf(false) }
    var morningJob by remember { mutableStateOf<Job?>(null) }
    var morningWeather by remember { mutableStateOf<WeatherInfo?>(null) } // clima já buscado, para o pop-up abrir pronto
    val loadingItems = remember { mutableStateListOf<Pair<String, Boolean>>() } // pop-up "carregando"
    val speechWaiter = remember { arrayOfNulls<() -> Unit>(1) } // quem espera a fala terminar (modo bom dia)
    val morningAction = remember { mutableStateOf<(Boolean) -> Unit>({}) }
    val currentSpeech = remember { arrayOf("") } // o que o Jarvis está dizendo agora (para ignorar o próprio eco)
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val mutedStreams = remember { mutableListOf<Int>() } // canais que EU silenciei (para devolver depois)
    val player = remember { MorningPlayer(context) }

    // Pop-ups: aparecem conforme o Jarvis fala (cada um tem a posição do texto em que entra).
    val popups = remember { mutableStateListOf<PopupCard>() }
    var mediaPopupQuery by remember { mutableStateOf<String?>(null) }
    var mediaPopupKind by remember { mutableStateOf("VÍDEO") }
    // navegador do Jarvis (v1.26.0): avisos de download viram pop-ups
    val nav = remember { NavState(context) { titulo, resumo -> popups.add(PopupCard(System.nanoTime(), titulo, resumo, "Navegador")) } }
    val pendingCards = remember { mutableListOf<Pair<Int, PopupCard>>() }
    val cardJobs = remember { mutableListOf<Job>() }
    val cardId = remember { LongArray(1) }
    var shownCards by remember { mutableIntStateOf(0) }
    val rangeAction = remember { mutableStateOf<(Int) -> Unit>({}) } // "a fala chegou nesta posição do texto"

    // Modo conversa: depois que o Jarvis fala, ele volta a ouvir sozinho.
    var conversing by remember { mutableStateOf(false) }
    var watchdog by remember { mutableStateOf<Job?>(null) }   // relógio dos 8 segundos
    var userSpeaking by remember { mutableStateOf(false) }
    val silenceStart = remember { LongArray(1) }
    val history = remember { mutableListOf<Pair<String, String>>() } // memória da conversa
    val afterSpeech = remember { mutableStateOf<() -> Unit>({}) }

    // Sensor de duas palmas: ativa o Jarvis quando ele está em descanso.
    val clapAction = remember { mutableStateOf<() -> Unit>({}) }
    val wakeAction = remember { mutableStateOf<() -> Unit>({}) }
    val clap = remember { ClapDetector { clapAction.value() } }
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    // Contadores para ignorar avisos "velhos" (de uma fala ou escuta que já foi cancelada).
    // É isso que evita o app se confundir e entrar em loop.
    val recGen = remember { AtomicInteger(0) }
    val utterGen = remember { AtomicInteger(0) }
    val streamSp = remember { StreamSpeech() }

    // O fim da fala em streaming só vale quando o Gemini terminou E a voz acabou todas as frases.
    fun streamCheck() {
        if (streamSp.active && streamSp.closed && streamSp.done >= streamSp.queued) {
            streamSp.active = false
            afterSpeech.value()
        }
    }
    fun isCur(id: String?) = id != null && id.substringBefore(':') == "jarvis-${utterGen.get()}"

    DisposableEffect(context) {
        var engineRef: TextToSpeech? = null
        engineRef = TextToSpeech(context) { code ->
            val engine = engineRef
            if (code == TextToSpeech.SUCCESS && engine != null) {
                val result = engine.setLanguage(Locale("pt", "BR"))
                ttsReady = result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED
                engine.setSpeechRate(SPEECH_RATE)
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        main.post {
                            if (isCur(utteranceId) && state != JarvisState.ERROR) {
                                state = JarvisState.RESPONDING
                                val b = utteranceId?.let { streamSp.base[it] } ?: 0
                                if (b > streamSp.reached) streamSp.reached = b
                                rangeAction.value(b)
                            }
                        }
                    }
                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                        main.post {
                            if (isCur(utteranceId)) {
                                val at = (utteranceId?.let { streamSp.base[it] } ?: 0) + start
                                if (at > streamSp.reached) streamSp.reached = at
                                rangeAction.value(at)
                            }
                        }
                    }
                    override fun onDone(utteranceId: String?) {
                        main.post {
                            if (isCur(utteranceId)) {
                                if (utteranceId?.contains(':') == true) { if (streamSp.active) { streamSp.done++; streamCheck() } }
                                else afterSpeech.value()
                            }
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        main.post {
                            if (isCur(utteranceId)) {
                                streamSp.active = false
                                conversing = false
                                state = JarvisState.ERROR
                                speechWaiter[0]?.let { speechWaiter[0] = null; it() }
                            }
                        }
                    }
                    override fun onStop(utteranceId: String?, interrupted: Boolean) {}
                })
            }
        }
        tts = engineRef
        onDispose {
            recGen.incrementAndGet()
            recognizer?.let { it.cancel(); it.destroy() }
            recognizer = null
            wakeRecognizer?.let { it.cancel(); it.destroy() }
            wakeRecognizer = null
            ElevenVoice.stop()
            PreviewPlayer.stop()
            engineRef?.stop()
            engineRef?.shutdown()
            tts = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            clap.stop(); player.stop()
            mutedStreams.toList().forEach { runCatching { audio.adjustStreamVolume(it, AudioManager.ADJUST_UNMUTE, 0) } }
            mutedStreams.clear()
        }
    }

    // Modo desenvolvedor: registra cada mudança de estado.
    LaunchedEffect(state) { DevLog.info("estado → ${stateLabel(state)}") }

    // Erro vira só um clarão vermelho no anel e volta ao normal sozinho.
    LaunchedEffect(state) {
        if (state == JarvisState.ERROR) {
            delay(1800)
            if (state == JarvisState.ERROR) state = JarvisState.INACTIVE
        }
    }

    // Mostra os pop-ups já "vencidos" (até o índice dado), no máximo 3 na tela.
    fun revealUpTo(index: Int) {
        while (shownCards <= index && shownCards < pendingCards.size) {
            popups.add(pendingCards[shownCards].second)
            shownCards++
            while (popups.size > 3) popups.removeAt(0)
        }
    }

    // Cancela os pop-ups que ainda iam aparecer (os que já estão na tela somem sozinhos em 8 s).
    fun cancelPendingCards() {
        cardJobs.forEach { it.cancel() }
        cardJobs.clear()
        pendingCards.clear()
        shownCards = 0
    }

    rangeAction.value = { offset ->
        var idx = -1
        pendingCards.forEachIndexed { i, pair -> if (pair.first <= offset) idx = i }
        if (idx >= 0) revealUpTo(idx)
    }

    fun stopSpeaking() {
        // interrompeu no meio de uma resposta em streaming: o Gemini ainda estava escrevendo, então cancela o pedido
        if (streamSp.active) geminiJob?.cancel()
        streamSp.cancel()
        PreviewPlayer.stop()
        ElevenVoice.stop()
        cancelPendingCards()
        utterGen.incrementAndGet() // a fala atual passa a ser "velha": nenhum aviso dela é aceito
        tts?.stop()
    }

    fun speak(text: String, cards: List<Pair<Int, PopupCard>> = emptyList()) {
        streamSp.cancel() // uma fala normal sempre vale mais que um streaming velho
        val engine = tts
        if ((engine == null || !ttsReady) && !ElevenVoice.enabled) {
            DevLog.err("voz do Android (TTS) indisponível")
            conversing = false
            state = JarvisState.ERROR
            return
        }
        val clean = cleanForSpeech(text).take(3500)
        if (clean.isBlank()) {
            conversing = false
            state = JarvisState.INACTIVE
            return
        }
        currentSpeech[0] = clean
        if (clean != Personality.ERROR_LINE) DevLog.answer(clean)
        cancelPendingCards()
        // toda fala do Jarvis tem pop-up: se não veio nenhum, cria um com o próprio texto
        val effectiveCards = cards.ifEmpty {
            cardId[0]++
            val words = clean.split(" ")
            val summary = if (words.size <= 18) clean else words.take(18).joinToString(" ") + "…"
            listOf(0 to PopupCard(cardId[0], "Jarvis", summary))
        }
        pendingCards.addAll(effectiveCards.filter { it.first < clean.length })
        val id = "jarvis-${utterGen.incrementAndGet()}"
        state = JarvisState.RESPONDING

        // Voz do Android (reserva): fala e mostra os pop-ups conforme o texto avança.
        fun speakWithAndroid() {
            if (engine == null || !ttsReady) {
                DevLog.err("voz do Android (TTS) indisponível")
                conversing = false
                state = JarvisState.ERROR
                speechWaiter[0]?.let { speechWaiter[0] = null; it() }
                return
            }
            engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, id)
            // Plano B: se o Android não avisar o progresso da fala, mostra por tempo estimado.
            pendingCards.forEachIndexed { i, pair ->
                cardJobs.add(scope.launch {
                    delay(600L + pair.first * 85L)
                    if (id == "jarvis-${utterGen.get()}") revealUpTo(i)
                })
            }
        }

        // Voz do ElevenLabs: baixa o áudio (ou pega do cache) e toca; se algo falhar, cai na voz do Android.
        if (ElevenVoice.enabled && clean.length <= ElevenVoice.MAX_CHARS) {
            scope.launch {
                val file = ElevenVoice.fetch(context, clean)
                if (id != "jarvis-${utterGen.get()}") return@launch // você interrompeu enquanto o áudio vinha
                if (file == null) { speakWithAndroid(); return@launch }
                ElevenVoice.play(
                    file,
                    onStart = {
                        if (id == "jarvis-${utterGen.get()}") {
                            rangeAction.value(0)
                            pendingCards.forEachIndexed { i, pair ->
                                cardJobs.add(scope.launch {
                                    delay(pair.first * 70L)
                                    if (id == "jarvis-${utterGen.get()}") revealUpTo(i)
                                })
                            }
                        }
                    },
                    onEnd = { ok ->
                        if (id == "jarvis-${utterGen.get()}") {
                            if (ok) afterSpeech.value() else speakWithAndroid()
                        }
                    }
                )
            }
        } else {
            speakWithAndroid()
        }
    }

    // ---------- fala em streaming ----------
    /** Manda UMA frase à voz do Android assim que o Gemini a escreve (a primeira corta qualquer fala; as outras entram na fila). */
    fun streamSentence(sentence: String, myToken: Int): Boolean {
        if (myToken != streamSp.token) return false // resposta velha (você interrompeu ou perguntou outra coisa)
        val engine = tts
        val clean = cleanForSpeech(sentence)
        if (clean.isBlank() || engine == null || !ttsReady) return false
        val first = !streamSp.active
        if (first) {
            cancelPendingCards()
            streamSp.begin(utterGen.incrementAndGet())
            state = JarvisState.RESPONDING
        }
        val id = "jarvis-${streamSp.gen}:${streamSp.queued}"
        streamSp.base[id] = if (streamSp.sent.isEmpty()) 0 else streamSp.sent.length + 1
        if (streamSp.sent.isNotEmpty()) streamSp.sent.append(' ')
        streamSp.sent.append(clean)
        streamSp.queued++
        currentSpeech[0] = streamSp.sent.toString().take(3500) // para ignorar o próprio eco
        engine.speak(clean, if (first) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
        return true
    }

    /**
     * O Gemini terminou. [text] é a fala completa (appended = false) ou uma fala EXTRA para juntar ao que já foi dito
     * (appended = true: resultado de ferramenta, aviso de erro). Fala o que faltar, põe os pop-ups e libera o fim da fala.
     */
    fun streamFinish(text: String, cards: List<Pair<Int, PopupCard>>, appended: Boolean, myToken: Int) {
        if (myToken != streamSp.token || !streamSp.active) return
        val full = cleanForSpeech(text)
        val cardBase: Int
        if (appended) {
            cardBase = streamSp.sent.length + 1
            streamSentence(full, myToken)
        } else {
            cardBase = 0
            val said = streamSp.sent.toString()
            // normalmente já foi tudo dito; só fala o que sobrou se o texto final começar igual ao que já saiu
            if (full.length > said.length && full.startsWith(said)) streamSentence(full.substring(said.length).trim(), myToken)
        }
        DevLog.answer(streamSp.sent.toString())
        val gen = streamSp.gen
        val shifted = cards.map { (it.first + cardBase) to it.second }
        val effective = shifted.ifEmpty {
            cardId[0]++
            val words = full.split(" ")
            listOf(0 to PopupCard(cardId[0], "Jarvis", if (words.size <= 18) full else words.take(18).joinToString(" ") + "…"))
        }
        pendingCards.addAll(effective.filter { it.first < streamSp.sent.length })
        // o que já foi dito aparece agora; o resto entra conforme a fala avança (com plano B por tempo estimado)
        var idx = -1
        pendingCards.forEachIndexed { i, pair -> if (pair.first <= streamSp.reached) idx = i }
        if (idx >= 0) revealUpTo(idx)
        pendingCards.forEachIndexed { i, pair ->
            cardJobs.add(scope.launch {
                delay(600L + pair.first * 85L)
                if (gen == utterGen.get()) revealUpTo(i)
            })
        }
        streamSp.closed = true
        streamCheck()
    }

    /** Fala o texto: se uma resposta em streaming está em andamento, continua nela; senão, fala normalmente. */
    fun sayOrStream(text: String, cards: List<Pair<Int, PopupCard>> = emptyList(), appended: Boolean, myToken: Int) {
        if (streamSp.active && streamSp.token == myToken) streamFinish(text, cards, appended, myToken)
        else speak(text, cards)
    }

    // Escolher a pasta do cofre do Obsidian (uma vez só; o Android guarda a permissão)
    val obsidianLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val ok = ObsidianStore.connect(context, uri)
            speak(
                if (ok) "Obsidian conectado, ${Personality.ADDRESS}. Cofre: ${ObsidianStore.vaultName(context)}."
                else "Não consegui acessar essa pasta, ${Personality.ADDRESS}."
            )
        }
    }

    // Biblioteca de Alexandria: escolher a pasta dos livros (uma vez só)
    val alexandriaLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val ok = AlexandriaStore.connect(context, uri)
            if (ok) AlexandriaStore.warmUp(context)
            speak(
                if (ok) "Biblioteca de Alexandria conectada, ${Personality.ADDRESS}. Pasta: ${AlexandriaStore.folderName(context)}."
                else "Não consegui acessar essa pasta, ${Personality.ADDRESS}."
            )
        }
    }

    // Olhos: "abrir câmera" (foto depois de 3 s, análise pelo Gemini) e "ler QR code"
    val cameraPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            cameraVersion++
            cameraOpen = true
            speak(if (cameraQrOnly) "Aponte para o QR code, ${Personality.ADDRESS}." else "Abrindo a câmera, ${Personality.ADDRESS}.")
        } else {
            speak("Preciso da permissão da câmera para enxergar, ${Personality.ADDRESS}.")
        }
    }

    // Agenda -> calendário do celular: pede a permissão uma vez e depois sincroniza sozinho
    val calendarPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) {
            scope.launch { CalendarSync.syncAll(context); agendaVersion++ }
        } else {
            speak("Sem a permissão do calendário, só guardo os compromissos aqui no Jarvis, ${Personality.ADDRESS}.")
        }
    }
    LaunchedEffect(Unit) { if (CalendarSync.hasPermission(context)) CalendarSync.syncAll(context) }

    fun syncCalendar() {
        if (CalendarSync.hasPermission(context)) scope.launch { CalendarSync.syncAll(context) }
        else calendarPermLauncher.launch(CalendarSync.PERMISSIONS)
    }

    fun openCamera(qrOnly: Boolean) {
        cameraQrOnly = qrOnly
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            cameraVersion++
            cameraOpen = true
            speak(if (qrOnly) "Aponte para o QR code, ${Personality.ADDRESS}." else "Abrindo a câmera, ${Personality.ADDRESS}.")
        } else {
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // a foto foi tirada: o Gemini olha a imagem e o Jarvis responde
    fun analyzePhoto(jpeg: ByteArray) {
        cameraOpen = false
        watchdog?.cancel()
        state = JarvisState.THINKING
        geminiJob?.cancel()
        geminiJob = scope.launch {
            try {
                val answer = GeminiService.ask(
                    history.toList(),
                    "Tirei esta foto agora com a câmera do celular. Diga em poucas frases o que você vê e analise de forma útil. " +
                        "Se houver texto visível, leia o principal. Se houver QR code ou código de barras, mencione.",
                    MemoryStore.asPrompt(context), false, jpeg
                )
                val text = answer.parts.joinToString(" ") { it.speech }
                history.add("user" to "[foto tirada pela câmera]")
                history.add("model" to text)
                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                val cards = ArrayList<Pair<Int, PopupCard>>()
                var offset = 0
                for (part in answer.parts) {
                    cardId[0]++
                    cards.add(offset to PopupCard(cardId[0], part.title, part.summary, "Câmera"))
                    offset += cleanForSpeech(part.speech).length + 1
                }
                speak(text, cards)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                speak("Não consegui analisar a foto, ${Personality.ADDRESS}.")
            }
        }
    }

    // Ler arquivos (imagem, PDF, Word, Excel, PowerPoint, texto, áudio...): o Android abre o seletor e o Gemini lê
    fun readPickedFile(uri: android.net.Uri) {
        watchdog?.cancel()
        delayedStart?.cancel()
        recGen.incrementAndGet()
        recognizer?.cancel()
        userSpeaking = false
        level = 0f
        state = JarvisState.THINKING
        geminiJob?.cancel()
        geminiJob = scope.launch {
            try {
                val file = FileReader.load(context, uri)
                DevLog.route("arquivo: ${file.kind}")
                val answer = FileReader.read(file)
                val text = answer.parts.joinToString(" ") { it.speech }
                history.add("user" to "[arquivo lido: ${file.name}]")
                history.add("model" to text)
                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                val cards = ArrayList<Pair<Int, PopupCard>>()
                var offset = 0
                for (part in answer.parts) {
                    cardId[0]++
                    cards.add(offset to PopupCard(cardId[0], part.title, part.summary, "Arquivo"))
                    offset += cleanForSpeech(part.speech).length + 1
                }
                speak(text, cards)
            } catch (e: CancellationException) {
                throw e
            } catch (e: FileReadException) {
                speak(e.message ?: "Não consegui ler esse arquivo, ${Personality.ADDRESS}.")
            } catch (e: Exception) {
                DevLog.err("arquivo: ${e.javaClass.simpleName} ${e.message.orEmpty().take(70)}")
                speak("Não consegui ler esse arquivo, ${Personality.ADDRESS}.")
            }
        }
    }

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readPickedFile(uri) else speak("Tudo bem, ${Personality.ADDRESS}. Nenhum arquivo escolhido.")
    }

    // um QR code foi lido pela câmera
    fun onCameraQr(text: String) {
        cameraOpen = false
        watchdog?.cancel()
        // QR code Pix: lê os dados, copia o código e abre o Nubank (o pagamento é confirmado lá, no próprio Nubank)
        val pix = PixParser.parse(text)
        if (pix != null) {
            cardId[0]++
            val info = listOfNotNull(pix.amountText ?: "valor livre", pix.name, pix.city.ifBlank { null }).joinToString(" · ")
            val card = listOf(0 to PopupCard(cardId[0], "Pix", info, "Pix"))
            if (!pix.crcOk) {
                speak("Esse QR code Pix parece danificado ou adulterado, ${Personality.ADDRESS}. Não vou abrir o pagamento.", card)
                return
            }
            runCatching {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Pix copia e cola", pix.code))
            }
            speak(
                "QR code Pix de ${pix.amountSpoken} para ${pix.name}. Copiei o código e estou abrindo o Nubank. " +
                    "Confira os dados lá e confirme o pagamento, ${Personality.ADDRESS}.",
                card
            )
            scope.launch {
                delay(4500L) // dá tempo de ouvir o valor e o nome antes de abrir o app
                val launch = context.packageManager.getLaunchIntentForPackage("com.nu.production")
                if (launch != null) runCatching { context.startActivity(launch) }
                else speak("Não encontrei o aplicativo do Nubank neste celular, ${Personality.ADDRESS}.")
            }
            return
        }
        val isLink = text.startsWith("http://") || text.startsWith("https://")
        val host = if (isLink) runCatching { android.net.Uri.parse(text).host }.getOrNull() else null
        val say = when {
            host != null -> "QR code lido. É um link para $host, ${Personality.ADDRESS}."
            else -> "QR code lido. Diz: ${text.take(180)}"
        }
        cardId[0]++
        speak(say, listOf(0 to PopupCard(cardId[0], "QR code lido", text.take(200), "Câmera")))
    }

    // Para tudo e volta ao descanso (toque longo, "Jarvis desligar" ou 8 s de silêncio).
    fun stopAll() {
        if (morningRunning) { // para também o modo bom dia (música, janelas e a sequência)
            morningJob?.cancel()
            morningJob = null
            morningRunning = false
            player.stop()
            loadingItems.clear()
            weatherOpen = false
            qrOpen = false
            agendaOpen = false
            morningWeather = null
            speechWaiter[0] = null
        }
        cameraOpen = false
        conversing = false
        watchdog?.cancel()
        delayedStart?.cancel()
        geminiJob?.cancel()
        recGen.incrementAndGet()
        recognizer?.cancel()
        stopSpeaking()
        userSpeaking = false
        history.clear()
        level = 0f
        state = JarvisState.INACTIVE
    }

    // Começa a contar os 8 segundos de silêncio.
    fun armSilence() {
        watchdog?.cancel()
        silenceStart[0] = SystemClock.elapsedRealtime()
        watchdog = scope.launch {
            delay(SILENCE_LIMIT_MS)
            if (!userSpeaking && !cameraOpen) stopAll()
        }
    }

    // Modo investigue: resposta longa, em várias partes, com um pop-up para cada parte.
    fun runInvestigation(topic: String) {
        watchdog?.cancel()
        DevLog.route("investigue: $topic")
        state = JarvisState.THINKING
        cardId[0]++
        popups.add(PopupCard(cardId[0], "Investigando", topic.replaceFirstChar { it.uppercase() }, "Investigação", lifetimeMs = 10_000L))
        if (!roboOpen) { roboPedido = RoboPedido(RoboModo.PESQUISAR, topic.replaceFirstChar { it.uppercase() }.take(60)); roboVersion++; roboOpen = true }
        while (popups.size > 3) popups.removeAt(0)
        geminiJob = scope.launch {
            try {
                val memories = MemoryStore.asPrompt(context) + ObsidianStore.brainContext(context, topic)
                val result = InvestigateService.run(context, topic, history.toList(), memories)
                if (result == null) {
                    DevLog.err("investigação sem resultado")
                    speak("Peço desculpas, ${Personality.ADDRESS}. Não consegui reunir informações sobre isso agora.")
                    return@launch
                }
                val spokenText = result.parts.joinToString(" ") { it.speech }
                history.add("user" to "Investigue $topic")
                history.add("model" to spokenText)
                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                val cards = ArrayList<Pair<Int, PopupCard>>()
                var offset = 0
                var lastStart = 0
                for (part in result.parts) {
                    cardId[0]++
                    cards.add(
                        offset to PopupCard(
                            cardId[0], part.title, part.summary,
                            if (part.fromMemory) "Memória" else "Investigação", part.images, lifetimeMs = 12_000L
                        )
                    )
                    lastStart = offset
                    offset += cleanForSpeech(part.speech).length + 1
                }
                cardId[0]++
                cards.add(lastStart to PopupCard(cardId[0], "Fontes", result.sources, "Investigação", lifetimeMs = 12_000L))
                speak(spokenText, cards)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DevLog.err("investigação: ${e.javaClass.simpleName} ${e.message.orEmpty().take(70)}")
                speak(Personality.ERROR_LINE)
            }
        }
    }

    // Entende o que você disse e age (comandos do app ou Gemini). Vem do reconhecedor normal
    // ou da frase dita junto com "Jarvis" ("Jarvis, que horas são").
    fun handleSpoken(candidates: List<String>) {
        val spoken = candidates.firstOrNull().orEmpty()
                    DevLog.cmd(spoken)
                    // navegador: "abrir o navegador", "abrir youtube.com", "meus downloads", "abrir github.com numa janela"...
                    // Central multimídia: abre YouTube dentro de uma janela do Jarvis.
                    val mediaWords = normWords(spoken)
                    val asksYoutube = mediaWords.any { it in setOf("youtube", "video", "videos", "clipe", "clipes") }
                    val asksMusic = mediaWords.any { it in setOf("musica", "musicas", "som", "sons", "playlist", "album") }
                    if (asksYoutube || asksMusic) {
                        val cleaned = spoken.replace(Regex("(?i)\\b(jarvis|youtube|abrir|pesquisar|procura|buscar|tocar|reproduzir|video|videos|musica|musicas|clipe|clipes|som|playlist|album)\\b"), " ")
                            .replace(Regex("\\s+"), " ").trim()
                        mediaPopupKind = if (asksMusic && !asksYoutube) "MÚSICA" else "VÍDEO"
                        mediaPopupQuery = cleaned.ifBlank { if (mediaPopupKind == "MÚSICA") "músicas populares" else "vídeos populares" }
                        DevLog.route("central multimídia")
                        speak(if (mediaPopupKind == "MÚSICA") "Abrindo a central de músicas." else "Abrindo os vídeos do YouTube.")
                        return
                    }
                    NavCmd.parse(spoken)?.let { cmd ->
                        watchdog?.cancel()
                        DevLog.route("navegador")
                        speak(nav.executar(cmd))
                        return
                    }
                    // pedido de programar, escrever ou pesquisar: abre o pop-up com a câmera do robô trabalhando (o pedido segue normal)
                    RoboTask.detect(spoken)?.let { roboPedido = it; roboVersion++; roboOpen = true }
                    // "abrir a casa do robô" / "fechar a casa do robô": liga ou desliga o widget, resolvido aqui mesmo
                    RoboTask.casaCmd(spoken)?.let { cmd ->
                        watchdog?.cancel()
                        DevLog.route("casa do robô")
                        setCasa(cmd == "abrir")
                        speak(if (cmd == "abrir") "Abrindo a casa do robô, ${Personality.ADDRESS}." else "Casa do robô fechada, ${Personality.ADDRESS}.")
                        return
                    }
                    // "Jarvis desligar": desliga na hora
                    if (candidates.any { isShutdownCommand(it) }) {
                        roboOpen = false
                        nav.fechar()
                        stopAll()
                        return
                    }
                    // "ativar modo desenvolvedor" / "desativar modo desenvolvedor"
                    val devCmd = candidates.firstNotNullOfOrNull { DevLog.parseCommand(it) }
                    if (devCmd != null) {
                        watchdog?.cancel()
                        DevLog.route("modo desenvolvedor")
                        DevLog.enabled = devCmd
                        speak(
                            if (devCmd) "Modo desenvolvedor ativado, ${Personality.ADDRESS}."
                            else "Modo desenvolvedor desativado, ${Personality.ADDRESS}."
                        )
                        return
                    }
                    // "Jarvis, investigue X": dossiê longo com vários pop-ups (se disse só "investigue", ele pergunta o assunto)
                    if (investigateAwaiting) {
                        investigateAwaiting = false
                        val asked = candidates.map { restAfterJarvis(it) }.firstOrNull { it.isNotBlank() }
                        if (asked != null) {
                            runInvestigation(asked.replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim())
                            return
                        }
                    }
                    val investigations = candidates.mapNotNull { InvestigateService.parse(it) }
                    if (investigations.isNotEmpty()) {
                        val topic = investigations.firstOrNull { it.isNotBlank() }
                        if (topic != null) {
                            runInvestigation(topic)
                        } else {
                            watchdog?.cancel()
                            investigateAwaiting = true
                            speak("O que deseja que eu investigue, ${Personality.ADDRESS}?")
                        }
                        return
                    }
                    // "modo bom dia" (teste, a qualquer hora) ou "bom dia" entre 7h e 9h, uma vez por dia
                    if (candidates.any { MorningMode.isTestCommand(it) }) {
                        DevLog.route("modo bom dia (teste)")
                        morningAction.value(true)
                        return
                    }
                    if (candidates.any { MorningMode.isGreeting(it) } && MorningMode.eligible(context)) {
                        DevLog.route("modo bom dia")
                        morningAction.value(false)
                        return
                    }
                    // "ver agendas de hoje" / "o que tenho hoje": o Jarvis lê os compromissos, cada um com pop-up
                    if (candidates.any { isTodayAgendaCommand(it) }) {
                        watchdog?.cancel()
                        DevLog.route("agenda de hoje")
                        val brief = AgendaStore.todayBrief(context, LocalDate.now(), Personality.ADDRESS)
                        val briefCards = ArrayList<Pair<Int, PopupCard>>()
                        var briefOffset = 0
                        for (part in brief) {
                            cardId[0]++
                            briefCards.add(briefOffset to PopupCard(cardId[0], part.title, part.summary, "Agenda"))
                            briefOffset += cleanForSpeech(part.speech).length + 1
                        }
                        speak(brief.joinToString(" ") { it.speech }, briefCards)
                        return
                    }
                    // "ler notificações": o Jarvis diz quantas são e resume as principais (um pop-up por app)
                    if (candidates.any { isNotificationCommand(it) }) {
                        watchdog?.cancel()
                        DevLog.route("notificações")
                        when (val result = NotificationReader.read(context, Personality.ADDRESS)) {
                            is NotifResult.NoAccess -> {
                                speak("Preciso da sua permissão para ler as notificações, ${Personality.ADDRESS}. Abri a tela de acesso; ative o Jarvis Mobile na lista.")
                                NotificationReader.openAccessSettings(context)
                            }
                            is NotifResult.Connecting ->
                                speak("Ainda estou me conectando às notificações, ${Personality.ADDRESS}. Peça novamente em instantes.")
                            is NotifResult.Ok -> {
                                val notifCards = ArrayList<Pair<Int, PopupCard>>()
                                var notifOffset = 0
                                for (part in result.parts) {
                                    cardId[0]++
                                    notifCards.add(notifOffset to PopupCard(cardId[0], part.title, part.summary, "Notificações"))
                                    notifOffset += cleanForSpeech(part.speech).length + 1
                                }
                                speak(result.parts.joinToString(" ") { it.speech }, notifCards)
                            }
                        }
                        return
                    }
                    // "abrir agenda" / "fechar agenda": resolvido aqui mesmo, sem Gemini
                    val agendaCmd = candidates.firstNotNullOfOrNull { agendaCommand(it) }
                    if (agendaCmd != null) {
                        watchdog?.cancel()
                        DevLog.route("agenda (janela)")
                        agendaOpen = agendaCmd == "abrir"
                        speak(
                            if (agendaOpen) "Abrindo a agenda, ${Personality.ADDRESS}."
                            else "Agenda fechada, ${Personality.ADDRESS}."
                        )
                        return
                    }
                    // "abrir clima" / "fechar clima": resolvido aqui mesmo, sem Gemini
                    val weatherCmd = candidates.firstNotNullOfOrNull { weatherCommand(it) }
                    if (weatherCmd != null) {
                        watchdog?.cancel()
                        DevLog.route("clima")
                        if (weatherCmd == "abrir") {
                            weatherVersion++
                            weatherOpen = true
                            speak("Abrindo o clima de Caldas Brandão, ${Personality.ADDRESS}.")
                        } else {
                            weatherOpen = false
                            speak("Clima fechado, ${Personality.ADDRESS}.")
                        }
                        return
                    }
                    // "abrir câmera" / "fechar câmera" / "ler QR code": os olhos do Jarvis, resolvido aqui mesmo
                    val camCmd = candidates.firstNotNullOfOrNull { CameraCommand.parse(it) }
                    if (camCmd != null) {
                        watchdog?.cancel()
                        DevLog.route("câmera")
                        if (camCmd == "fechar") {
                            cameraOpen = false
                            speak("Câmera fechada, ${Personality.ADDRESS}.")
                        } else {
                            openCamera(camCmd == "qr")
                        }
                        return
                    }
                    // "gerar QR code de ..." / "fechar QR code": QR Server, resolvido aqui mesmo, sem Gemini
                    val qrCmd = candidates.firstNotNullOfOrNull { QrService.parse(it) }
                    if (qrCmd != null) {
                        watchdog?.cancel()
                        DevLog.route("QR code")
                        if (qrCmd.close) {
                            qrOpen = false
                            speak("QR code fechado, ${Personality.ADDRESS}.")
                        } else {
                            qrText = qrCmd.text
                            qrVersion++
                            qrOpen = true
                            speak("Gerando o QR code, ${Personality.ADDRESS}.")
                        }
                        return
                    }
                    // "ler arquivo" / "ler PDF" / "analisar documento" / "ouvir áudio": abre o seletor e o Gemini lê
                    if (candidates.any { FileCommand.parse(it) }) {
                        watchdog?.cancel()
                        DevLog.route("arquivo (seletor)")
                        speak("Escolha o arquivo na tela, ${Personality.ADDRESS}.")
                        fileLauncher.launch(arrayOf("*/*"))
                        return
                    }
                    // "abrir Olho de Deus" / "fechar Olho de Deus": resolvido aqui mesmo, sem Gemini
                    val olhoCmd = candidates.firstNotNullOfOrNull { olhoCommand(it) }
                    if (olhoCmd != null) {
                        watchdog?.cancel()
                        DevLog.route("Olho de Deus")
                        olhoOpen = olhoCmd == "abrir"
                        speak(
                            if (olhoOpen) "Abrindo o Olho de Deus, ${Personality.ADDRESS}."
                            else "Olho de Deus fechado, ${Personality.ADDRESS}."
                        )
                        return
                    }
                    // Ferramentas do celular (timer, alarme, lanterna, bateria, volume, abrir app, rota, busca...)
                    val toolRes = candidates.firstNotNullOfOrNull { Tools.handle(context, it, Personality.ADDRESS) }
                    if (toolRes != null) {
                        watchdog?.cancel()
                        DevLog.route("ferramenta: ${toolRes.route}")
                        toolRes.needs?.let { locationLauncher.launch(arrayOf(it)) }
                        cardId[0]++
                        speak(toolRes.speech, listOf(0 to PopupCard(cardId[0], toolRes.title, toolRes.summary, "Ferramentas")))
                        return
                    }
                    watchdog?.cancel() // você falou: o relógio de silêncio para
                    state = JarvisState.THINKING
                    geminiJob = scope.launch {
                        try {
                            // Biblioteca de Alexandria: conectar a pasta de livros e listar os livros
                            val lib = AlexandriaService.answer(context, spoken) { alexandriaLauncher.launch(null) }
                            if (lib != null) {
                                DevLog.route("Alexandria")
                                history.add("user" to spoken)
                                history.add("model" to lib.speech)
                                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                                cardId[0]++
                                speak(lib.speech, listOf(0 to PopupCard(cardId[0], lib.title, lib.summary, "Biblioteca")))
                                return@launch
                            }
                            // Obsidian (cérebro): conectar, salvar e procurar notas
                            val obs = ObsidianService.answer(context, spoken) { obsidianLauncher.launch(null) }
                            if (obs != null) {
                                DevLog.route("Obsidian")
                                history.add("user" to spoken)
                                history.add("model" to obs.speech)
                                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                                cardId[0]++
                                speak(obs.speech, listOf(0 to PopupCard(cardId[0], obs.title, obs.summary, "Obsidian")))
                                return@launch
                            }
                            // Pokémon (PokéAPI): fala + pop-up com as imagens
                            val poke = PokeService.answer(context, spoken)
                            if (poke != null) {
                                DevLog.route("PokéAPI")
                                history.add("user" to spoken)
                                history.add("model" to poke.speech)
                                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                                cardId[0]++
                                speak(poke.speech, listOf(0 to PopupCard(cardId[0], poke.title, poke.summary, "PokéAPI", poke.images)))
                                return@launch
                            }
                            // trecho de 30 segundos de uma música (iTunes): fala a introdução e toca depois
                            // música inteira: abre a busca pronta no Spotify / YouTube Music
                            val full = PreviewService.full(spoken)
                            if (full != null) {
                                DevLog.route("música completa")
                                history.add("user" to spoken)
                                history.add("model" to full.speech)
                                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                                cardId[0]++
                                speak(full.speech, listOf(0 to PopupCard(cardId[0], full.title, full.summary, "Música")))
                                scope.launch {
                                    delay(2300) // deixa o Jarvis falar antes de o outro app tomar a tela
                                    for (i in full.intents) if (runCatching { context.startActivity(i) }.isSuccess) break
                                }
                                return@launch
                            }
                            val preview = PreviewService.find(context, spoken)
                            if (preview != null) {
                                DevLog.route("iTunes (trecho)")
                                history.add("user" to spoken)
                                history.add("model" to preview.speech)
                                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                                cardId[0]++
                                PreviewPlayer.pendingUrl = preview.url
                                speak(preview.speech, listOf(0 to PopupCard(cardId[0], preview.title, preview.summary, "iTunes", listOfNotNull(preview.artwork))))
                                return@launch
                            }
                            // população (IBGE) e deputados (Câmara): respondidos direto pelas APIs públicas
                            val govRaw = GovService.answer(context, spoken)
                            // "população do Japão" cai no IBGE como município inexistente: aí tenta os países
                            val govMiss = govRaw != null && govRaw.tag == "IBGE" && govRaw.summary.startsWith("Município não encontrado")
                            // países (REST Countries), tradução (MyMemory) e livros (Open Library); falhou = segue para o Gemini
                            val gov = if (govRaw != null && !govMiss) govRaw
                                else CountryService.answer(context, spoken)
                                    ?: TranslateService.answer(context, spoken)
                                    ?: BookService.answer(context, spoken)
                                    ?: AniListService.answer(context, spoken)
                                    ?: PlacesService.answer(context, spoken) {
                                        locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                                    }
                                    ?: TvService.answer(context, spoken)
                                    ?: AnimeService.answer(context, spoken)
                                    ?: HackerNewsService.answer(context, spoken)
                                    ?: MusicService.answer(context, spoken)
                                    ?: SportsService.answer(context, spoken)
                                    ?: F1Service.answer(context, spoken)
                                    ?: govRaw
                            if (gov != null) {
                                DevLog.route("API: ${gov.tag}")
                                history.add("user" to spoken)
                                history.add("model" to gov.speech)
                                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                                cardId[0]++
                                speak(gov.speech, listOf(0 to PopupCard(cardId[0], gov.title, gov.summary, gov.tag)))
                                return@launch
                            }
                            // definição simples ("quem foi...", "o que é..."): tenta a Wikipédia primeiro (mais rápida)
                            val wikiSubject = WikiService.subjectOf(spoken)
                                ?.takeIf { !WikiService.inMemory(MemoryStore.asPrompt(context), it) }
                            val wiki = wikiSubject?.let { WikiService.lookup(context, it) }
                            if (wiki != null) {
                                DevLog.route("Wikipédia")
                                history.add("user" to spoken)
                                history.add("model" to wiki.speech)
                                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                                cardId[0]++
                                speak(wiki.speech, listOf(0 to PopupCard(cardId[0], wiki.title, wiki.summary, "Wikipédia", wiki.images)))
                                return@launch
                            }
                            DevLog.route("Gemini")
                            // Streaming: cada frase da resposta é falada assim que chega (só com a voz do Android; ElevenLabs usa o áudio inteiro)
                            streamSp.token++
                            val myToken = streamSp.token
                            val sink: ((String) -> Unit)? =
                                if (!ElevenVoice.enabled && ttsReady && tts != null) ({ s: String -> main.post { streamSentence(s, myToken) } }) else null
                            val answer = GeminiService.ask(history.toList(), spoken, MemoryStore.asPrompt(context, spoken) + ObsidianStore.brainContext(context, spoken) + AlexandriaStore.context(context, spoken), ObsidianStore.isConnected(context), onSentence = sink)
                            // o Gemini escolheu uma ou várias ferramentas do celular: o app executa e fala o resultado
                            val toolPhrases = answer.tools
                            if (toolPhrases.isNotEmpty()) {
                                val toolRes = if (toolPhrases.size > 1) Tools.many(context, toolPhrases, Personality.ADDRESS)
                                    else Tools.handle(context, toolPhrases[0], Personality.ADDRESS)
                                DevLog.route("Gemini → ferramenta${if (toolPhrases.size > 1) "s" else ""}: ${toolRes?.route ?: "não entendi"}")
                                toolRes?.needs?.let { locationLauncher.launch(arrayOf(it)) }
                                val toolSpeech = toolRes?.speech ?: "Não consegui executar isso agora, ${Personality.ADDRESS}."
                                history.add("user" to spoken)
                                history.add("model" to toolSpeech)
                                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                                cardId[0]++
                                sayOrStream(toolSpeech, listOf(0 to PopupCard(cardId[0], toolRes?.title ?: "Jarvis", toolRes?.summary ?: "Não consegui", "Ferramentas")), true, myToken)
                                return@launch
                            }
                            // memória: salvar / esquecer, se o Jarvis decidiu que foi pedido
                            val saved = answer.save?.takeIf { MemoryStore.save(context, it.title, it.content) }
                            // o que o Jarvis guarda na memória também vai para o Obsidian (se estiver conectado)
                            if (saved != null && ObsidianStore.isConnected(context)) ObsidianStore.saveNote(context, saved.title, saved.content)
                            // cérebro: notas que o Jarvis decidiu escrever sozinho + linha no diário do dia
                            val brainDone = ArrayList<String>()
                            if (ObsidianStore.isConnected(context)) {
                                withTimeoutOrNull(4000L) {
                                    for (n in answer.brain) {
                                        if (ObsidianStore.saveNote(context, n.title, n.content, n.tags, n.links) != null) brainDone.add(n.title)
                                    }
                                    answer.diary?.let { ObsidianStore.addDiary(context, it) }
                                }
                            }
                            val forgot = answer.forget?.takeIf { MemoryStore.delete(context, it) }
                            // agenda: cria o compromisso, se o Jarvis decidiu que foi pedido
                            val draft = answer.schedule
                            val created = draft?.let { AgendaStore.add(context, it.title, it.date, it.time) }
                            if (draft != null && created == null) {
                                val problem = "Peço desculpas, ${Personality.ADDRESS}. Não consegui entender a data do compromisso. Poderia repetir?"
                                history.add("user" to spoken)
                                history.add("model" to problem)
                                while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                                sayOrStream(problem, emptyList(), true, myToken)
                                return@launch
                            }
                            if (created != null) { agendaVersion++; syncCalendar() }
                            // agenda: apaga o compromisso, se o Jarvis decidiu que foi pedido
                            val removal = answer.unschedule
                            var removed: AgendaItem? = null
                            if (removal != null) {
                                val matches = AgendaStore.find(context, removal.title, removal.date)
                                val problem = when {
                                    matches.isEmpty() -> "Não encontrei esse compromisso na agenda, ${Personality.ADDRESS}."
                                    matches.size > 1 -> "Encontrei ${matches.size} compromissos com esse nome, ${Personality.ADDRESS}. Diga também o dia."
                                    else -> null
                                }
                                if (problem != null) {
                                    history.add("user" to spoken)
                                    history.add("model" to problem)
                                    while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                                    sayOrStream(problem, emptyList(), true, myToken)
                                    return@launch
                                }
                                val target = matches[0]
                                if (AgendaStore.delete(context, target.id)) {
                                    removed = target
                                    agendaVersion++
                                    if (CalendarSync.hasPermission(context)) CalendarSync.syncAll(context)
                                }
                            }
                            val spokenText = answer.parts.joinToString(" ") { it.speech }
                            history.add("user" to spoken)
                            history.add("model" to spokenText)
                            while (history.size > 20) { history.removeAt(0); history.removeAt(0) }
                            // cada parte vira um pop-up, que entra quando a fala chega naquele trecho
                            val cards = ArrayList<Pair<Int, PopupCard>>()
                            var offset = 0
                            var lastStart = 0
                            for (part in answer.parts) {
                                cardId[0]++
                                // só o primeiro pop-up de pergunta leva uma foto do Picsum (nem todo pop-up precisa de imagem)
                                val pic = if (cards.isEmpty() && !part.fromMemory) listOf(PicsumService.url(part.title)) else emptyList()
                                cards.add(offset to PopupCard(cardId[0], part.title, part.summary, if (part.fromMemory) "Memória" else "", pic))
                                lastStart = offset
                                offset += cleanForSpeech(part.speech).length + 1
                            }
                            if (brainDone.isNotEmpty()) {
                                cardId[0]++
                                cards.add(lastStart to PopupCard(cardId[0], "Cérebro", brainDone.joinToString(" · "), "Obsidian"))
                            }
                            // aviso extra quando algo foi salvo ou apagado da memória
                            if (saved != null) {
                                cardId[0]++
                                cards.add(lastStart to PopupCard(cardId[0], "Memória salva", saved.title, "Memória"))
                            }
                            if (forgot != null) {
                                cardId[0]++
                                cards.add(lastStart to PopupCard(cardId[0], "Memória apagada", forgot, "Memória"))
                            }
                            if (created != null) {
                                cardId[0]++
                                cards.add(lastStart to PopupCard(cardId[0], "Agenda criada", created.label(), "Agenda"))
                            }
                            if (removed != null) {
                                cardId[0]++
                                cards.add(lastStart to PopupCard(cardId[0], "Agenda apagada", removed.label(), "Agenda"))
                            }
                            sayOrStream(spokenText, cards, false, myToken)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // sem texto na tela: avisa por voz
                            DevLog.err("falha: ${e.javaClass.simpleName} ${e.message.orEmpty().take(70)}")
                            speak(Personality.ERROR_LINE)
                        }
                    }
    }

    // Pedidos vindos da Jarvis Island (espera a voz ficar pronta)
    LaunchedEffect(IslandBus.pending.value, ttsReady) {
        val cmd = IslandBus.pending.value
        if (cmd != null && ttsReady) {
            IslandBus.pending.value = null
            handleSpoken(listOf(cmd))
        }
    }

    fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            state = JarvisState.ERROR
            return
        }
        try {
            recGen.incrementAndGet()
            recognizer?.destroy()
            val myGen = recGen.get()

            // Não ouviu nada: tenta de novo até completar 8 s de silêncio; depois desliga.
            fun retryOrStop() {
                val waited = SystemClock.elapsedRealtime() - silenceStart[0]
                if (conversing && waited < SILENCE_LIMIT_MS) {
                    state = JarvisState.LISTENING
                    delayedStart = scope.launch {
                        delay(250)
                        startListening()
                    }
                } else {
                    stopAll()
                }
            }
            val speech = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = speech
            speech.setRecognitionListener(object : RecognitionListener {
                private fun current() = myGen == recGen.get()

                override fun onReadyForSpeech(params: Bundle?) { if (current()) state = JarvisState.LISTENING }
                override fun onBeginningOfSpeech() {
                    if (current()) { userSpeaking = true; GeminiService.warmUp() }
                }
                override fun onRmsChanged(rmsdB: Float) {
                    if (current()) level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    if (current()) { level = 0f; state = JarvisState.THINKING }
                }
                override fun onError(error: Int) {
                    if (!current()) return
                    level = 0f
                    userSpeaking = false
                    when (error) {
                        // não ouviu / não entendeu: tenta de novo sem alarme
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> retryOrStop()
                        // reconhecedor ocupado / erro do cliente: costuma passar sozinho, então tenta de novo
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                        SpeechRecognizer.ERROR_CLIENT -> {
                            DevLog.err("microfone ocupado (erro $error): tentando de novo")
                            retryOrStop()
                        }
                        else -> {
                            DevLog.err("microfone/reconhecimento: erro $error")
                            conversing = false
                            watchdog?.cancel()
                            state = JarvisState.ERROR
                        }
                    }
                }
                override fun onResults(results: Bundle?) {
                    if (!current()) return
                    level = 0f
                    userSpeaking = false
                    val candidates = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val spoken = candidates.firstOrNull().orEmpty()
                    if (spoken.isBlank()) {
                        retryOrStop()
                        return
                    }
                    handleSpoken(candidates)
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "pt-BR")
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 850L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 600L)
            }
            state = JarvisState.LISTENING
            speech.startListening(intent)
        } catch (_: Exception) {
            state = JarvisState.ERROR
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        if (!granted) {
            state = JarvisState.ERROR
        } else if (conversing) {
            armSilence()
            startListening()
        }
    }

    fun requestListen() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            startListening()
        } else {
            watchdog?.cancel() // não conta silêncio enquanto o pedido de permissão está na tela
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Ativou (por "Jarvis" ou por duas palmas): já começa a ouvir. Sem bloqueio, sem identificação.
    fun startConversation() {
        conversing = true
        armSilence()
        delayedStart?.cancel()
        GeminiService.warmUp() // já abre a conexão com o Gemini enquanto você fala
        ObsidianStore.warmUp(context)
        AlexandriaStore.warmUp(context)
        delayedStart = scope.launch {
            delay(200)
            requestListen()
        }
    }

    fun onCircleTap() {
        // Tocou durante o modo bom dia: encerra tudo (música incluída).
        if (morningRunning) {
            stopAll()
            return
        }
        // Tocou enquanto esperava para começar a ouvir: cancela tudo.
        if (delayedStart?.isActive == true) {
            stopAll()
            return
        }
        when (state) {
            JarvisState.RESPONDING -> {
                // INTERROMPER: para a voz e só abre o microfone depois que o som morreu,
                // senão o microfone ouviria a voz do próprio Jarvis (e entraria em loop).
                stopSpeaking()
                conversing = true
                state = JarvisState.LISTENING
                armSilence()
                delayedStart = scope.launch {
                    delay(450)
                    requestListen()
                }
            }
            JarvisState.LISTENING -> {
                recognizer?.stopListening()
                state = JarvisState.THINKING
            }
            JarvisState.THINKING -> stopAll() // cancela áudio ou resposta do Gemini
            // Em descanso, tocar não faz nada: só "Jarvis" ou duas palmas ativam.
            JarvisState.INACTIVE, JarvisState.ERROR -> Unit
        }
    }

    // Duas palmas: desliga o sensor (libera o microfone) e começa a ouvir.
    clapAction.value = {
        clap.stop()
        if (state == JarvisState.INACTIVE && !morningRunning) startConversation()
    }

    // Dizer "Jarvis": começa a ouvir.
    wakeAction.value = {
        clap.stop()
        wakeRecognizer?.let { runCatching { it.cancel(); it.destroy() } }
        wakeRecognizer = null
        if (state == JarvisState.INACTIVE && !morningRunning) startConversation()
    }

    // Pede o microfone ao abrir o app (precisa dele para o sensor de palmas).
    LaunchedEffect(Unit) {
        GeminiService.warmUp()
        if (!micGranted) permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    val inForeground = appForeground.value
    // Silencia o "bip" do reconhecedor de voz enquanto o microfone está aberto (em descanso, ouvindo ou falando).
    // Música só é silenciada quando o Jarvis NÃO está falando. Tudo volta ao normal ao sair do app.
    LaunchedEffect(state, micGranted, inForeground, morningRunning) {
        val want: List<Int> = when {
            !micGranted || !inForeground || morningRunning -> emptyList()
            state == JarvisState.INACTIVE || state == JarvisState.LISTENING ->
                listOf(AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_MUSIC)
            state == JarvisState.RESPONDING ->
                listOf(AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM)
            else -> emptyList()
        }
        for (st in mutedStreams.toList()) {
            if (st !in want) {
                runCatching { audio.adjustStreamVolume(st, AudioManager.ADJUST_UNMUTE, 0) }
                mutedStreams.remove(st)
            }
        }
        for (st in want) {
            if (st in mutedStreams) continue
            try {
                if (!audio.isStreamMute(st)) {
                    audio.adjustStreamVolume(st, AudioManager.ADJUST_MUTE, 0)
                    mutedStreams.add(st)
                }
            } catch (_: Exception) {
                // o Android não deixou silenciar esse canal: segue sem silenciar
            }
        }
    }

    // ESCUTA CONTÍNUA: em descanso o microfone fica sempre aberto esperando "Jarvis" (ou "bom dia").
    // Se você já diz o comando junto ("Jarvis, que horas são"), ele responde direto, sem precisar repetir.
    LaunchedEffect(state, micGranted, inForeground, morningRunning) {
        if (state != JarvisState.INACTIVE || !micGranted || !inForeground || morningRunning) {
            clap.stop()
            wakeRecognizer?.let { runCatching { it.cancel(); it.destroy() } }
            wakeRecognizer = null
            return@LaunchedEffect
        }

        var fired = false          // já decidi o que fazer (acordar, modo bom dia ou comando)
        var wakePending = false    // ouvi só "Jarvis" e estou esperando um instante para ver se vem mais frase
        var pendingRest: String? = null // o que veio junto com "Jarvis"
        var ended = false          // a janela de escuta terminou (resultado ou erro)

        // O reconhecedor é criado UMA vez e reaproveitado (criar e destruir toda hora pesa no A04).
        val wake: SpeechRecognizer? =
            if (SpeechRecognizer.isRecognitionAvailable(context)) {
                runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
            } else null
        wakeRecognizer = wake

        fun release() {
            clap.stop()
            wakeRecognizer?.let { runCatching { it.cancel(); it.destroy() } }
            wakeRecognizer = null
        }

        fun fireCommand(rest: String) {
            if (fired) return
            fired = true
            main.post {
                if (state == JarvisState.INACTIVE && !morningRunning) {
                    release()
                    conversing = true
                    GeminiService.warmUp()
                    handleSpoken(listOf(rest))
                }
            }
        }

        fun check(texts: List<String>, final: Boolean) {
            if (fired || state != JarvisState.INACTIVE) return
            // "bom dia" / "Jarvis bom dia" (7h–9h, uma vez por dia) ou "modo bom dia" (teste)
            val heardTest = texts.any { MorningMode.isTestCommand(it) }
            val heardMorning = texts.any { MorningMode.isGreeting(it) } && MorningMode.eligible(context)
            if (heardTest || heardMorning) {
                fired = true
                main.post {
                    if (state == JarvisState.INACTIVE && !morningRunning) {
                        release()
                        morningAction.value(heardTest)
                    }
                }
                return
            }
            val withJarvis = texts.firstOrNull { t -> normWords(t).any { isJarvisWord(it) } } ?: return
            val rest = restAfterJarvis(withJarvis)
            if (rest.isNotBlank()) {
                // disse "Jarvis" + comando: espera a frase terminar e responde direto
                pendingRest = rest
                if (final) fireCommand(rest)
                return
            }
            // só "Jarvis": espera um instante (pode vir "bom dia" ou o comando) e então começa a ouvir
            if (!wakePending) {
                wakePending = true
                val wait = if (MorningMode.eligible(context)) 900L else 600L
                main.postDelayed({
                    if (!fired && pendingRest == null && state == JarvisState.INACTIVE) {
                        fired = true
                        wakeAction.value()
                    }
                }, wait)
            }
        }

        wake?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                pendingRest?.let { if (!fired) fireCommand(it) }
                ended = true
            }
            override fun onResults(results: Bundle?) {
                check(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty(), true)
                pendingRest?.let { if (!fired) fireCommand(it) }
                ended = true
            }
            override fun onPartialResults(partialResults: Bundle?) {
                check(partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty(), false)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val wakeIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 600L)
        }
        try {
            while (state == JarvisState.INACTIVE && micGranted && inForeground && !morningRunning) {
                if (fired) { // já decidi: só espero o estado mudar
                    delay(100)
                    continue
                }
                if (wake != null) {
                    pendingRest = null
                    wakePending = false
                    ended = false
                    delay(200) // respiro entre uma janela e outra (o reconhecedor precisa soltar o microfone)
                    runCatching { wake.startListening(wakeIntent) }
                    // janela contínua: reabre assim que termina (ou a cada 9 s, por segurança)
                    var waited = 0
                    while (!ended && !fired && waited < 9000 && state == JarvisState.INACTIVE) {
                        delay(100)
                        waited += 100
                    }
                    runCatching { wake.cancel() }
                } else {
                    delay(1000)
                }
                // palmas (desligado por padrão: elas tomam o microfone da escuta de voz)
                if (CLAP_ENABLED && state == JarvisState.INACTIVE && !fired) {
                    delay(200)
                    clap.start()
                    delay(2200)
                    clap.stop()
                }
            }
        } finally {
            wake?.let { runCatching { it.cancel(); it.destroy() } }
            if (wakeRecognizer === wake) wakeRecognizer = null
        }
    }

    // INTERRUPÇÃO POR VOZ: enquanto o Jarvis fala, o microfone continua aberto. Dizer "Jarvis" ou
    // "pare / espera / calma / silêncio / chega" corta a fala e ele volta a ouvir (como tocar no anel).
    // Ignora o que o próprio Jarvis está dizendo. Desligado no modo bom dia (toque na tela encerra).
    LaunchedEffect(state, micGranted, inForeground, morningRunning) {
        if (state != JarvisState.RESPONDING || !micGranted || !inForeground || morningRunning) return@LaunchedEffect
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return@LaunchedEffect
        val rec = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull() ?: return@LaunchedEffect
        var hit = false
        var ended = false
        fun check(texts: List<String>) {
            if (hit || state != JarvisState.RESPONDING) return
            if (!isBargeIn(texts, currentSpeech[0])) return
            hit = true
            main.post {
                if (state == JarvisState.RESPONDING && !morningRunning) {
                    stopSpeaking()
                    conversing = true
                    state = JarvisState.LISTENING
                    armSilence()
                    delayedStart?.cancel()
                    delayedStart = scope.launch {
                        delay(450) // só abre o microfone depois que o som morreu
                        requestListen()
                    }
                }
            }
        }
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) { ended = true }
            override fun onResults(results: Bundle?) {
                check(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty())
                ended = true
            }
            override fun onPartialResults(partialResults: Bundle?) {
                check(partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty())
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val bargeIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        try {
            while (state == JarvisState.RESPONDING && !hit) {
                // trecho de música tocando: o microfone aberto abafa/corta o som (e ouviria a letra). Toque no anel para parar.
                if (PreviewPlayer.playing) {
                    runCatching { rec.cancel() }
                    delay(300)
                    continue
                }
                ended = false
                delay(200)
                runCatching { rec.startListening(bargeIntent) }
                var waited = 0
                while (!ended && !hit && waited < 8000 && state == JarvisState.RESPONDING && !PreviewPlayer.playing) {
                    delay(100)
                    waited += 100
                }
                runCatching { rec.cancel() }
            }
        } finally {
            runCatching { rec.cancel(); rec.destroy() }
        }
    }

    // App fora da tela por muito tempo: para tudo.
    LaunchedEffect(inForeground) {
        if (!inForeground) {
            delay(BACKGROUND_STOP_MS)
            stopAll()
        }
    }

    // Quando o Jarvis termina de falar: se estiver em conversa, volta a ouvir.
    // O microfone só abre 0,5 s depois, para não captar o final da própria voz dele.
    afterSpeech.value = {
        val waiter = speechWaiter[0]
        val previewUrl = PreviewPlayer.pendingUrl
        if (previewUrl != null && waiter == null) {
            // trecho de 30 s do iTunes: toca depois da introdução; ao acabar, volta ao fluxo normal
            PreviewPlayer.pendingUrl = null
            // o app silencia o canal de música enquanto escuta: garante que está liberado antes de tocar
            if (AudioManager.STREAM_MUSIC in mutedStreams) {
                runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }
                mutedStreams.remove(AudioManager.STREAM_MUSIC)
            }
            PreviewPlayer.play(previewUrl) { main.post { afterSpeech.value() } }
        } else if (waiter != null) {
            // modo bom dia: só avisa a sequência que a fala acabou (o microfone fica fechado)
            speechWaiter[0] = null
            waiter()
        } else if (conversing) {
            state = JarvisState.LISTENING
            armSilence()
            delayedStart = scope.launch {
                delay(400)
                requestListen()
            }
        } else {
            state = JarvisState.INACTIVE
        }
    }

    // ---------- Modo bom dia ----------
    // Fala e espera terminar (com limite de tempo, para nunca travar a sequência).
    suspend fun speakAndWait(text: String, cards: List<Pair<Int, PopupCard>> = emptyList()) {
        val done = CompletableDeferred<Unit>()
        speechWaiter[0] = { done.complete(Unit) }
        player.setVolume(MUSIC_LOW)
        speak(text, cards)
        withTimeoutOrNull(8000L + text.length * 120L) { done.await() }
        speechWaiter[0] = null
    }

    // Um pop-up para cada trecho, entrando quando a fala chega nele.
    fun cardsFor(parts: List<BriefPart>, tag: String): List<Pair<Int, PopupCard>> {
        val out = ArrayList<Pair<Int, PopupCard>>()
        var off = 0
        for (part in parts) {
            cardId[0]++
            out.add(off to PopupCard(cardId[0], part.title, part.summary, tag))
            off += cleanForSpeech(part.speech).length + 1
        }
        return out
    }

    morningAction.value = { test ->
        if (!morningRunning) {
            conversing = false
            watchdog?.cancel()
            delayedStart?.cancel()
            geminiJob?.cancel()
            recGen.incrementAndGet()
            recognizer?.cancel()
            userSpeaking = false
            level = 0f
            stopSpeaking()
            if (!test) MorningMode.markDone(context) // gasta o "uma vez por dia" só no modo de verdade
            morningRunning = true
            GeminiService.warmUp()
            morningJob = scope.launch {
                try {
                    val addr = Personality.ADDRESS
                    val names = listOf("Clima", "Agenda", "Notificações", "Notícias", "Cotação", "Frase", "Versículo")
                    loadingItems.clear()
                    names.forEach { loadingItems.add(it to false) }
                    fun mark(name: String) {
                        val i = loadingItems.indexOfFirst { it.first == name }
                        if (i >= 0) loadingItems[i] = name to true
                    }
                    state = JarvisState.THINKING

                    // 1) começa a preparar TUDO em paralelo (rede) e já lê o que é local (agenda, notificações)
                    val prepared = async { MorningMode.prepare(context) { mark(it) } }
                    val brief = AgendaStore.todayBrief(context, LocalDate.now(), addr)
                    mark("Agenda")
                    val notif = NotificationReader.read(context, addr)
                    mark("Notificações")

                    // 2) abertura; a música entra logo depois
                    cardId[0]++
                    speakAndWait(
                        "Bom dia, $addr. Inicializando serviço.",
                        listOf(0 to PopupCard(cardId[0], "Bom dia", "Inicializando serviço…", "Jarvis"))
                    )
                    player.start(MUSIC_HIGH)
                    state = JarvisState.THINKING
                    val data = prepared.await()
                    delay(2500) // o riff toca alto enquanto o "carregando" termina
                    loadingItems.clear()
                    state = JarvisState.RESPONDING

                    // 3) clima (pop-up + fala)
                    morningWeather = data.weather
                    weatherVersion++
                    weatherOpen = true
                    val w = data.weather
                    val weatherText = if (w != null) {
                        "Em Caldas Brandão faz ${w.temp.roundToInt()} graus agora. A máxima de hoje é de ${w.max.roundToInt()} " +
                            "e a mínima de ${w.min.roundToInt()} graus, com ${w.rain} por cento de chance de chuva." +
                            if (w.rain >= 50) " Leve um guarda-chuva, $addr." else ""
                    } else "Não consegui obter o clima agora, $addr."
                    delay(600)
                    speakAndWait(weatherText)
                    delay(500)
                    weatherOpen = false
                    morningWeather = null

                    // 4) agenda de hoje (janela + fala + pop-ups)
                    agendaVersion++
                    agendaOpen = true
                    delay(600)
                    speakAndWait(brief.joinToString(" ") { it.speech }, cardsFor(brief, "Agenda"))
                    delay(500)
                    agendaOpen = false

                    // 5) notificações principais
                    delay(400)
                    when (notif) {
                        is NotifResult.Ok ->
                            speakAndWait(notif.parts.joinToString(" ") { it.speech }, cardsFor(notif.parts, "Notificações"))
                        is NotifResult.NoAccess ->
                            speakAndWait("As notificações ainda não foram liberadas para mim, $addr.")
                        is NotifResult.Connecting ->
                            speakAndWait("Não consegui acessar as notificações agora, $addr.")
                    }

                    // 6) notícias gerais
                    delay(400)
                    if (data.news.isEmpty()) {
                        speakAndWait("Não consegui buscar as notícias agora, $addr.")
                    } else {
                        val newsParts = buildList {
                            add(BriefPart("Principais notícias do momento, segundo ${data.newsSource}.", "Notícias", data.newsSource))
                            data.news.forEach { add(BriefPart(it, data.newsSource, it)) }
                        }
                        speakAndWait(newsParts.joinToString(" ") { it.speech }, cardsFor(newsParts, "Notícias"))
                    }

                    // 6b) cotação do dólar e do Bitcoin (só se a internet respondeu)
                    val market = data.market
                    if (market != null) {
                        delay(400)
                        val marketParts = listOf(BriefPart(market.speech, "Cotação", market.summary))
                        speakAndWait(marketParts[0].speech, cardsFor(marketParts, "Cotação"))
                    }

                    // 7) uma frase
                    delay(400)
                    val phraseParts = listOf(BriefPart("Uma frase para o seu dia: ${data.phrase}", "Frase do dia", data.phrase))
                    speakAndWait(phraseParts[0].speech, cardsFor(phraseParts, "Frase"))

                    // 7b) versículo do dia (só se a internet respondeu)
                    val verse = data.verse
                    if (verse != null) {
                        delay(400)
                        val verseParts = listOf(
                            BriefPart("Versículo do dia. ${verse.speechRef}. ${verse.text}", verse.reference, verse.text)
                        )
                        speakAndWait(verseParts[0].speech, cardsFor(verseParts, "Versículo"))
                    }

                    // 8) encerramento e fim da música
                    delay(400)
                    val endParts = listOf(BriefPart("Isso é tudo por agora, $addr. Tenha um excelente dia.", "Bom dia", "Modo bom dia encerrado"))
                    speakAndWait(endParts[0].speech, cardsFor(endParts, "Jarvis"))
                    player.setVolume(MUSIC_HIGH)
                    player.fadeOut(4000L, MUSIC_HIGH)
                    state = JarvisState.INACTIVE
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    state = JarvisState.INACTIVE
                } finally {
                    player.stop()
                    loadingItems.clear()
                    weatherOpen = false
                    agendaOpen = false
                    morningWeather = null
                    speechWaiter[0] = null
                    morningRunning = false
                    morningJob = null
                }
            }
        }
    }

    val tapHandler = rememberUpdatedState { onCircleTap() }
    val holdHandler = rememberUpdatedState { stopAll() }

    val targetColor = when (state) {
        JarvisState.INACTIVE -> Grey
        JarvisState.LISTENING -> Blue
        JarvisState.THINKING -> Amber
        JarvisState.RESPONDING -> Cyan
        JarvisState.ERROR -> Red
    }
    val colorState = animateColorAsState(targetColor, tween(350), label = "color")

    // Só o anel na tela. Ativar = "Jarvis" ou duas palmas. Tocar enquanto ele fala = interromper. Segurar = parar tudo.
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Background)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tapHandler.value() },
                    onLongPress = { holdHandler.value() }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        // Modo horizontal: o anel cabe na altura e as janelas ficam nas laterais.
        val wide = maxWidth > maxHeight
        HoloBackdrop(color = { colorState.value }, modifier = Modifier.fillMaxSize())
        HoloCore(
            color = { colorState.value }, // lido só na hora de desenhar: não refaz a tela inteira
            mode = stateCode(state),
            level = { level },
            modifier = if (wide) Modifier.size(minOf(maxWidth, maxHeight) * 0.95f)
            else Modifier.fillMaxWidth(if (DevLog.enabled) 0.66f else 0.95f).aspectRatio(1f)
        )
        // Modo desenvolvedor: painel em volta do anel (FPS, temperatura, ondas, comandos, erros)
        if (DevLog.enabled) {
            DevHud(
                stateLabel = stateLabel(state),
                waveMode = when (state) {
                    JarvisState.INACTIVE -> 0
                    JarvisState.LISTENING -> 1
                    JarvisState.THINKING -> 2
                    JarvisState.RESPONDING -> 3
                    JarvisState.ERROR -> 4
                },
                level = { level },
                wide = wide
            )
        }
        if (cameraOpen) {
            androidx.compose.runtime.key(cameraVersion) {
                CameraEye(
                    qrOnly = cameraQrOnly,
                    onPhoto = { analyzePhoto(it) },
                    onQr = { onCameraQr(it) },
                    onClose = { cameraOpen = false; armSilence() },
                    modifier = Modifier.align(Alignment.Center).size(minOf(maxWidth, maxHeight) * 0.56f)
                )
            }
        }
        if (agendaOpen) {
            AgendaWindow(
                version = agendaVersion,
                onClose = { agendaOpen = false },
                modifier = (if (wide) Modifier.align(Alignment.CenterStart).padding(14.dp).fillMaxWidth(0.4f)
                    .verticalScroll(rememberScrollState())
                else Modifier.align(Alignment.Center).padding(horizontal = 14.dp)).holoFrame())
        }
        if (loadingItems.isNotEmpty()) {
            MorningLoadingWindow(
                items = loadingItems.toList(),
                modifier = if (wide) Modifier.align(Alignment.CenterEnd).padding(14.dp).fillMaxWidth(0.4f)
                else Modifier.align(Alignment.Center).padding(horizontal = 14.dp)
            )
        }
        if (weatherOpen) {
            WeatherWindow(
                preloaded = morningWeather,
                version = weatherVersion,
                onClose = { weatherOpen = false },
                modifier = (if (wide) Modifier.align(Alignment.BottomStart).padding(14.dp).fillMaxWidth(0.4f)
                else Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp, vertical = 24.dp)).holoFrame())
        }
        if (qrOpen) {
            QrWindow(
                text = qrText,
                version = qrVersion,
                onClose = { qrOpen = false },
                modifier = (if (wide) Modifier.align(Alignment.BottomStart).padding(14.dp).fillMaxWidth(0.4f)
                else Modifier.align(Alignment.Center).padding(horizontal = 24.dp)).holoFrame())
        }
        if (olhoOpen) {
            OlhoDeDeusWindow(
                onClose = { olhoOpen = false },
                modifier = (if (wide) Modifier.align(Alignment.CenterStart).padding(14.dp).fillMaxWidth(0.55f)
                else Modifier.align(Alignment.Center).padding(horizontal = 8.dp)).holoFrame())
        }
        // widget da casa do robô; some enquanto o pop-up do robô trabalhando está aberto (dois 3D juntos pesam no A04)
        if (casaOpen && !roboOpen) {
            RoboCasaWidget(
                grande = casaGrande,
                onToggle = { casaGrande = !casaGrande },
                onClose = { setCasa(false) },
                modifier = Modifier.align(Alignment.BottomStart).padding(14.dp).then(
                    if (casaGrande) (if (wide) Modifier.fillMaxWidth(0.42f) else Modifier.fillMaxWidth()) else Modifier.width(170.dp)
                )
            )
        }
        if (roboOpen) {
            RoboWindow(
                pedido = roboPedido,
                version = roboVersion,
                onClose = { roboOpen = false },
                modifier = if (wide) Modifier.align(Alignment.BottomEnd).padding(14.dp).fillMaxWidth(0.42f)
                else Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp, vertical = 24.dp)
            )
        }
        if (nav.open) NavegadorTela(nav, Modifier.fillMaxSize())
        NavJanelas(nav)
        mediaPopupQuery?.let { query ->
            YoutubeMediaWindow(
                query = query,
                kind = mediaPopupKind,
                onClose = { mediaPopupQuery = null },
                modifier = if (wide) Modifier.align(Alignment.CenterEnd).padding(14.dp).fillMaxWidth(0.58f)
                    else Modifier.align(Alignment.Center).padding(horizontal = 10.dp, vertical = 26.dp)
            )
        }
        PopupStack(
            cards = popups,
            onDismiss = { id -> popups.removeAll { it.id == id } },
            modifier = if (wide) Modifier.align(Alignment.TopEnd).fillMaxWidth(0.42f)
            else Modifier.align(Alignment.TopCenter)
        )
    }
}
