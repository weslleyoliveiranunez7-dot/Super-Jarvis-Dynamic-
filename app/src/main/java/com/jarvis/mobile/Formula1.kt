package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.time.OffsetDateTime
import java.time.Year
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Fórmula 1 pela API pública OpenF1 (dados históricos, grátis, sem chave).
 * Exemplos:
 *   "quem ganhou o último GP" · "resultado do último grande prêmio" · "pódio do último GP de Fórmula 1"
 *   "quando é o próximo GP" · "próxima corrida de Fórmula 1"
 * Se não achar (ou a internet cair), devolve null e o Gemini responde.
 */
object F1Service {
    private const val BASE = "https://api.openf1.org/v1"

    private val IS_F1 = Regex("""\b(?:gp|grande premio|f1|formula 1|formula um)\b""")
    private val WANTS_RESULT = Regex("""\b(?:ganhou|venceu|vencedor|ganhador|resultado|podio)\b""")
    private val WANTS_NEXT = Regex("""\b(?:proximo|proxima)\b""")

    private fun norm(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    private fun country(c: String) = COUNTRY_PT[c] ?: c

    private fun prettyName(full: String): String =
        full.trim().split(" ").filter { it.isNotEmpty() }
            .joinToString(" ") { w -> w.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() } }

    private fun array(json: String?): List<JSONObject> {
        if (json == null) return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { arr.getJSONObject(it) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun parseTime(s: String) = try { OffsetDateTime.parse(s).toInstant() } catch (e: Exception) { null }

    suspend fun answer(ctx: Context, spoken: String): GovAnswer? {
        val clean = norm(spoken)
        val words = clean.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 12 || !IS_F1.containsMatchIn(clean)) return null
        val wantsResult = WANTS_RESULT.containsMatchIn(clean)
        val wantsNext = WANTS_NEXT.containsMatchIn(clean) && !wantsResult
        if (!wantsResult && !wantsNext) return null
        return withTimeoutOrNull(14_000L) {
            try {
                if (wantsNext) nextRace(ctx) else lastRace(ctx)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    private suspend fun lastRace(ctx: Context): GovAnswer? {
        val now = java.time.Instant.now()
        val year = Year.now().value
        var race: JSONObject? = null
        for (y in listOf(year, year - 1)) {
            race = array(Api.get(ctx, "$BASE/sessions?year=$y&session_name=Race", Api.HORA))
                .filter { s -> parseTime(s.optString("date_end"))?.isBefore(now) == true }
                .maxByOrNull { parseTime(it.optString("date_end")) ?: java.time.Instant.EPOCH }
            if (race != null) break
        }
        val r = race ?: return null
        val key = r.optInt("session_key", 0)
        if (key == 0) return null
        val results = array(Api.get(ctx, "$BASE/session_result?session_key=$key&position%3C=3", Api.DIA))
            .sortedBy { it.optInt("position", 99) }
        if (results.isEmpty()) return null
        val drivers = array(Api.get(ctx, "$BASE/drivers?session_key=$key", Api.DIA))
            .associateBy { it.optInt("driver_number", -1) }

        fun nameOf(res: JSONObject) = drivers[res.optInt("driver_number", -1)]?.optString("full_name")
            ?.takeIf { it.isNotBlank() }?.let { prettyName(it) } ?: "piloto ${res.optInt("driver_number")}"
        fun teamOf(res: JSONObject) = drivers[res.optInt("driver_number", -1)]?.optString("team_name").orEmpty()

        val place = r.optString("location").ifBlank { country(r.optString("country_name")) }
        val winner = results.first()
        val speech = buildString {
            append("No Grande Prêmio de $place, o vencedor foi ${nameOf(winner)}")
            teamOf(winner).takeIf { it.isNotBlank() }?.let { append(", da $it") }
            append(".")
            if (results.size > 1) append(" Em segundo, ${nameOf(results[1])}")
            if (results.size > 2) append("; e em terceiro, ${nameOf(results[2])}")
            if (results.size > 1) append(".")
        }
        val summary = results.joinToString("  ·  ") { "${it.optInt("position")}º ${nameOf(it)}" }
        return GovAnswer(speech, "GP de $place", summary, "OpenF1")
    }

    private suspend fun nextRace(ctx: Context): GovAnswer? {
        val now = java.time.Instant.now()
        val year = Year.now().value
        val next = array(Api.get(ctx, "$BASE/meetings?year=$year", Api.HORA))
            .filter { m -> parseTime(m.optString("date_start"))?.isAfter(now) == true }
            .minByOrNull { parseTime(it.optString("date_start")) ?: java.time.Instant.MAX } ?: return null
        val start = parseTime(next.optString("date_start")) ?: return null
        val fmt = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", Locale("pt", "BR")).withZone(ZoneId.systemDefault())
        val place = next.optString("location").ifBlank { "" }
        val cnt = country(next.optString("country_name"))
        val where = if (place.isNotBlank() && !cnt.equals(place, ignoreCase = true)) "$cnt, em $place" else cnt
        val date = fmt.format(start)
        return GovAnswer(
            "O próximo Grande Prêmio é o de $where. O fim de semana começa em $date.",
            "Próximo GP: $cnt", "$where  ·  $date", "OpenF1"
        )
    }
}
