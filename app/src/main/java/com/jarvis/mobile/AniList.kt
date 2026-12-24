package com.jarvis.mobile

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Animes e mangás pela API pública AniList (GraphQL, grátis, sem chave).
 * Complementa o Jikan com o que ele não faz:
 *   "fale sobre o mangá Berserk" · "nota do mangá Vagabond" · "quantos capítulos tem o mangá Chainsaw Man"
 *   "quando sai o próximo episódio do anime Blue Lock" · "quem é o personagem Isagi Yoichi"
 *   "animes em alta"
 * Se não achar com segurança (ou a internet cair), devolve null e o Gemini (ou outro serviço) responde.
 */
object AniListService {
    private val MANGA_INFO = Regex("""^(?:jarvis )?(?:(?:me )?(?:fale|conte) sobre|informa[çc][õo]es (?:sobre|d[aeo]s?)|o que (?:é|e)) (?:o |um )?mang[aá] (.+)$""")
    private val MANGA_NOTA = Regex("""^(?:jarvis )?(?:qual (?:é|e) )?(?:a )?nota d[aeo]s? mang[aá] (.+)$""")
    private val MANGA_CAPS = Regex("""^(?:jarvis )?quantos cap[íi]tulos (?:tem|possui) (?:o )?mang[aá] (.+)$""")
    private val NEXT_EP = Regex("""^(?:jarvis )?quando (?:sai|passa|estreia|vai ao ar|lan[çc]a) o pr[óo]ximo epis[óo]dio d[aeo]s? anime (.+)$""")
    private val CHARACTER = Regex("""^(?:jarvis )?(?:quem (?:é|e)|(?:me )?(?:fale|conte) sobre) (?:o |a )?personagem (.+)$""")
    private val TREND = Regex("""^(?:jarvis )?(?:quais (?:são|sao) )?(?:os )?animes (?:em alta|do momento|bombando)$""")

    private enum class Kind { MANGA_INFO, MANGA_NOTA, MANGA_CAPS, NEXT_EP, CHARACTER }

    private val STATUS = mapOf(
        "FINISHED" to "finalizado", "RELEASING" to "em publicação ou exibição", "NOT_YET_RELEASED" to "ainda não lançado",
        "CANCELLED" to "cancelado", "HIATUS" to "em hiato"
    )
    private val GENRES = mapOf(
        "Action" to "ação", "Adventure" to "aventura", "Comedy" to "comédia", "Drama" to "drama",
        "Fantasy" to "fantasia", "Horror" to "terror", "Romance" to "romance", "Sci-Fi" to "ficção científica",
        "Sports" to "esportes", "Mystery" to "mistério", "Slice of Life" to "cotidiano",
        "Supernatural" to "sobrenatural", "Psychological" to "psicológico", "Thriller" to "suspense"
    )

    private val MEDIA_QUERY = """
        query (${'$'}s: String, ${'$'}t: MediaType) {
          Media(search: ${'$'}s, type: ${'$'}t) {
            title { romaji english } synonyms chapters volumes episodes status averageScore genres
            startDate { year }
            nextAiringEpisode { airingAt episode }
          }
        }"""
    private val CHARACTER_QUERY = """
        query (${'$'}s: String) {
          Character(search: ${'$'}s) {
            name { full alternative }
            media(perPage: 3, sort: POPULARITY_DESC) { nodes { title { romaji english } } }
          }
        }"""
    private val TREND_QUERY = """
        query {
          Page(perPage: 5) {
            media(type: ANIME, sort: TRENDING_DESC) { title { romaji english } averageScore }
          }
        }"""

    private val cache = HashMap<String, Pair<Long, JSONObject>>()

    @Synchronized
    private fun cacheGet(key: String): JSONObject? {
        val hit = cache[key] ?: return null
        return if (System.currentTimeMillis() - hit.first < Api.HORA * 6) hit.second else null
    }

