package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Principais histórias do Hacker News (API pública do Firebase, grátis, sem chave).
 * Exemplos: "notícias do Hacker News" · "o que está em alta no Hacker News" · "top do Hacker News"
 * Os títulos vêm em inglês. Qualquer falha devolve null e o Gemini responde.
 */
object HackerNewsService {
    private val TRIGGER = Regex("""hacker ?news""")
    private const val COUNT = 3

    suspend fun answer(ctx: Context, spoken: String): GovAnswer? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        if (!TRIGGER.containsMatchIn(clean)) return null
        if (clean.split(" ").size > 10) return null
        return withTimeoutOrNull(12_000L) {
            try {
                val idsJson = Api.get(ctx, "https://hacker-news.firebaseio.com/v0/topstories.json", 30 * 60 * 1000L)
                    ?: return@withTimeoutOrNull null
                val ids: JSONArray = JSONArray(idsJson)
                val titles = ArrayList<String>()
                val scores = ArrayList<Int>()
                var i = 0
                while (titles.size < COUNT && i < minOf(ids.length(), 8)) {
                    val id = ids.optLong(i++)
                    val itemJson = Api.get(ctx, "https://hacker-news.firebaseio.com/v0/item/$id.json", Api.HORA) ?: continue
                    val o = JSONObject(itemJson)
                    val t = o.optString("title")
                    if (t.isBlank() || o.optBoolean("dead") || o.optBoolean("deleted")) continue
                    titles.add(t)
                    scores.add(o.optInt("score", 0))
                }
                if (titles.isEmpty()) return@withTimeoutOrNull null
                val speech = "As principais histórias do Hacker News agora são: " +
                    titles.joinToString("; ") + ". Os títulos estão em inglês."
                val summary = titles.indices.joinToString("  ·  ") { "${titles[it].take(60)} (${scores[it]})" }
                GovAnswer(speech, "Hacker News", summary, "Hacker News")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
}
