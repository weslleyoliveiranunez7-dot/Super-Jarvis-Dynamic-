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
 * Dados de países pela API pública REST Countries (grátis, sem chave).
 * Exemplos:
 *   "capital da França" · "população do Japão" · "moeda de Portugal"
 *   "quais idiomas se fala na Suíça" · "fale sobre o país Argentina"
 * Se o país não for achado (ou a internet cair), devolve null e o Gemini responde.
 */
object CountryService {
    private val CAPITAL = Regex("""^(?:jarvis )?(?:qual (?:é|e) )?(?:a )?capital d[aeo]s? (.+)$""")
    private val POP1 = Regex("""^(?:jarvis )?(?:(?:qual|quanto) (?:é|e) )?(?:a )?popula[çc][ãa]o (?:d[aeo]s?|em|n[aeo]s?) (.+)$""")
    private val POP2 = Regex("""^(?:jarvis )?quantos habitantes (?:tem|há|ha|possui) (?:o |a |os |as )?(.+)$""")
    private val MOEDA = Regex("""^(?:jarvis )?(?:qual (?:é|e) )?(?:a )?moeda (?:d[aeo]s?|usada n[aeo]s?) (.+)$""")
    private val IDIOMA = Regex("""^(?:jarvis )?(?:qual|quais)(?: (?:é|e|são|sao))?(?: a| as)? (?:l[ií]nguas?|idiomas?)(?: falad[ao]s?)? (?:d[aeo]s?|em|n[aeo]s?) (.+)$""")
    private val INFO = Regex("""^(?:jarvis )?(?:(?:me )?(?:fale|conte) sobre|informa[çc][õo]es (?:sobre|d[aeo]s?)|dados d[aeo]s?) (?:o |a )?pa[ií]s (?:d[aeo]s? )?(.+)$""")
    private val ARTICLE = Regex("^(?:o|a|os|as)\\s+")

    private enum class Kind { CAPITAL, POP, MOEDA, IDIOMA, INFO }

    private val CURRENCIES = mapOf(
        "BRL" to "real", "USD" to "dólar americano", "EUR" to "euro", "GBP" to "libra esterlina",
        "JPY" to "iene", "CNY" to "yuan", "ARS" to "peso argentino", "CLP" to "peso chileno",
        "UYU" to "peso uruguaio", "MXN" to "peso mexicano", "COP" to "peso colombiano", "CHF" to "franco suíço",
        "CAD" to "dólar canadense", "AUD" to "dólar australiano", "INR" to "rupia indiana", "RUB" to "rublo",
        "KRW" to "won sul-coreano", "PYG" to "guarani", "PEN" to "sol", "BOB" to "boliviano"
    )
    private val LANGUAGES = mapOf(
        "Portuguese" to "português", "Spanish" to "espanhol", "English" to "inglês", "French" to "francês",
        "German" to "alemão", "Italian" to "italiano", "Japanese" to "japonês", "Chinese" to "chinês",
        "Russian" to "russo", "Arabic" to "árabe", "Dutch" to "holandês", "Korean" to "coreano",
        "Hindi" to "híndi", "Guarani" to "guarani", "Swedish" to "sueco", "Greek" to "grego",
        "Turkish" to "turco", "Quechua" to "quíchua", "Aymara" to "aimará"
    )
    private val REGIONS = mapOf(
        "Africa" to "África", "Americas" to "Américas", "Asia" to "Ásia", "Europe" to "Europa",
        "Oceania" to "Oceania", "Antarctic" to "Antártida"
    )