    @Synchronized
    private fun cachePut(key: String, value: JSONObject) {
        if (cache.size > 30) cache.clear()
        cache[key] = System.currentTimeMillis() to value
    }

    private fun norm(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    private fun matches(candidates: List<String>, query: String): Boolean {
        val key = norm(query).split(" ").filter { it.length >= 3 }
        return candidates.filter { it.isNotBlank() }.any { c ->
            val nc = norm(c)
            if (key.isEmpty()) nc == norm(query) else key.all { nc.contains(it) }
        }
    }

    private fun joinPt(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString(", ") + " e " + items.last()
    }

    private fun titleOf(t: JSONObject?): String =
        t?.optString("english")?.takeIf { it.isNotBlank() && it != "null" } ?: t?.optString("romaji").orEmpty()

    private suspend fun gql(query: String, vars: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        val body = JSONObject().put("query", query).put("variables", vars).toString()
        cacheGet(body)?.let { return@withContext it }
        var c: HttpURLConnection? = null
        try {
            c = URL("https://graphql.anilist.co").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 7000
            c.readTimeout = 7000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "JarvisMobile/1.0")
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (c.responseCode !in 200..299) return@withContext null
            val text = c.inputStream.bufferedReader().use { it.readText() }
            val data = JSONObject(text).optJSONObject("data")
            if (data != null) cachePut(body, data)
            data
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            c?.disconnect()
        }
    }

