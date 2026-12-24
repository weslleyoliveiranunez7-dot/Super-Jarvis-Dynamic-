package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/**
 * Séries de TV pela API pública TVmaze (grátis, sem chave).
 * Exemplos:
 *   "fale sobre a série Breaking Bad" · "nota da série Dark"
 *   "quando estreou a série Lost" · "quando sai o próximo episódio de The Boys"
 * Se não achar com segurança (ou a internet cair), devolve null e o Gemini responde.
 */
object TvService {
    private val INFO = Regex("""^(?:jarvis )?(?:(?:me )?(?:fale|conte) sobre|informa[çc][õo]es (?:sobre|d[aeo]s?)|o que (?:é|e)|quando (?:estreou|come[çc]ou)) (?:a |uma )?s[ée]rie (.+)$""")
    private val NOTA = Regex("""^(?:jarvis )?(?:qual (?:é|e) )?(?:a )?nota d[aeo]s? s[ée]ries? (.+)$""")
    private val NEXT = Regex("""^(?:jarvis )?quando (?:sai|passa|estreia|vai ao ar) o pr[óo]ximo epis[óo]dio d[aeo]s? (?:s[ée]rie )?(.+)$""")

    private enum class Kind { INFO, NOTA, NEXT }

    private val GENRES = mapOf(
        "Drama" to "drama", "Comedy" to "comédia", "Action" to "ação", "Thriller" to "suspense",
        "Horror" to "terror", "Romance" to "romance", "Science-Fiction" to "ficção científica",
        "Fantasy" to "fantasia", "Crime" to "crime", "Adventure" to "aventura", "Mystery" to "mistério",
        "Family" to "família", "Anime" to "anime", "War" to "guerra", "Western" to "faroeste"
    )
    private val STATUS = mapOf(
        "Running" to "em exibição", "Ended" to "encerrada",
        "To Be Determined" to "com futuro indefinido", "In Development" to "em desenvolvimento"
    )
    private val MONTHS = listOf(
        "janeiro", "fevereiro", "março", "abril", "maio", "junho",
        "julho", "agosto", "setembro", "outubro", "novembro", "dezembro"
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

    /** "2026-10-20" -> "20 de outubro de 2026" */
    private fun dateLabel(iso: String): String? {
        val p = iso.split("-")
        if (p.size != 3) return null
        val m = p[1].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val d = p[2].toIntOrNull() ?: return null
        return "$d de ${MONTHS[m - 1]} de ${p[0]}"
    }

    suspend fun answer(ctx: Context, spoken: String): GovAnswer? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        val (kind, rest) = when {
            NEXT.find(clean) != null -> Kind.NEXT to NEXT.find(clean)!!.groupValues[1]
            NOTA.find(clean) != null -> Kind.NOTA to NOTA.find(clean)!!.groupValues[1]
            INFO.find(clean) != null -> Kind.INFO to INFO.find(clean)!!.groupValues[1]
            else -> return null
        }
        val name = rest.trim()
        if (name.isEmpty() || name.split(" ").size > 6) return null
        return withTimeoutOrNull(10_000L) {
            try {
                val url = "https://api.tvmaze.com/singlesearch/shows?q=${enc(name)}" +
                    if (kind == Kind.NEXT) "&embed=nextepisode" else ""
                val json = Api.get(ctx, url, if (kind == Kind.NEXT) 6 * Api.HORA else 7 * Api.DIA)
                    ?: return@withTimeoutOrNull null
                build(kind, JSONObject(json), name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun build(kind: Kind, o: JSONObject, asked: String): GovAnswer? {
        val title = o.optString("name")
        if (title.isBlank() || !matches(title, asked)) return null
        val tag = "TVmaze"
        val rating = o.optJSONObject("rating")?.optDouble("average", Double.NaN) ?: Double.NaN
        val ratingText = if (rating.isNaN()) null else String.format(Locale("pt", "BR"), "%.1f", rating)
        val year = o.optString("premiered").take(4).takeIf { it.length == 4 }
        val genres = o.optJSONArray("genres")?.let { a -> (0 until minOf(a.length(), 3)).map { a.getString(it).let { g -> GENRES[g] ?: g } } } ?: emptyList()
        val status = STATUS[o.optString("status")] ?: o.optString("status")

        return when (kind) {
            Kind.NOTA ->
                if (ratingText == null) GovAnswer("A série $title ainda não tem nota no TVmaze.", title, "Sem nota", tag)
                else GovAnswer("A série $title tem nota média $ratingText, de 10, no TVmaze.", title, "Nota $ratingText", tag)
            Kind.NEXT -> {
                val ep = o.optJSONObject("_embedded")?.optJSONObject("nextepisode")
                val date = ep?.optString("airdate")?.let { dateLabel(it) }
                if (ep == null || date == null) {
                    GovAnswer("Não há próximo episódio agendado para $title no momento.", title, "Sem episódio agendado", tag)
                } else {
                    val season = ep.optInt("season", 0)
                    val number = ep.optInt("number", 0)
                    val which = if (season > 0 && number > 0) ", temporada $season, episódio $number," else ""
                    GovAnswer("O próximo episódio de $title$which vai ao ar em $date.", title, "Próximo episódio: $date", tag)
                }
            }
            Kind.INFO -> {
                val speech = buildString {
                    append("$title é uma série")
                    if (year != null) append(" que estreou em $year")
                    if (status.isNotBlank()) append(", $status")
                    append(".")
                    if (genres.isNotEmpty()) append(" Gêneros: ${joinPt(genres)}.")
                    if (ratingText != null) append(" Nota média $ratingText.")
                }
                val summary = listOfNotNull(year, status.takeIf { it.isNotBlank() }, ratingText?.let { "Nota $it" })
                    .joinToString("  ·  ")
                GovAnswer(speech, title, summary, tag)
            }
        }
    }
}
