package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/**
 * Animes pela API pública Jikan (dados do MyAnimeList, grátis, sem chave).
 * Exemplos:
 *   "fale sobre o anime Naruto" · "nota do anime Death Note"
 *   "quantos episódios tem o anime One Piece"
 *   "melhores animes" · "animes da temporada"
 * Se não achar com segurança (ou a internet cair), devolve null e o Gemini responde.
 */
object AnimeService {
    private val INFO = Regex("""^(?:jarvis )?(?:(?:me )?(?:fale|conte) sobre|informa[çc][õo]es (?:sobre|d[aeo]s?)|o que (?:é|e)) (?:o |um )?anime (.+)$""")
    private val NOTA = Regex("""^(?:jarvis )?(?:qual (?:é|e) )?(?:a )?nota d[aeo]s? anime (.+)$""")
    private val EPS = Regex("""^(?:jarvis )?quantos epis[óo]dios (?:tem|possui) (?:o )?anime (.+)$""")
    private val TOP = Regex("""^(?:jarvis )?(?:quais (?:são|sao) )?(?:os )?(?:melhores|top|mais populares) animes?(?: de todos os tempos)?$""")
    private val SEASON = Regex("""^(?:jarvis )?(?:quais (?:são|sao) )?(?:os )?animes (?:da temporada|do momento|em exibi[çc][ãa]o)$""")

    private enum class Kind { INFO, NOTA, EPS }

    private val GENRES = mapOf(
        "Action" to "ação", "Adventure" to "aventura", "Comedy" to "comédia", "Drama" to "drama",
        "Fantasy" to "fantasia", "Horror" to "terror", "Romance" to "romance", "Sci-Fi" to "ficção científica",
        "Sports" to "esportes", "Mystery" to "mistério", "Slice of Life" to "cotidiano",
        "Supernatural" to "sobrenatural", "Suspense" to "suspense"
    )
    private val STATUS = mapOf(
        "Finished Airing" to "finalizado", "Currently Airing" to "em exibição", "Not yet aired" to "ainda não estreou"
    )
    private val TYPES = mapOf(
        "TV" to "série de TV", "Movie" to "filme", "OVA" to "OVA", "ONA" to "ONA", "Special" to "especial"
    )

    private fun norm(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    private fun joinPt(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString(", ") + " e " + items.last()
    }

    private fun matches(candidate: String, query: String): Boolean {
        val key = norm(query).split(" ").filter { it.length >= 3 }
        val nc = norm(candidate)
        return if (key.isEmpty()) nc == norm(query) else key.all { nc.contains(it) }
    }

    private fun nameOf(o: JSONObject): String =
        o.optString("title_english").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("title")

    private fun score(o: JSONObject): String? {
        val s = o.optDouble("score", Double.NaN)
        return if (s.isNaN() || s <= 0.0) null else String.format(Locale("pt", "BR"), "%.1f", s)
    }

    suspend fun answer(ctx: Context, spoken: String): GovAnswer? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        return withTimeoutOrNull(10_000L) {
            try {
                when {
                    TOP.matches(clean) -> list(ctx, "https://api.jikan.moe/v4/top/anime?limit=5&sfw=true", "Melhores animes", "Os animes mais bem avaliados do MyAnimeList são")
                    SEASON.matches(clean) -> list(ctx, "https://api.jikan.moe/v4/seasons/now?limit=5&sfw=true&filter=tv", "Animes da temporada", "Entre os animes da temporada estão")
                    else -> {
                        val (kind, rest) = when {
                            EPS.find(clean) != null -> Kind.EPS to EPS.find(clean)!!.groupValues[1]
                            NOTA.find(clean) != null -> Kind.NOTA to NOTA.find(clean)!!.groupValues[1]
                            INFO.find(clean) != null -> Kind.INFO to INFO.find(clean)!!.groupValues[1]
                            else -> return@withTimeoutOrNull null
                        }
                        val name = rest.trim()
                        if (name.isEmpty() || name.split(" ").size > 6) return@withTimeoutOrNull null
                        one(ctx, kind, name)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    private suspend fun list(ctx: Context, url: String, title: String, intro: String): GovAnswer? {
        val json = Api.get(ctx, url, 12 * Api.HORA) ?: return null
        val arr: JSONArray = JSONObject(json).optJSONArray("data") ?: return null
        val items = (0 until minOf(arr.length(), 5)).map { arr.getJSONObject(it) }
        if (items.isEmpty()) return null
        val names = items.map { nameOf(it) }
        val summary = items.joinToString("  ·  ") { o -> nameOf(o) + (score(o)?.let { " $it" } ?: "") }
        return GovAnswer("$intro: ${joinPt(names)}.", title, summary, "Jikan")
    }

    private suspend fun one(ctx: Context, kind: Kind, asked: String): GovAnswer? {
        val json = Api.get(ctx, "https://api.jikan.moe/v4/anime?q=${enc(asked)}&limit=5&sfw=true", 7 * Api.DIA) ?: return null
        val arr = JSONObject(json).optJSONArray("data") ?: return null
        var found: JSONObject? = null
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val candidates = mutableListOf(o.optString("title"), o.optString("title_english"))
            o.optJSONArray("titles")?.let { t -> for (k in 0 until t.length()) candidates.add(t.getJSONObject(k).optString("title")) }
            if (candidates.any { it.isNotBlank() && matches(it, asked) }) { found = o; break }
        }
        val o = found ?: return null
        val name = nameOf(o)
        val sc = score(o)
        val eps = o.optInt("episodes", 0)
        val year = o.optInt("year", 0)
        val status = STATUS[o.optString("status")] ?: ""
        val type = TYPES[o.optString("type")] ?: "anime"
        val genres = o.optJSONArray("genres")?.let { a ->
            (0 until minOf(a.length(), 3)).map { a.getJSONObject(it).optString("name").let { g -> GENRES[g] ?: g } }
        } ?: emptyList()
        val tag = "Jikan"

        return when (kind) {
            Kind.NOTA ->
                if (sc == null) GovAnswer("$name ainda não tem nota no MyAnimeList.", name, "Sem nota", tag)
                else GovAnswer("$name tem nota $sc, de 10, no MyAnimeList.", name, "Nota $sc", tag)
            Kind.EPS ->
                if (eps > 0) GovAnswer("$name tem $eps episódios.", name, "$eps episódios", tag)
                else GovAnswer("O MyAnimeList ainda não informa o total de episódios de $name. Pode estar em exibição.", name, "Total desconhecido", tag)
            Kind.INFO -> {
                val speech = buildString {
                    append("$name é um $type")
                    if (year > 0) append(" de $year")
                    if (status.isNotBlank()) append(", $status")
                    append(".")
                    if (eps > 0) append(" Tem $eps episódios.")
                    if (sc != null) append(" Nota $sc.")
                    if (genres.isNotEmpty()) append(" Gêneros: ${joinPt(genres)}.")
                }
                val summary = listOfNotNull(
                    if (year > 0) year.toString() else null, if (eps > 0) "$eps eps." else null, sc?.let { "Nota $it" }
                ).joinToString("  ·  ")
                GovAnswer(speech, name, summary, tag)
            }
        }
    }
}
