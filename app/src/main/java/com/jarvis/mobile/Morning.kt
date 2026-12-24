package com.jarvis.mobile

import android.content.Context
import android.media.MediaPlayer
import android.util.Xml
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Tudo que o modo bom dia busca ANTES de começar a falar (para não "pensar" no meio). */
class MorningData(
    val weather: WeatherInfo?,
    val newsSource: String,
    val news: List<String>,
    val phrase: String,
    val market: MarketInfo? = null,
    val verse: VerseInfo? = null
)

/** Cotação em reais: dólar e Bitcoin. */
class MarketInfo(val usd: Double, val btc: Double) {
    private fun reais(v: Double): String {
        val total = (v * 100).roundToLong()
        val r = total / 100
        val c = total % 100
        val real = if (r == 1L) "1 real" else "$r reais"
        return if (c == 0L) real else "$real e $c centavos"
    }

    private fun btcSpeech(): String =
        if (btc >= 1000) "${(btc / 1000).roundToInt()} mil reais" else reais(btc)

    private fun btcShort(): String =
        if (btc >= 1000) "R$ ${(btc / 1000).roundToInt()} mil" else "R$ " + String.format(Locale("pt", "BR"), "%.2f", btc)

    val speech: String get() = "Cotação de agora: o dólar está em ${reais(usd)} e o Bitcoin em ${btcSpeech()}."
    val summary: String get() = "Dólar R$ " + String.format(Locale("pt", "BR"), "%.2f", usd) + "  ·  Bitcoin " + btcShort()
}

/** Versículo do dia (Almeida). [reference] para a tela, [speechRef] para a fala. */
class VerseInfo(val reference: String, val speechRef: String, val text: String)

/** Regras do modo bom dia: quando liga, quem liga e o que ele prepara. */
object MorningMode {
    /** Horário permitido: das 7h até as 9h (7:00 a 8:59). */
    private const val START_HOUR = 7
    private const val END_HOUR = 9

    private const val PREFS = "jarvis_morning"
    private const val KEY_LAST_DATE = "last_date"

    private fun words(text: String): List<String> =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** "bom dia", "Jarvis bom dia", "bom dia Jarvis" (frase curta com as duas palavras juntas). */
    fun isGreeting(text: String): Boolean {
        val w = words(text)
        if (w.isEmpty() || w.size > 4) return false
        return w.indices.any { it + 1 < w.size && w[it] == "bom" && w[it + 1].startsWith("dia") }
    }

    /** "modo bom dia" / "testar bom dia": roda o modo a qualquer hora, sem gastar o "uma vez por dia". */
    fun isTestCommand(text: String): Boolean {
        val w = words(text)
        if (w.isEmpty() || w.size > 6) return false
        val hasBomDia = w.indices.any { it + 1 < w.size && w[it] == "bom" && w[it + 1].startsWith("dia") }
        return hasBomDia && w.any { it == "modo" || it.startsWith("test") }
    }

    private fun inWindow(): Boolean = LocalTime.now().hour in START_HOUR until END_HOUR

