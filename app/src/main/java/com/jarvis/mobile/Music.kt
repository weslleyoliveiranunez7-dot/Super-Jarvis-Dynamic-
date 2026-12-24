package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/**
 * Músicas e álbuns pela API pública iTunes Search (Apple, grátis, sem chave).
 * Exemplos:
 *   "quem canta Evidências" · "de quem é a música Faroeste Caboclo"
 *   "músicas de Legião Urbana" · "fale sobre o álbum Abbey Road"
 * Se não achar com segurança (ou a internet cair), devolve null e o Gemini responde.
 */
object MusicService {
    private val WHO = Regex("""^(?:jarvis )?(?:quem (?:canta|cantou)|de quem (?:é|e)|quem (?:é|e) (?:o |a )?(?:cantor|cantora|artista|autor|autora) d[aeo]) (?:a )?(?:m[úu]sica |can[çc][ãa]o )?(.+)$""")
    private val SONGS_OF = Regex("""^(?:jarvis )?(?:quais (?:são|sao) )?(?:as )?(?:principais |melhores |mais famosas )?m[úu]sicas d[eao]s? (?:artista |cantor |cantora |banda )?(.+)$""")
    private val ALBUM = Regex("""^(?:jarvis )?(?:(?:me )?(?:fale|conte) sobre|informa[çc][õo]es (?:sobre|d[aeo]s?)|quando saiu) (?:o |um )?[áa]lbum (.+)$""")

    private enum class Kind { WHO, SONGS_OF, ALBUM }

    private val BLOCKED = setOf(
        "eu", "voce", "meu", "minha", "isso", "isto", "esse", "essa", "este", "esta", "ele", "ela",
        "jarvis", "aqui", "hoje", "agora", "nosso", "nossa", "momento"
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

    /** "Evidências - Single" -> "Evidências" */
    private fun cleanTitle(t: String) = t.replace(Regex("\\s+-\\s+(?:Single|EP)$", RegexOption.IGNORE_CASE), "").trim()

    suspend fun answer(ctx: Context, spoken: String): GovAnswer? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        val (kind, rest) = when {
            ALBUM.find(clean) != null -> Kind.ALBUM to ALBUM.find(clean)!!.groupValues[1]
            SONGS_OF.find(clean) != null -> Kind.SONGS_OF to SONGS_OF.find(clean)!!.groupValues[1]
            WHO.find(clean) != null -> Kind.WHO to WHO.find(clean)!!.groupValues[1]
            else -> return null
        }
        val name = rest.trim()
        val words = name.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 6 || words.any { norm(it) in BLOCKED }) return null
        return withTimeoutOrNull(10_000L) {
            try {
                when (kind) {
                    Kind.WHO -> song(ctx, name)
                    Kind.SONGS_OF -> songsOf(ctx, name)
                    Kind.ALBUM -> album(ctx, name)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    private suspend fun search(ctx: Context, params: String): List<JSONObject> {
        val json = Api.get(ctx, "https://itunes.apple.com/search?$params&country=BR", 7 * Api.DIA) ?: return emptyList()
        val arr = JSONObject(json).optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private suspend fun song(ctx: Context, title: String): GovAnswer? {
        val hit = search(ctx, "term=${enc(title)}&media=music&entity=song&limit=8")
            .firstOrNull { matches(it.optString("trackName"), title) } ?: return null
        val track = hit.optString("trackName")
        val artist = hit.optString("artistName")
        if (track.isBlank() || artist.isBlank()) return null
        val album = cleanTitle(hit.optString("collectionName"))
        val year = hit.optString("releaseDate").take(4).takeIf { it.length == 4 }
        val speech = buildString {
            append("$track é de $artist")
            if (album.isNotBlank()) append(", do álbum $album")
            if (year != null) append(", lançado em $year")
            append(".")
        }
        val summary = listOfNotNull(artist, album.takeIf { it.isNotBlank() }, year).joinToString("  ·  ")
        return GovAnswer(speech, track, summary, "iTunes")
    }

    private suspend fun songsOf(ctx: Context, artistAsked: String): GovAnswer? {
        val hits = search(ctx, "term=${enc(artistAsked)}&media=music&entity=song&attribute=artistTerm&limit=25")
            .filter { matches(it.optString("artistName"), artistAsked) }
        val artist = hits.firstOrNull()?.optString("artistName")?.takeIf { it.isNotBlank() } ?: return null
        val titles = LinkedHashMap<String, String>()
        for (h in hits) {
            if (!matches(h.optString("artistName"), artistAsked)) continue
            val t = h.optString("trackName")
            if (t.isNotBlank() && titles.size < 4) titles.putIfAbsent(norm(cleanTitle(t)), cleanTitle(t))
        }
        if (titles.isEmpty()) return null
        val list = titles.values.toList()
        return GovAnswer("Entre as músicas de $artist estão: ${joinPt(list)}.", "Músicas: $artist", list.joinToString("  ·  "), "iTunes")
    }

    private suspend fun album(ctx: Context, title: String): GovAnswer? {
        val hit = search(ctx, "term=${enc(title)}&media=music&entity=album&limit=8")
            .firstOrNull { matches(cleanTitle(it.optString("collectionName")), title) } ?: return null
        val name = cleanTitle(hit.optString("collectionName"))
        val artist = hit.optString("artistName")
        if (name.isBlank() || artist.isBlank()) return null
        val year = hit.optString("releaseDate").take(4).takeIf { it.length == 4 }
        val tracks = hit.optInt("trackCount", 0)
        val speech = buildString {
            append("$name é um álbum de $artist")
            if (year != null) append(", lançado em $year")
            append(".")
            if (tracks > 0) append(" Tem $tracks faixas.")
        }
        val summary = listOfNotNull(artist, year, if (tracks > 0) "$tracks faixas" else null).joinToString("  ·  ")
        return GovAnswer(speech, name, summary, "iTunes")
    }
}