    private fun norm(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    private fun number(n: Long) = String.format(Locale("pt", "BR"), "%,d", n)

    private fun joinPt(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString(", ") + " e " + items.last()
    }

    suspend fun answer(ctx: Context, spoken: String): GovAnswer? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        val (kind, rest) = when {
            CAPITAL.find(clean) != null -> Kind.CAPITAL to CAPITAL.find(clean)!!.groupValues[1]
            POP1.find(clean) != null -> Kind.POP to POP1.find(clean)!!.groupValues[1]
            POP2.find(clean) != null -> Kind.POP to POP2.find(clean)!!.groupValues[1]
            MOEDA.find(clean) != null -> Kind.MOEDA to MOEDA.find(clean)!!.groupValues[1]
            IDIOMA.find(clean) != null -> Kind.IDIOMA to IDIOMA.find(clean)!!.groupValues[1]
            INFO.find(clean) != null -> Kind.INFO to INFO.find(clean)!!.groupValues[1]
            else -> return null
        }
        val name = rest.replace(ARTICLE, "").trim()
        if (name.isEmpty() || name.split(" ").size > 4) return null
        return withTimeoutOrNull(10_000L) {
            try {
                val country = find(ctx, name) ?: return@withTimeoutOrNull null
                build(kind, country)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    private suspend fun find(ctx: Context, name: String): JSONObject? {
        val fields = "fields=name,translations,capital,population,region,subregion,languages,currencies"
        val wanted = norm(name)
        for (path in listOf("translation", "name")) {
            val json = Api.get(ctx, "https://restcountries.com/v3.1/$path/${enc(name)}?$fields", 30 * Api.DIA) ?: continue
            val arr = try { JSONArray(json) } catch (e: Exception) { continue }
            val list = (0 until arr.length()).map { arr.getJSONObject(it) }
            val exact = list.firstOrNull { c ->
                val por = c.optJSONObject("translations")?.optJSONObject("por")
                val names = listOfNotNull(
                    por?.optString("common"), por?.optString("official"),
                    c.optJSONObject("name")?.optString("common")
                )
                names.any { norm(it) == wanted }
            }
            if (exact != null) return exact
            if (list.size == 1) return list[0]
        }
        return null
    }

    private fun build(kind: Kind, c: JSONObject): GovAnswer {
        val por = c.optJSONObject("translations")?.optJSONObject("por")?.optString("common")
        val nome = por?.takeIf { it.isNotBlank() } ?: c.getJSONObject("name").getString("common")
        val capital = c.optJSONArray("capital")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        val pop = c.optLong("population", -1L)
        val currencies = c.optJSONObject("currencies")?.let { o ->
            o.keys().asSequence().map { k -> CURRENCIES[k] ?: o.getJSONObject(k).optString("name", k) }.toList()
        } ?: emptyList()
        val languages = c.optJSONObject("languages")?.let { o ->
            o.keys().asSequence().map { k -> o.getString(k).let { LANGUAGES[it] ?: it } }.toList()
        } ?: emptyList()
        val region = REGIONS[c.optString("region")] ?: c.optString("region")
        val addr = Personality.ADDRESS
        val tag = "REST Countries"

        return when (kind) {
            Kind.CAPITAL ->
                if (capital.isEmpty()) GovAnswer("Não encontrei a capital de $nome, $addr.", "Capital: $nome", "Sem dados", tag)
                else GovAnswer("A capital de $nome é ${joinPt(capital)}.", "Capital: $nome", joinPt(capital), tag)
            Kind.POP ->
                if (pop < 0) GovAnswer("Não encontrei a população de $nome, $addr.", "População: $nome", "Sem dados", tag)
                else GovAnswer("$nome tem aproximadamente ${number(pop)} habitantes.", "População: $nome", "${number(pop)} habitantes", tag)
            Kind.MOEDA ->
                if (currencies.isEmpty()) GovAnswer("Não encontrei a moeda de $nome, $addr.", "Moeda: $nome", "Sem dados", tag)
                else GovAnswer("A moeda de $nome é ${joinPt(currencies)}.", "Moeda: $nome", joinPt(currencies), tag)
            Kind.IDIOMA ->
                if (languages.isEmpty()) GovAnswer("Não encontrei os idiomas de $nome, $addr.", "Idiomas: $nome", "Sem dados", tag)
                else GovAnswer("Em $nome fala-se ${joinPt(languages)}.", "Idiomas: $nome", joinPt(languages), tag)
            Kind.INFO -> {
                val speech = buildString {
                    append("$nome fica em $region. ")
                    if (capital.isNotEmpty()) append("A capital é ${joinPt(capital)}. ")
                    if (pop >= 0) append("Tem cerca de ${number(pop)} habitantes. ")
                    if (languages.isNotEmpty()) append("Idiomas: ${joinPt(languages)}. ")
                    if (currencies.isNotEmpty()) append("Moeda: ${joinPt(currencies)}.")
                }.trim()
                val summary = listOfNotNull(
                    capital.firstOrNull(), if (pop >= 0) "${number(pop)} hab." else null, region.takeIf { it.isNotBlank() }
                ).joinToString("  ·  ")
                GovAnswer(speech, nome, summary, tag)
            }
        }
    }
}