    /** Só liga entre 7h e 9h e só uma vez por dia (o dia é marcado quando o modo começa). */
    fun eligible(ctx: Context): Boolean {
        if (!inWindow()) return false
        val last = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAST_DATE, "")
        return last != LocalDate.now().toString()
    }

    fun markDone(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_DATE, LocalDate.now().toString()).apply()
    }

    private val FALLBACK_PHRASES = listOf(
        "Quem começa o dia com calma e foco já venceu metade do caminho.",
        "Pequenos passos todos os dias constroem grandes resultados.",
        "Hoje é uma nova chance de fazer melhor do que ontem.",
        "A disciplina de hoje é a liberdade de amanhã.",
        "Não espere o momento perfeito: comece com o que você tem.",
        "Cada projeto grande começou com uma única linha de código.",
        "Foque no progresso, não na perfeição.",
        "O esforço de hoje é a conquista que você vai comemorar depois.",
        "Quem aprende um pouco todo dia, em um ano ninguém alcança.",
        "Sua única competição é a pessoa que você foi ontem.",
        "Coragem é seguir em frente mesmo com dúvida.",
        "Um dia produtivo começa com a primeira tarefa concluída."
    )

    private fun fallbackPhrase(): String = FALLBACK_PHRASES[LocalDate.now().dayOfYear % FALLBACK_PHRASES.size]

    /** Frase do dia: o Gemini cria; se demorar ou falhar, usa uma frase pronta. */
    private suspend fun fetchPhrase(): String {
        val fromGemini = withTimeoutOrNull(10_000L) {
            try {
                val answer = GeminiService.ask(
                    emptyList(),
                    "Dê uma frase motivacional curta (até 20 palavras), original, para começar o dia de um jovem " +
                        "estudante de tecnologia. Devolva UMA única parte; o campo \"fala\" deve ter SOMENTE a frase, " +
                        "sem introdução, sem aspas e sem tratamento.",
                    ""
                )
                answer.parts.firstOrNull()?.speech?.trim()?.trim('"', '“', '”')?.takeIf { it.length in 10..200 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        return fromGemini ?: fallbackPhrase()
    }

    /**
     * Busca clima, notícias e frase ao mesmo tempo. [onDone] é chamado com o nome de cada item
     * ("Clima", "Notícias", "Frase") assim que ele fica pronto (para o pop-up de carregamento).
     */
    suspend fun prepare(ctx: Context, onDone: (String) -> Unit): MorningData = coroutineScope {
        val weather = async {
            val w = withTimeoutOrNull(10_000L) { runCatching { WeatherService.fetch() }.getOrNull() }
            onDone("Clima")
            w
        }
        val news = async {
            val n = withTimeoutOrNull(10_000L) { NewsService.fetch() }
            onDone("Notícias")
            n
        }
        val phrase = async {
            val p = fetchPhrase()
            onDone("Frase")
            p
        }
        val market = async {
            val k = withTimeoutOrNull(10_000L) { MarketService.fetch(ctx) }
            onDone("Cotação")
            k
        }
        val verse = async {
            val v = withTimeoutOrNull(10_000L) { VerseService.fetch(ctx) }
            onDone("Versículo")
            v
        }
        val n = news.await()
        MorningData(
            weather.await(), n?.first.orEmpty(), n?.second.orEmpty(), phrase.await(),
            market.await(), verse.await()
        )
    }
}

/** Dólar e Bitcoin em reais, pela AwesomeAPI (grátis, sem chave). Sem internet: null (não fala preço velho). */
object MarketService {
    private const val URL_TEXT = "https://economia.awesomeapi.com.br/json/last/USD-BRL,BTC-BRL"

    suspend fun fetch(ctx: Context): MarketInfo? {
        val json = Api.get(ctx, URL_TEXT, 10 * 60 * 1000L, allowStale = false) ?: return null
        return try {
            val o = JSONObject(json)
            val usd = o.getJSONObject("USDBRL").getString("bid").toDouble()
            val btc = o.getJSONObject("BTCBRL").getString("bid").toDouble()
            if (usd > 0 && btc > 0) MarketInfo(usd, btc) else null
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * Versículo do dia pelo bible-api.com (grátis, sem chave), na tradução Almeida.
 * Uma lista curta de versículos conhecidos; cada dia do ano escolhe um.
 */
object VerseService {
    // (nome na API em inglês, nome em português, capítulo, versículos)
    private class Ref(val slug: String, val book: String, val chapter: Int, val verses: String)

    private val REFS = listOf(
        Ref("john", "João", 3, "16"), Ref("psalms", "Salmos", 23, "1"),
        Ref("philippians", "Filipenses", 4, "13"), Ref("proverbs", "Provérbios", 3, "5-6"),
        Ref("joshua", "Josué", 1, "9"), Ref("isaiah", "Isaías", 41, "10"),
        Ref("romans", "Romanos", 8, "28"), Ref("jeremiah", "Jeremias", 29, "11"),
        Ref("matthew", "Mateus", 6, "33"), Ref("psalms", "Salmos", 46, "1"),
        Ref("psalms", "Salmos", 121, "1-2"), Ref("proverbs", "Provérbios", 16, "3"),
        Ref("matthew", "Mateus", 11, "28"), Ref("2+timothy", "2 Timóteo", 1, "7"),
        Ref("psalms", "Salmos", 37, "5"), Ref("romans", "Romanos", 12, "2"),
        Ref("galatians", "Gálatas", 6, "9"), Ref("psalms", "Salmos", 118, "24"),
        Ref("lamentations", "Lamentações", 3, "22-23"), Ref("ecclesiastes", "Eclesiastes", 3, "1"),
        Ref("colossians", "Colossenses", 3, "23"), Ref("psalms", "Salmos", 27, "1"),
        Ref("hebrews", "Hebreus", 11, "1"), Ref("james", "Tiago", 1, "5"),
        Ref("1+peter", "1 Pedro", 5, "7"), Ref("psalms", "Salmos", 91, "1-2"),
        Ref("proverbs", "Provérbios", 4, "23"), Ref("micah", "Miqueias", 6, "8"),
        Ref("deuteronomy", "Deuteronômio", 31, "6"), Ref("1+corinthians", "1 Coríntios", 16, "13-14")
    )

    suspend fun fetch(ctx: Context): VerseInfo? {
        val ref = REFS[LocalDate.now().dayOfYear % REFS.size]
        val url = "https://bible-api.com/${ref.slug}+${ref.chapter}:${ref.verses}?translation=almeida"
        val json = Api.get(ctx, url, 365 * Api.DIA) ?: return null
        return try {
            val text = JSONObject(json).getString("text").replace(Regex("\\s+"), " ").trim()
            if (text.length < 5) return null
            val plural = ref.verses.contains("-")
            val speechRef = "${ref.book}, capítulo ${ref.chapter}, " +
                (if (plural) "versículos ${ref.verses.replace("-", " a ")}" else "versículo ${ref.verses}")
            VerseInfo("${ref.book} ${ref.chapter}:${ref.verses}", speechRef, text)
        } catch (e: Exception) {
            null
        }
    }
}

/** Manchetes gerais lidas de feeds RSS grátis (sem chave). O primeiro que responder vale. */
object NewsService {
    private val FEEDS = listOf(
        "G1" to "https://g1.globo.com/rss/g1/",
        "BBC Brasil" to "https://feeds.bbci.co.uk/portuguese/rss.xml"
    )
    private const val MAX_ITEMS = 4

    /** (nome da fonte, manchetes) ou null se nenhum feed respondeu. */
    suspend fun fetch(): Pair<String, List<String>>? = withContext(Dispatchers.IO) {
        for ((name, url) in FEEDS) {
            val titles = runCatching { readFeed(url) }.getOrNull().orEmpty()
            if (titles.isNotEmpty()) return@withContext name to titles
        }
        null
    }

    private fun readFeed(url: String): List<String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6000
            c.readTimeout = 8000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) JarvisMobile")
            if (c.responseCode !in 200..299) return emptyList()
            val parser = Xml.newPullParser()
            parser.setInput(c.inputStream.bufferedReader(Charsets.UTF_8))
            val titles = ArrayList<String>()
            var inItem = false
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT && titles.size < MAX_ITEMS) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "item" -> inItem = true
                        "title" -> if (inItem) {
                            val t = parser.nextText().replace(Regex("\\s+"), " ").trim()
                            if (t.isNotBlank()) titles.add(if (t.length > 140) t.take(140).trimEnd() + "…" else t)
                        }
                    }
                    XmlPullParser.END_TAG -> if (parser.name == "item") inItem = false
                }
                event = parser.next()
            }
            return titles
        } finally {
            c.disconnect()
        }
    }
}

