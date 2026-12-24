package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Locale
import java.util.TimeZone

/** Países (e nacionalidades) em inglês, como vêm das APIs de esporte, para português. */
internal val COUNTRY_PT = mapOf(
    "Brazil" to "Brasil", "England" to "Inglaterra", "Spain" to "Espanha", "Italy" to "Itália",
    "Germany" to "Alemanha", "France" to "França", "Portugal" to "Portugal", "Argentina" to "Argentina",
    "Uruguay" to "Uruguai", "USA" to "Estados Unidos", "United States" to "Estados Unidos",
    "Netherlands" to "Países Baixos", "Mexico" to "México", "Belgium" to "Bélgica", "Japan" to "Japão",
    "Australia" to "Austrália", "Monaco" to "Mônaco", "Canada" to "Canadá", "Scotland" to "Escócia",
    "Colombia" to "Colômbia", "Chile" to "Chile", "Croatia" to "Croácia", "Denmark" to "Dinamarca",
    "Norway" to "Noruega", "Sweden" to "Suécia", "Switzerland" to "Suíça", "Turkey" to "Turquia",
    "Saudi Arabia" to "Arábia Saudita", "United Arab Emirates" to "Emirados Árabes", "UAE" to "Emirados Árabes",
    "Bahrain" to "Bahrein", "Qatar" to "Catar", "Singapore" to "Singapura", "Hungary" to "Hungria",
    "Austria" to "Áustria", "Azerbaijan" to "Azerbaijão", "China" to "China", "Great Britain" to "Reino Unido",
    "United Kingdom" to "Reino Unido", "Nigeria" to "Nigéria", "Senegal" to "Senegal", "Egypt" to "Egito"
)

/**
 * Esportes pela API pública TheSportsDB (chave gratuita de teste "3", sem cadastro).
 * Exemplos:
 *   "fale sobre o time Flamengo" · "quando é o próximo jogo do Corinthians"
 *   "qual foi o último jogo do Palmeiras" · "quem é o jogador Neymar"
 * A chave grátis é compartilhada e limitada: o Jarvis guarda tudo em cache. Falhou: devolve null e o Gemini responde.
 */
object SportsService {
    private const val BASE = "https://www.thesportsdb.com/api/v1/json/3"

    private val TEAM = Regex("""^(?:jarvis )?(?:(?:me )?(?:fale|conte) sobre|informa[çc][õo]es (?:sobre|d[aeo]s?)) (?:o |a )?(?:time|clube) (.+)$""")
    private val NEXT = Regex("""^(?:jarvis )?(?:quando (?:é|e|será|sera) )?o pr[óo]ximo jogo d[aeo]s? (?:time |clube )?(.+)$""")
    private val LAST = Regex("""^(?:jarvis )?(?:(?:como foi|qual foi|qual (?:é|e)|me fale d?o|resultado d?o) )?(?:o )?(?:resultado d[oa] )?[úu]ltimo jogo d[aeo]s? (?:time |clube )?(.+)$""")
    private val PLAYER = Regex("""^(?:jarvis )?(?:quem (?:é|e)|(?:me )?(?:fale|conte) sobre) (?:o |a )?(?:jogador|jogadora|atleta) (.+)$""")

    private enum class Kind { TEAM, NEXT, LAST, PLAYER }

    private val POSITIONS = mapOf(
        "Forward" to "atacante", "Striker" to "atacante", "Midfielder" to "meio-campista",
        "Defender" to "zagueiro", "Goalkeeper" to "goleiro", "Centre-Back" to "zagueiro",
        "Left-Back" to "lateral esquerdo", "Right-Back" to "lateral direito", "Winger" to "ponta"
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

    private fun matches(candidates: List<String>, query: String): Boolean {
        val key = norm(query).split(" ").filter { it.length >= 3 }
        return candidates.filter { it.isNotBlank() && it != "null" }.any { c ->
            val nc = norm(c)
            if (key.isEmpty()) nc == norm(query) else key.all { nc.contains(it) }
        }
    }

    private fun country(c: String) = COUNTRY_PT[c] ?: c

    /** "2026-10-20" + "21:30:00" (UTC) -> "terça-feira, 20 de outubro, 18h30" (hora do celular) */
    private fun whenText(date: String, time: String?): String? {
        if (date.isBlank() || date == "null") return null
        val dayFmt = SimpleDateFormat("EEEE, d 'de' MMMM", Locale("pt", "BR"))
        val cleanTime = time?.takeIf { it.isNotBlank() && it != "null" && !it.startsWith("00:00") }
        return try {
            if (cleanTime == null) {
                val d = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(date) ?: return date
                dayFmt.format(d)
            } else {
                val parser = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
                val d = parser.parse("$date ${cleanTime.take(8)}") ?: return date
                SimpleDateFormat("EEEE, d 'de' MMMM, HH'h'mm", Locale("pt", "BR")).format(d)
            }
        } catch (e: Exception) {
            val p = date.split("-")
            val m = p.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 }
            if (p.size == 3 && m != null) "${p[2].toIntOrNull() ?: p[2]} de ${MONTHS[m - 1]}" else date
        }
    }

