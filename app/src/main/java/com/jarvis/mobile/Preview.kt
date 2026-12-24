package com.jarvis.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Pedido de música completa: o Jarvis fala [speech], mostra o pop-up e tenta abrir [intents] na ordem (a primeira que abrir vale). */
class FullHit(val speech: String, val title: String, val summary: String, val intents: List<Intent>)

/** Resultado de um pedido de trecho: o Jarvis fala [speech], mostra o pop-up e, se [url] existir, toca o trecho. */
class PreviewHit(val speech: String, val title: String, val summary: String, val url: String?, val artwork: String?)

/**
 * Trechos de 30 segundos pela API pública iTunes Search (Apple, grátis, sem chave).
 * Exemplos:
 *   "toca um trecho de Evidências" · "tocar uma prévia da música Faroeste Caboclo"
 *   "ouvir um trecho de 30 segundos de Legião Urbana" · "toca a música Evidências"
 * Para parar: "pare" (ou tocar no anel), igual a quando o Jarvis está falando.
 * Se a internet cair, o Jarvis avisa; se não for um pedido de trecho, devolve null e o fluxo segue normal.
 */
object PreviewService {
    private val SNIPPET = Regex(
        """^(?:jarvis )?(?:toca|toque|tocar|ouvir|escutar|ou[çc]a|quero ouvir|deixa eu ouvir|me deixa ouvir|me d[êe]|me mostra) """ +
            """(?:um |uma |o |a |os |as )?(?:trecho|trechos|pr[ée]via|pr[ée]vias|amostra|peda[çc]o|pedacinho)""" +
            """(?: de (?:30|trinta) segundos)? (?:d[aeo]s?) (?:(?:a |essa |esta )?(?:m[úu]sica|can[çc][ãa]o) )?(.+)$"""
    )
    private val TRACK = Regex(
        """^(?:jarvis )?(?:toca|toque|tocar) (?:a |essa |esta )?(?:m[úu]sica|can[çc][ãa]o) (.+)$"""
    )

    // "toca Evidências", "coloca Legião Urbana", "reproduz Faroeste Caboclo" (sem dizer "música")
    private val GENERIC = Regex(
        """^(?:jarvis )?(?:toca|toque|tocar|coloca|coloque|colocar|bota|bote|botar|reproduz|reproduza|reproduzir) """ +
            """(?:a |essa |esta |o |um |uma )?(?:m[úu]sica |can[çc][ãa]o )?(?:d[aeo]s? )?(.+)$"""
    )
    // coisas que "toca/coloca" quase sempre significam outra coisa: deixa o fluxo normal responder
    private val NOT_MUSIC = setOf(
        "musica", "som", "radio", "alarme", "despertador", "campainha", "sirene", "video", "filme", "serie",
        "tela", "celular", "luz", "luzes", "lanterna", "wifi", "bluetooth", "timer", "cronometro", "lembrete"
    )

    private val BLOCKED = setOf(
        "eu", "voce", "meu", "minha", "isso", "isto", "esse", "essa", "este", "esta", "ele", "ela",
        "dessa", "desta", "disso", "jarvis", "aqui", "hoje", "agora", "nosso", "nossa", "momento"
    )