/** Toca a música do modo bom dia (arquivo em res/raw/back_in_black.mp3). */
class MorningPlayer(private val ctx: Context) {
    private var player: MediaPlayer? = null

    fun start(volume: Float) {
        stop()
        player = runCatching {
            MediaPlayer.create(ctx, R.raw.back_in_black)?.apply {
                isLooping = false
                setVolume(volume, volume)
                start()
            }
        }.getOrNull()
    }

    /** Música mais baixa enquanto o Jarvis fala, mais alta nos intervalos. */
    fun setVolume(volume: Float) {
        runCatching { player?.setVolume(volume, volume) }
    }

    /** Abaixa o volume aos poucos e para. */
    suspend fun fadeOut(ms: Long, from: Float) {
        val steps = 20
        for (i in 1..steps) {
            setVolume(from * (1f - i / steps.toFloat()))
            delay(ms / steps)
        }
        stop()
    }

    fun stop() {
        player?.let { p ->
            runCatching { if (p.isPlaying) p.stop() }
            runCatching { p.release() }
        }
        player = null
    }
}

private val LoadBody = Color(0xF00A1220)
private val LoadBar = Color(0xFF10223A)
private val LoadLine = Color(0xFF19D9FF)
private val LoadText = Color(0xFFD7E6F5)
private val LoadMuted = Color(0xFF8DA0B5)

/** Pop-up "Carregando": lista o que o Jarvis está preparando e marca o que já ficou pronto. */
@Composable
fun MorningLoadingWindow(items: List<Pair<String, Boolean>>, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LoadBody)
            .border(1.dp, LoadLine.copy(alpha = 0.55f), shape)
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Row(
            Modifier.fillMaxWidth().background(LoadBar).padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(Color(0xFFFF5F57), Color(0xFFFEBC2E), Color(0xFF28C840)).forEach {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(it))
                }
            }
            BasicText(
                "Modo bom dia",
                style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(start = 12.dp).weight(1f)
            )
            BasicText(
                "CARREGANDO",
                style = TextStyle(color = LoadLine, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            )
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((label, done) in items) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        if (done) "✓" else "…",
                        style = TextStyle(color = if (done) LoadLine else LoadMuted, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        modifier = Modifier.padding(end = 10.dp)
                    )
                    BasicText(
                        label,
                        style = TextStyle(color = if (done) LoadText else LoadMuted, fontSize = 14.sp)
                    )
                }
            }
        }
    }
}
