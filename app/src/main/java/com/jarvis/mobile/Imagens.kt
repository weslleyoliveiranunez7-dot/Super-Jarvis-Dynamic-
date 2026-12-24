package com.jarvis.mobile

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/*
 * Imagens (Etapa de pop-ups com imagens).
 * - Picsum (https://picsum.photos/id/{id}/{largura}/{altura}): foto de enfeite para pop-ups de pergunta e Wikipédia sem foto.
 * - PokéAPI: "pokémon Pikachu" / "pokémon aleatório" -> pop-up com as imagens do Pokémon.
 * - NASA Images API: fotos e vídeos dentro do Olho de Deus (aba NASA).
 * Tudo grátis e sem chave. Sem biblioteca nova: as imagens são baixadas com HttpURLConnection e guardadas em cache na memória.
 */

/** Baixa imagens e guarda as últimas na memória (limite pequeno, para o A04 não sofrer). */
object Img {
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 16).toInt().coerceAtMost(24 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Devolve a imagem já reduzida (lado maior perto de [maxPx]) ou null se falhou. */
    suspend fun load(url: String, maxPx: Int = 640): Bitmap? = withContext(Dispatchers.IO) {
        cache.get(url)?.let { return@withContext it }
        runCatching {
            val c = URL(url.replace("http://", "https://")).openConnection() as HttpURLConnection
            val bytes = try {
                c.connectTimeout = 8000
                c.readTimeout = 10000
                c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", "JarvisMobile/1.0")
                if (c.responseCode !in 200..299) return@runCatching null
                c.inputStream.use { it.readBytes() }
            } finally {
                c.disconnect()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.also { cache.put(url, it) }
        }.getOrNull()
    }
}

/** Mostra uma imagem da internet. Se não carregar, chama [onFail] (o pop-up então esconde o espaço). */
@Composable
fun RemoteImage(
    url: String,
    modifier: Modifier = Modifier,
    scale: ContentScale = ContentScale.Crop,
    onFail: () -> Unit = {}
) {
    var bmp by remember(url) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url) {
        val b = Img.load(url)
        if (b == null) onFail() else bmp = b
    }
    Box(modifier.background(Color(0xFF10223A))) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = scale) }
    }
}

/** Picsum: o endereço da foto é montado na hora (sem internet no meio), então o Jarvis nunca atrasa a fala. */
object PicsumService {
    /** Entre 0 e 84 todos os números existem no Picsum; o mesmo assunto sempre cai na mesma foto. */
    fun url(seed: String, w: Int = 400, h: Int = 240): String {
        val id = abs(seed.lowercase(Locale.ROOT).hashCode()) % 85
        return "https://picsum.photos/id/$id/$w/$h"
    }
}

private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

/**
 * PokéAPI (grátis, sem chave). Exemplos: "pokémon Pikachu" · "me mostre o pokémon Charizard" · "pokémon aleatório".
 * Devolve fala + pop-up com as imagens do Pokémon; qualquer falha devolve null e o Gemini responde.
 */
object PokeService {
    private val TYPES = mapOf(
        "normal" to "normal", "fire" to "fogo", "water" to "água", "electric" to "elétrico", "grass" to "planta",
        "ice" to "gelo", "fighting" to "lutador", "poison" to "veneno", "ground" to "terra", "flying" to "voador",
        "psychic" to "psíquico", "bug" to "inseto", "rock" to "pedra", "ghost" to "fantasma", "dragon" to "dragão",
        "dark" to "sombrio", "steel" to "aço", "fairy" to "fada"
    )
    private val RANDOM_WORDS = setOf("aleatorio", "qualquer", "sorteado", "sorteie", "surpresa")
    private val SKIP = setOf("o", "a", "um", "uma", "do", "da", "de", "chamado", "nome", "tipo", "que", "meu", "favorito", "pra", "para", "mim")

