package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/**
 * Livros pela API pública Open Library (grátis, sem chave).
 * Exemplos:
 *   "quem escreveu Dom Casmurro" · "fale sobre o livro O Hobbit"
 *   "livros de Machado de Assis" · "livros escritos por Clarice Lispector"
 * Se não achar com segurança (ou a internet cair), devolve null e o Gemini responde.
 */
object BookService {
    private val WHO = Regex("""^(?:jarvis )?quem (?:escreveu|é o autor d[aeo]|e o autor d[aeo]) (?:o livro |a obra |o |a )?(.+)$""")
    private val INFO = Regex("""^(?:jarvis )?(?:(?:me )?(?:fale|conte) sobre|informa[çc][õo]es sobre|dados d[eo]) (?:o |um )livro (.+)$""")
    private val AUTHOR = Regex("""^(?:jarvis )?(?:quais (?:são|sao) )?(?:os )?livros (?:d[eao]s?|escritos por|do autor|da autora) (.+)$""")

    private val BLOCKED = setOf(
        "eu", "voce", "meu", "minha", "isso", "isto", "esse", "essa", "este", "esta", "ele", "ela",
        "jarvis", "aqui", "hoje", "agora", "nosso", "nossa"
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

    suspend fun answer(ctx: Context, spoken: String): GovAnswer? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        val titleRest = WHO.find(clean)?.groupValues?.get(1) ?: INFO.find(clean)?.groupValues?.get(1)
        val authorRest = if (titleRest == null) AUTHOR.find(clean)?.groupValues?.get(1) else null
        val subject = (titleRest ?: authorRest)?.trim() ?: return null
        val words = subject.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 6 || words.any { norm(it) in BLOCKED }) return null
        return withTimeoutOrNull(10_000L) {
            try {
                if (titleRest != null) bookInfo(ctx, subject) else authorBooks(ctx, subject)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    private suspend fun bookInfo(ctx: Context, title: String): GovAnswer? {
        val json = Api.get(
            ctx,
            "https://openlibrary.org/search.json?title=${enc(title)}&limit=5&fields=title,author_name,first_publish_year,number_of_pages_median",
            30 * Api.DIA
        ) ?: return null
        val docs = JSONObject(json).optJSONArray("docs") ?: return null
        for (i in 0 until docs.length()) {
            val d = docs.getJSONObject(i)
            val t = d.optString("title")
            if (t.isBlank() || !matches(t, title)) continue
            val authors = d.optJSONArray("author_name")?.let { a -> (0 until minOf(a.length(), 3)).map { a.getString(it) } } ?: emptyList()
            if (authors.isEmpty()) continue
            val year = d.optInt("first_publish_year", 0)
            val pages = d.optInt("number_of_pages_median", 0)
            val speech = buildString {
                append("$t foi escrito por ${joinPt(authors)}")
                if (year > 0) append(", publicado pela primeira vez em $year")
                append(".")
                if (pages > 0) append(" Tem cerca de $pages páginas.")
            }
            val summary = listOfNotNull(
                authors.first(), if (year > 0) year.toString() else null, if (pages > 0) "$pages págs." else null
            ).joinToString("  ·  ")
            return GovAnswer(speech, t, summary, "Open Library")
        }
        return null
    }

    private suspend fun authorBooks(ctx: Context, author: String): GovAnswer? {
        val json = Api.get(
            ctx,
            "https://openlibrary.org/search.json?author=${enc(author)}&sort=editions&limit=12&fields=title,author_name,first_publish_year",
            30 * Api.DIA
        ) ?: return null
        val docs = JSONObject(json).optJSONArray("docs") ?: return null
        var displayName: String? = null
        val titles = LinkedHashMap<String, String>() // título normalizado -> título original
        for (i in 0 until docs.length()) {
            val d = docs.getJSONObject(i)
            val names = d.optJSONArray("author_name")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: continue
            val hit = names.firstOrNull { matches(it, author) } ?: continue
            if (displayName == null) displayName = hit
            val t = d.optString("title")
            if (t.isNotBlank() && titles.size < 4) titles.putIfAbsent(norm(t), t)
        }
        val name = displayName ?: return null
        if (titles.isEmpty()) return null
        val list = titles.values.toList()
        return GovAnswer(
            "Entre os livros mais conhecidos de $name estão: ${joinPt(list)}.",
            "Livros: $name", list.joinToString("  ·  "), "Open Library"
        )
    }
}