    suspend fun answer(ctx: Context, spoken: String): GovAnswer? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        val (kind, rest) = when {
            NEXT.find(clean) != null -> Kind.NEXT to NEXT.find(clean)!!.groupValues[1]
            LAST.find(clean) != null -> Kind.LAST to LAST.find(clean)!!.groupValues[1]
            PLAYER.find(clean) != null -> Kind.PLAYER to PLAYER.find(clean)!!.groupValues[1]
            TEAM.find(clean) != null -> Kind.TEAM to TEAM.find(clean)!!.groupValues[1]
            else -> return null
        }
        val name = rest.trim()
        if (name.isEmpty() || name.split(" ").size > 5) return null
        return withTimeoutOrNull(12_000L) {
            try {
                if (kind == Kind.PLAYER) player(ctx, name) else teamQuery(ctx, kind, name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    private suspend fun findTeam(ctx: Context, name: String): JSONObject? {
        val json = Api.get(ctx, "$BASE/searchteams.php?t=${enc(norm(name))}", 7 * Api.DIA) ?: return null
        val arr = JSONObject(json).optJSONArray("teams") ?: return null
        val list = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { matches(listOf(it.optString("strTeam"), it.optString("strAlternate")), name) }
        if (list.isEmpty()) return null
        val wanted = norm(name)
        return list.firstOrNull { norm(it.optString("strTeam")) == wanted && it.optString("strSport") == "Soccer" }
            ?: list.firstOrNull { it.optString("strSport") == "Soccer" }
            ?: list.first()
    }

    private suspend fun teamQuery(ctx: Context, kind: Kind, asked: String): GovAnswer? {
        val team = findTeam(ctx, asked) ?: return null
        val name = team.optString("strTeam")
        val id = team.optString("idTeam")
        val tag = "TheSportsDB"
        return when (kind) {
            Kind.NEXT -> {
                val json = Api.get(ctx, "$BASE/eventsnext.php?id=$id", Api.HORA) ?: return null
                val arr = JSONObject(json).optJSONArray("events") ?: return null
                val today = LocalDate.now().toString()
                val ev = (0 until arr.length()).map { arr.getJSONObject(it) }
                    .filter { it.optString("dateEvent") >= today }
                    .minByOrNull { it.optString("dateEvent") } ?: return null
                val whenStr = whenText(ev.optString("dateEvent"), ev.optString("strTime")) ?: return null
                val league = ev.optString("strLeague").takeIf { it.isNotBlank() && it != "null" }
                val title = ev.optString("strEvent").replace(" vs ", " contra ")
                GovAnswer(
                    "O próximo jogo do $name é $title" + (if (league != null) ", pelo $league" else "") + ", em $whenStr.",
                    "Próximo jogo: $name", "$title  ·  $whenStr", tag
                )
            }
            Kind.LAST -> {
                val json = Api.get(ctx, "$BASE/eventslast.php?id=$id", Api.HORA) ?: return null
                val arr = JSONObject(json).optJSONArray("results") ?: return null
                val ev = (0 until arr.length()).map { arr.getJSONObject(it) }
                    .filter { it.optString("intHomeScore").let { s -> s.isNotBlank() && s != "null" } }
                    .maxByOrNull { it.optString("dateEvent") } ?: return null
                val home = ev.optString("strHomeTeam")
                val away = ev.optString("strAwayTeam")
                val hs = ev.optString("intHomeScore")
                val aw = ev.optString("intAwayScore")
                val league = ev.optString("strLeague").takeIf { it.isNotBlank() && it != "null" }
                val whenStr = whenText(ev.optString("dateEvent"), null)
                GovAnswer(
                    "O último jogo do $name foi $home $hs a $aw $away" +
                        (if (league != null) ", pelo $league" else "") + (if (whenStr != null) ", em $whenStr." else "."),
                    "Último jogo: $name", "$home $hs x $aw $away", tag
                )
            }
            else -> {
                val country = team.optString("strCountry").takeIf { it.isNotBlank() && it != "null" }?.let { country(it) }
                val year = team.optString("intFormedYear").takeIf { it.length == 4 }
                val league = team.optString("strLeague").takeIf { it.isNotBlank() && it != "null" }
                val stadium = team.optString("strStadium").takeIf { it.isNotBlank() && it != "null" }
                val sport = team.optString("strSport")
                val speech = buildString {
                    append(if (sport == "Soccer" || sport.isBlank()) "$name é um clube" else "$name é uma equipe de $sport")
                    if (country != null) append(" do país $country")
                    if (year != null) append(", fundado em $year")
                    append(".")
                    if (league != null) append(" Joga na liga $league.")
                    if (stadium != null) append(" O estádio é o $stadium.")
                }
                val summary = listOfNotNull(country, year?.let { "Desde $it" }, stadium).joinToString("  ·  ")
                GovAnswer(speech, name, summary, tag)
            }
        }
    }

    private suspend fun player(ctx: Context, asked: String): GovAnswer? {
        val json = Api.get(ctx, "$BASE/searchplayers.php?p=${enc(norm(asked))}", 7 * Api.DIA) ?: return null
        val arr = JSONObject(json).optJSONArray("player") ?: return null
        val list = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { matches(listOf(it.optString("strPlayer")), asked) }
        val p = list.firstOrNull { it.optString("strSport") == "Soccer" } ?: list.firstOrNull() ?: return null
        val name = p.optString("strPlayer")
        val team = p.optString("strTeam").takeIf { it.isNotBlank() && it != "null" && !it.startsWith("_") }
        val position = p.optString("strPosition").takeIf { it.isNotBlank() && it != "null" }?.let { POSITIONS[it] ?: it.lowercase(Locale.ROOT) }
        val nationality = p.optString("strNationality").takeIf { it.isNotBlank() && it != "null" }?.let { country(it) }
        val born = p.optString("dateBorn").take(4).takeIf { it.length == 4 && it.all { c -> c.isDigit() } }
        val speech = buildString {
            append(name)
            append(if (position != null) " é $position" else " é um atleta")
            if (team != null) append(" do $team")
            append(".")
            if (nationality != null) append(" Nacionalidade: $nationality.")
            if (born != null) append(" Nasceu em $born.")
        }
        val summary = listOfNotNull(position, team, nationality, born).joinToString("  ·  ")
        return GovAnswer(speech, name, summary, "TheSportsDB")
    }
}