    suspend fun answer(@Suppress("UNUSED_PARAMETER") ctx: android.content.Context, spoken: String): GovAnswer? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        return withTimeoutOrNull(10_000L) {
            try {
                if (TREND.matches(clean)) return@withTimeoutOrNull trending()
                val (kind, rest) = when {
                    NEXT_EP.find(clean) != null -> Kind.NEXT_EP to NEXT_EP.find(clean)!!.groupValues[1]
                    MANGA_CAPS.find(clean) != null -> Kind.MANGA_CAPS to MANGA_CAPS.find(clean)!!.groupValues[1]
                    MANGA_NOTA.find(clean) != null -> Kind.MANGA_NOTA to MANGA_NOTA.find(clean)!!.groupValues[1]
                    MANGA_INFO.find(clean) != null -> Kind.MANGA_INFO to MANGA_INFO.find(clean)!!.groupValues[1]
                    CHARACTER.find(clean) != null -> Kind.CHARACTER to CHARACTER.find(clean)!!.groupValues[1]
                    else -> return@withTimeoutOrNull null
                }
                val name = rest.trim()
                if (name.isEmpty() || name.split(" ").size > 6) return@withTimeoutOrNull null
                if (kind == Kind.CHARACTER) character(name) else media(kind, name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    private suspend fun trending(): GovAnswer? {
        val data = gql(TREND_QUERY, JSONObject()) ?: return null
        val arr: JSONArray = data.optJSONObject("Page")?.optJSONArray("media") ?: return null
        val items = (0 until arr.length()).map { arr.getJSONObject(it) }
        if (items.isEmpty()) return null
        val names = items.map { titleOf(it.optJSONObject("title")) }
        val summary = items.indices.joinToString("  ·  ") { i ->
            val s = items[i].optInt("averageScore", 0)
            names[i] + if (s > 0) String.format(Locale("pt", "BR"), " %.1f", s / 10.0) else ""
        }
        return GovAnswer("Os animes em alta no AniList agora são: ${joinPt(names)}.", "Animes em alta", summary, "AniList")
    }

    private suspend fun media(kind: Kind, asked: String): GovAnswer? {
        val type = if (kind == Kind.NEXT_EP) "ANIME" else "MANGA"
        val vars = JSONObject().put("s", asked).put("t", type)
        val m = gql(MEDIA_QUERY, vars)?.optJSONObject("Media") ?: return null
        val titles = m.optJSONObject("title")
        val syn = m.optJSONArray("synonyms")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        val candidates = listOf(titles?.optString("romaji").orEmpty(), titles?.optString("english").orEmpty()) + syn
        if (!matches(candidates, asked)) return null
        val name = titleOf(titles)
        val tag = "AniList"
        val score = m.optInt("averageScore", 0)
        val scoreText = if (score > 0) String.format(Locale("pt", "BR"), "%.1f", score / 10.0) else null
        val chapters = m.optInt("chapters", 0)
        val volumes = m.optInt("volumes", 0)
        val year = m.optJSONObject("startDate")?.optInt("year", 0) ?: 0
        val status = STATUS[m.optString("status")] ?: ""
        val genres = m.optJSONArray("genres")?.let { a ->
            (0 until minOf(a.length(), 3)).map { a.getString(it).let { g -> GENRES[g] ?: g } }
        } ?: emptyList()

        return when (kind) {
            Kind.MANGA_NOTA ->
                if (scoreText == null) GovAnswer("O mangá $name ainda não tem nota no AniList.", name, "Sem nota", tag)
                else GovAnswer("O mangá $name tem nota $scoreText, de 10, no AniList.", name, "Nota $scoreText", tag)
            Kind.MANGA_CAPS ->
                if (chapters > 0) GovAnswer(
                    "O mangá $name tem $chapters capítulos" + (if (volumes > 0) ", em $volumes volumes." else "."),
                    name, "$chapters capítulos", tag
                ) else GovAnswer(
                    "O AniList não informa o total de capítulos de $name. Ele pode ainda estar em publicação.",
                    name, "Total desconhecido", tag
                )
            Kind.NEXT_EP -> {
                val next = m.optJSONObject("nextAiringEpisode")
                if (next == null) {
                    GovAnswer("Não há próximo episódio agendado para $name no momento.", name, "Sem episódio agendado", tag)
                } else {
                    val whenText = SimpleDateFormat("EEEE, d 'de' MMMM, HH'h'mm", Locale("pt", "BR"))
                        .format(Date(next.optLong("airingAt") * 1000L))
                    val ep = next.optInt("episode", 0)
                    GovAnswer(
                        "O episódio $ep de $name vai ao ar em $whenText.",
                        name, "Episódio $ep  ·  $whenText", tag
                    )
                }
            }
            else -> {
                val speech = buildString {
                    append("$name é um mangá")
                    if (year > 0) append(" de $year")
                    if (status.isNotBlank()) append(", $status")
                    append(".")
                    if (chapters > 0) append(" Tem $chapters capítulos.")
                    if (scoreText != null) append(" Nota $scoreText.")
                    if (genres.isNotEmpty()) append(" Gêneros: ${joinPt(genres)}.")
                }
                val summary = listOfNotNull(
                    if (year > 0) year.toString() else null, if (chapters > 0) "$chapters caps." else null,
                    scoreText?.let { "Nota $it" }
                ).joinToString("  ·  ")
                GovAnswer(speech, name, summary, tag)
            }
        }
    }

    private suspend fun character(asked: String): GovAnswer? {
        val data = gql(CHARACTER_QUERY, JSONObject().put("s", asked)) ?: return null
        val c = data.optJSONObject("Character") ?: return null
        val nameObj = c.optJSONObject("name")
        val full = nameObj?.optString("full").orEmpty()
        val alt = nameObj?.optJSONArray("alternative")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        if (full.isBlank() || !matches(listOf(full) + alt, asked)) return null
        val nodes = c.optJSONObject("media")?.optJSONArray("nodes")
        val works = LinkedHashSet<String>()
        if (nodes != null) for (i in 0 until nodes.length()) {
            val t = titleOf(nodes.getJSONObject(i).optJSONObject("title"))
            if (t.isNotBlank()) works.add(t)
        }
        if (works.isEmpty()) return null
        val list = works.toList()
        return GovAnswer("$full é um personagem de ${joinPt(list)}.", full, list.joinToString("  ·  "), "AniList")
    }
}