    private fun norm(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    /** O que foi pedido bate com "música + artista"? (todas as palavras de 3+ letras precisam aparecer) */
    private fun matches(candidate: String, query: String): Boolean {
        val key = norm(query).split(" ").filter { it.length >= 3 }
        val nc = norm(candidate)
        return if (key.isEmpty()) nc.contains(norm(query)) else key.all { nc.contains(it) }
    }

    private fun cleanTitle(t: String) = t.replace(Regex("\\s+-\\s+(?:Single|EP)$", RegexOption.IGNORE_CASE), "").trim()

    // "toca Evidências completa", "toca Evidências no Spotify", "música completa de Legião Urbana no YouTube"
    private val FULL = Regex(
        """^(?:jarvis )?(?:toca|toque|tocar|coloca|coloque|colocar|abre|abrir|abra|reproduz|reproduzir|procura|procurar|busca|buscar) """ +
            """(?:a |essa |esta |o |um |uma )?(?:m[úu]sica |can[çc][ãa]o )?(?:completa |inteira )?(?:d[aeo]s? )?(.+?)""" +
            """(?: completa| inteira)?(?: n[oa] (spotify|you ?tube music|you ?tube))?$"""
    )

    /** Pedido de música inteira (só vale se disser "completa/inteira" ou o app). Abre a busca pronta no Spotify ou YouTube Music. */
    fun full(spoken: String): FullHit? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        val m = FULL.find(clean) ?: return null
        val app = m.groupValues[2]
        val wantsFull = Regex("\\b(completa|inteira)\\b").containsMatchIn(clean)
        if (!wantsFull && app.isEmpty()) return null
        val name = m.groupValues[1].trim()
        val words = name.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 8 || words.any { norm(it) in BLOCKED }) return null
        if (norm(name) in NOT_MUSIC) return null
        val q = Uri.encode(name)
        val youtube = app.replace(" ", "").startsWith("youtube")
        val intents = if (youtube) listOf(view("https://music.youtube.com/search?q=$q"))
        else listOf(view("spotify:search:$q"), view("https://open.spotify.com/search/$q"))
        val where = if (youtube) "YouTube Music" else "Spotify"
        return FullHit(
            "Abrindo $name completa no $where, ${Personality.ADDRESS}.",
            name.replaceFirstChar { it.uppercase() }, "Busca pronta no $where", intents
        )
    }

    private fun view(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private class Cand(val track: String, val artist: String, val album: String, val url: String, val art: String?)

    /** iTunes Search. null = não conseguiu falar com a internet. */
    private suspend fun itunes(ctx: Context, name: String): List<Cand>? {
        val json = Api.get(ctx, "https://itunes.apple.com/search?term=${enc(name)}&media=music&entity=song&limit=15&country=BR", Api.DIA)
            ?: return null
        val arr = JSONObject(json).optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optString("previewUrl").isNotBlank() }
            .map {
                Cand(
                    it.optString("trackName"), it.optString("artistName"), it.optString("collectionName"),
                    it.optString("previewUrl"),
                    it.optString("artworkUrl100").takeIf { a -> a.isNotBlank() }?.replace("100x100bb", "300x300bb")
                )
            }
    }

    /** Deezer (grátis, sem chave): também dá trechos de 30 s. Entra quando o iTunes não acha. */
    private suspend fun deezer(ctx: Context, name: String): List<Cand>? {
        val json = Api.get(ctx, "https://api.deezer.com/search?q=${enc(name)}&limit=15", Api.DIA) ?: return null
        val arr = JSONObject(json).optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optString("preview").isNotBlank() }
            .map {
                Cand(
                    it.optString("title"), it.optJSONObject("artist")?.optString("name").orEmpty(),
                    it.optJSONObject("album")?.optString("title").orEmpty(), it.optString("preview"),
                    it.optJSONObject("album")?.optString("cover_medium")?.takeIf { a -> a.isNotBlank() }
                )
            }
    }

    suspend fun find(ctx: Context, spoken: String): PreviewHit? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        val explicit = SNIPPET.find(clean) ?: TRACK.find(clean)
        val generic = explicit == null
        val name = (explicit ?: GENERIC.find(clean))?.groupValues?.get(1)?.trim() ?: return null
        val words = name.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 8 || words.any { norm(it) in BLOCKED }) return null
        if (generic && norm(name) in NOT_MUSIC) return null
        val addr = Personality.ADDRESS
        return withTimeoutOrNull(12_000L) {
            try {
                val fromItunes = itunes(ctx, name)
                var hit = fromItunes?.firstOrNull { matches(it.track + " " + it.artist, name) }
                var offline = fromItunes == null
                if (hit == null) {
                    val fromDeezer = deezer(ctx, name)
                    hit = fromDeezer?.firstOrNull { matches(it.track + " " + it.artist, name) }
                    offline = offline && fromDeezer == null
                }
                if (hit == null) {
                    // "toca X" genérico que não é música: deixa o fluxo normal (Gemini etc.) responder
                    if (generic && !offline) return@withTimeoutOrNull null
                    return@withTimeoutOrNull if (offline)
                        PreviewHit("Não consegui buscar esse trecho agora, $addr.", "Trecho", "Sem conexão", null, null)
                    else
                        PreviewHit("Não encontrei um trecho de $name, $addr.", "Trecho", "Não encontrado", null, null)
                }
                val track = cleanTitle(hit.track)
                val album = cleanTitle(hit.album)
                val summary = listOf(hit.artist, album, "trecho de 30 s").filter { it.isNotBlank() }.joinToString("  ·  ")
                PreviewHit(
                    "Tocando um trecho de 30 segundos de $track, de ${hit.artist}, $addr.",
                    track, summary, hit.url.replaceFirst("http://", "https://"), hit.art
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
}

/**
 * Toca o trecho (MediaPlayer, direto da internet, sem baixar arquivo).
 * [pendingUrl] guarda o trecho que vai tocar assim que o Jarvis terminar de falar a introdução.
 * [stop] não chama o aviso de fim: quem para (comando "pare", toque no anel) já cuida do estado.
 */
object PreviewPlayer {
    @Volatile var pendingUrl: String? = null
    /** true enquanto o trecho está tocando: o ouvido de "pare" fica fechado para não abafar a música. */
    @Volatile var playing = false
    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())

    /** Toca [url]; [onEnd] é chamado quando o trecho acaba (ou se der erro / demorar demais para começar). */
    fun play(url: String, onEnd: () -> Unit) {
        stop()
        val mp = MediaPlayer()
        player = mp
        val finished = AtomicBoolean(false)
        val started = AtomicBoolean(false)
        val end = {
            if (finished.compareAndSet(false, true) && player === mp) {
                stop()
                onEnd()
            }
        }
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(url)
            mp.setOnPreparedListener { started.set(true); playing = true; it.start() }
            mp.setOnCompletionListener { end() }
            mp.setOnErrorListener { _, _, _ -> end(); true }
            mp.prepareAsync()
            // internet lenta demais: desiste em 12 s e o Jarvis volta ao normal
            handler.postDelayed({ if (!started.get()) end() }, 12_000L)
        } catch (e: Exception) {
            end()
        }
    }

    fun stop() {
        pendingUrl = null
        playing = false
        val p = player ?: return
        player = null
        runCatching { if (p.isPlaying) p.stop() }
        runCatching { p.release() }
    }
}
