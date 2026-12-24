package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lugares próximos pela API pública Overpass (dados do OpenStreetMap, grátis, sem chave).
 * Sempre a partir de Caldas Brandão (PB), igual ao clima. Exemplos:
 *   "onde tem farmácia perto" · "hospital mais próximo" · "tem padaria perto de mim"
 * Só entram lugares com nome no mapa. Falhou ou não achou: devolve null e o Gemini responde.
 */
object PlacesService {
    private const val LAT = -7.1028
    private const val LON = -35.3259
    private const val RADIUS_M = 15000
    private const val CITY = "Caldas Brandão"

    private class Cat(val pattern: Regex, val filter: String, val plural: String)

    private val CATS = listOf(
        Cat(Regex("""\bfarmacias?\b"""), """["amenity"="pharmacy"]""", "farmácias"),
        Cat(Regex("""\bhospita(?:l|is)\b"""), """["amenity"="hospital"]""", "hospitais"),
        Cat(Regex("""\b(?:posto de saude|postos de saude|ubs|clinicas?)\b"""), """["amenity"~"clinic|doctors"]""", "postos de saúde e clínicas"),
        Cat(Regex("""\b(?:supermercados?|mercados?|mercadinhos?)\b"""), """["shop"~"supermarket|convenience"]""", "mercados"),
        Cat(Regex("""\b(?:posto de gasolina|postos de gasolina|posto de combustivel|postos de combustivel|postos?)\b"""), """["amenity"="fuel"]""", "postos de combustível"),
        Cat(Regex("""\bpadarias?\b"""), """["shop"="bakery"]""", "padarias"),
        Cat(Regex("""\bbancos?\b"""), """["amenity"="bank"]""", "bancos"),
        Cat(Regex("""\b(?:restaurantes?|lanchonetes?)\b"""), """["amenity"~"restaurant|fast_food"]""", "restaurantes e lanchonetes"),
        Cat(Regex("""\bescolas?\b"""), """["amenity"="school"]""", "escolas"),
        Cat(Regex("""\bigrejas?\b"""), """["amenity"="place_of_worship"]""", "igrejas")
    )

    private fun norm(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    private fun km(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(bLat - aLat)
        val dLon = Math.toRadians(bLon - aLon)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * asin(sqrt(h))
    }

    private fun distanceText(km: Double): String =
        if (km < 1.0) "${((km * 100).roundToInt() * 10)} metros"
        else String.format(Locale("pt", "BR"), "%.1f quilômetros", km)

    private fun distanceShort(km: Double): String =
        if (km < 1.0) "${((km * 100).roundToInt() * 10)} m"
        else String.format(Locale("pt", "BR"), "%.1f km", km)

    suspend fun answer(ctx: Context, spoken: String, onNeedLocation: () -> Unit = {}): GovAnswer? {
        val clean = norm(spoken)
        val words = clean.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 10) return null
        if (words.none { it.startsWith("perto") || it.startsWith("proxim") || it.startsWith("pertinh") }) return null
        val cat = CATS.firstOrNull { it.pattern.containsMatchIn(clean) } ?: return null
        return withTimeoutOrNull(18_000L) {
            try {
                val query = "[out:json][timeout:15];nwr${cat.filter}[\"name\"](around:$RADIUS_M,$LAT,$LON);out center 60;"
                val json = Api.get(
                    ctx, "https://overpass-api.de/api/interpreter?data=${enc(query)}",
                    7 * Api.DIA, timeoutMs = 16_000
                ) ?: return@withTimeoutOrNull null
                val elements = JSONObject(json).optJSONArray("elements") ?: return@withTimeoutOrNull null
                val found = ArrayList<Pair<String, Double>>()
                for (i in 0 until elements.length()) {
                    val e = elements.getJSONObject(i)
                    val name = e.optJSONObject("tags")?.optString("name").orEmpty()
                    if (name.isBlank()) continue
                    val center = e.optJSONObject("center")
                    val lat = e.optDouble("lat", center?.optDouble("lat", Double.NaN) ?: Double.NaN)
                    val lon = e.optDouble("lon", center?.optDouble("lon", Double.NaN) ?: Double.NaN)
                    if (lat.isNaN() || lon.isNaN()) continue
                    found.add(name to km(LAT, LON, lat, lon))
                }
                if (found.isEmpty()) return@withTimeoutOrNull null
                val top = found.sortedBy { it.second }.take(3)
                val speech = "Perto de $CITY, as ${cat.plural} mais próximas no mapa são: " +
                    top.joinToString("; ") { "${it.first}, a ${distanceText(it.second)}" } + "."
                val summary = top.joinToString("  ·  ") { "${it.first} ${distanceShort(it.second)}" }
                GovAnswer(speech, "Perto: ${cat.plural}", summary, "Overpass")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
}