    private fun clean(text: String): String =
        Normalizer.normalize(text.lowercase(Locale("pt", "BR")), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 -]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    suspend fun answer(ctx: Context, spoken: String): JarvisPart? {
        val text = clean(spoken)
        if (!Regex("\\bpokemons?\\b").containsMatchIn(text)) return null
        if (text.split(" ").size > 10) return null
        val after = text.substringAfter("pokemon").trim().split(" ").filter { it.isNotEmpty() && it !in SKIP }
        val word = after.firstOrNull()
        val key = when {
            word == null || word in RANDOM_WORDS -> (1..1025).random().toString()
            word.length < 3 -> return null
            else -> word
        }
        return withTimeoutOrNull(10_000L) {
            try {
                val json = Api.get(ctx, "https://pokeapi.co/api/v2/pokemon/${encode(key)}", 7 * Api.DIA)
                    ?: return@withTimeoutOrNull null
                val o = JSONObject(json)
                val name = o.optString("name").replaceFirstChar { it.uppercase() }
                val number = o.optInt("id")
                val types = o.optJSONArray("types")?.let { arr ->
                    (0 until arr.length()).map {
                        val t = arr.getJSONObject(it).getJSONObject("type").optString("name")
                        TYPES[t] ?: t
                    }
                }.orEmpty()
                val meters = o.optInt("height") / 10.0
                val kilos = o.optInt("weight") / 10.0
                val sprites = o.optJSONObject("sprites")
                val art = sprites?.optJSONObject("other")?.optJSONObject("official-artwork")?.optString("front_default")
                val images = listOfNotNull(
                    art?.takeIf { it.startsWith("http") },
                    sprites?.optString("front_default")?.takeIf { it.startsWith("http") },
                    sprites?.optString("front_shiny")?.takeIf { it.startsWith("http") }
                )
                if (name.isBlank() || images.isEmpty()) return@withTimeoutOrNull null
                val typeText = if (types.isEmpty()) "" else ", do tipo " + types.joinToString(" e ")
                fun num(v: Double) = String.format(Locale("pt", "BR"), "%.1f", v).removeSuffix(",0")
                val speech = "Esse é o $name, número $number da Pokédex$typeText. Mede ${num(meters)} metros e pesa ${num(kilos)} quilos."
                val summary = "#$number  ·  ${types.joinToString(" / ")}  ·  ${num(meters)} m  ·  ${num(kilos)} kg"
                JarvisPart(speech, name, summary, images = images)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
}

/** NASA Images API (grátis, sem chave): fotos e vídeos. Usada pela aba NASA do Olho de Deus. */
object NasaService {
    class Item(val id: String, val title: String, val isVideo: Boolean, val thumb: String)

    suspend fun search(ctx: Context, query: String): List<Item> = withTimeoutOrNull(12_000L) {
        try {
            val url = "https://images-api.nasa.gov/search?q=${encode(query)}&media_type=image,video&page_size=24"
            val json = Api.get(ctx, url, 6 * Api.HORA) ?: return@withTimeoutOrNull emptyList<Item>()
            val arr = JSONObject(json).getJSONObject("collection").getJSONArray("items")
            val out = ArrayList<Item>()
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                val d = e.getJSONArray("data").getJSONObject(0)
                val thumb = e.optJSONArray("links")?.optJSONObject(0)?.optString("href").orEmpty()
                if (thumb.isBlank()) continue
                out.add(Item(d.optString("nasa_id"), d.optString("title"), d.optString("media_type") == "video", thumb.replace("http://", "https://")))
            }
            out
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    } ?: emptyList()

    /** Endereço de um .mp4 do vídeo (prefere a versão leve para celular). */
    suspend fun videoUrl(ctx: Context, id: String): String? = withTimeoutOrNull(10_000L) {
        try {
            val json = Api.get(ctx, "https://images-api.nasa.gov/asset/${encode(id)}", 6 * Api.HORA)
                ?: return@withTimeoutOrNull null
            val arr = JSONObject(json).getJSONObject("collection").getJSONArray("items")
            val all = (0 until arr.length()).map { arr.getJSONObject(it).optString("href") }.filter { it.endsWith(".mp4") }
            val pick = all.firstOrNull { it.contains("~mobile") } ?: all.firstOrNull { it.contains("~medium") }
                ?: all.firstOrNull { !it.contains("~orig") } ?: all.firstOrNull()
            pick?.replace("http://", "https://")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
}

private val NasaLine = Color(0xFF19D9FF)
private val NasaText = Color(0xFFD7E6F5)
private val NasaBar = Color(0xFF10223A)

private val NASA_TOPICS = listOf(
    "Terra" to "earth from space", "ISS" to "international space station", "Marte" to "mars",
    "Galáxias" to "galaxy", "Foguetes" to "rocket launch", "Sol" to "sun"
)

/** Aba NASA do Olho de Deus: assuntos em cima, fotos e vídeos embaixo. Toque num vídeo para assistir. */
@Composable
fun NasaGallery(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var topic by remember { mutableStateOf(0) }
    var list by remember { mutableStateOf<List<NasaService.Item>>(emptyList()) }
    var status by remember { mutableStateOf("Carregando...") }

    LaunchedEffect(topic) {
        status = "Carregando..."
        list = emptyList()
        val found = NasaService.search(ctx, NASA_TOPICS[topic].second)
        list = found
        status = if (found.isEmpty()) "Sem sinal da NASA" else ""
    }

    Column(modifier.background(Color(0xFF07101C))) {
        LazyRow(
            Modifier.fillMaxWidth().background(NasaBar).padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(NASA_TOPICS.size) { i ->
                BasicText(
                    NASA_TOPICS[i].first.uppercase(),
                    modifier = Modifier.clickable { topic = i }.padding(vertical = 4.dp),
                    style = TextStyle(
                        color = if (i == topic) NasaLine else NasaText.copy(alpha = 0.6f),
                        fontSize = 11.sp, fontWeight = FontWeight.Bold
                    )
                )
            }
        }
        if (status.isNotEmpty()) {
            BasicText(status, Modifier.padding(12.dp), style = TextStyle(color = NasaText, fontSize = 12.sp))
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.id }) { item ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = item.isVideo) {
                            scope.launch {
                                val url = NasaService.videoUrl(ctx, item.id)
                                if (url == null) status = "Vídeo indisponível"
                                else runCatching {
                                    ctx.startActivity(
                                        Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/mp4")
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }.onFailure { status = "Nenhum player de vídeo encontrado" }
                            }
                        }
                ) {
                    Box(Modifier.fillMaxWidth().height(170.dp)) {
                        RemoteImage(item.thumb, Modifier.fillMaxSize())
                        if (item.isVideo) {
                            BasicText(
                                "▶ VÍDEO",
                                modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                                    .background(Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                                style = TextStyle(color = NasaLine, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                    BasicText(
                        item.title,
                        modifier = Modifier.fillMaxWidth().background(NasaBar).padding(8.dp),
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = NasaText, fontSize = 12.sp)
                    )
                }
            }
        }
    }
}
