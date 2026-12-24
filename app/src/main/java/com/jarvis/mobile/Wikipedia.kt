package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/**
 * Perguntas de definição ("quem foi...", "o que é...", "fale sobre...") são respondidas pela
 * Wikipédia em português (grátis, sem chave), que é bem mais rápida que o Gemini.
 * Qualquer dúvida (assunto estranho, nada achado, internet fora) devolve null e o Gemini responde.
 */
object WikiService {
    private val PATTERN = Regex(
        "^(?:jarvis[, ]+)?(?:quem (?:foi|é|e|era)|o que (?:é|e|foi|são|sao|era|significa)|" +
            "(?:me )?(?:fale|conte) (?:sobre|a respeito d[aeo]s?)|(?:me )?explique o que (?:é|e|são|sao))\\s+(.+)$"
    )
    private val ARTICLE = Regex("^(?:o|a|os|as|um|uma|d[oa]s?)\\s+")

    // palavras que indicam pergunta pessoal ou dependente da conversa: essas ficam com o Gemini
    private val BLOCKED = setOf(
        "eu", "voce", "meu", "minha", "meus", "minhas", "seu", "sua", "seus", "suas", "ele", "ela",
        "eles", "elas", "isso", "isto", "aquilo", "esse", "essa", "este", "esta", "jarvis", "aqui",
        "hoje", "agora", "nosso", "nossa"
    )

    private fun norm(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    /** O assunto da pergunta ("quem foi Santos Dumont" -> "santos dumont"), ou null se não for definição simples. */
    fun subjectOf(spoken: String): String? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        val raw = PATTERN.find(clean)?.groupValues?.get(1)?.trim() ?: return null
        val subject = raw.replace(ARTICLE, "").trim()
        val words = subject.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 4) return null
        if (words.any { norm(it) in BLOCKED }) return null
        return subject
    }

    /** True se o assunto aparece na memória pessoal (aí quem responde é o Gemini, com a memória). */
    fun inMemory(memoryText: String, subject: String): Boolean {
        val s = norm(subject)
        return s.isNotEmpty() && norm(memoryText).contains(s)
    }

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    /** Busca na Wikipédia; devolve a fala curta + pop-up, ou null para o Gemini assumir. */
    suspend fun lookup(ctx: Context, subject: String): JarvisPart? = withTimeoutOrNull(6000L) {
        try {
            val searchJson = Api.get(
                ctx, "https://pt.wikipedia.org/w/rest.php/v1/search/title?q=${enc(subject)}&limit=3", 7 * Api.DIA
            ) ?: return@withTimeoutOrNull null
            val pages = JSONObject(searchJson).optJSONArray("pages") ?: return@withTimeoutOrNull null

            // só aceita um resultado cujo título contém as palavras do assunto (evita resposta errada)
            val key = norm(subject).split(" ").filter { it.length >= 3 }
            var title: String? = null
            for (i in 0 until pages.length()) {
                val t = pages.getJSONObject(i).optString("title")
                val nt = norm(t)
                val ok = if (key.isEmpty()) nt == norm(subject) else key.all { nt.contains(it) }
                if (ok) { title = t; break }
            }
            if (title == null) return@withTimeoutOrNull null

            val summaryJson = Api.get(
                ctx, "https://pt.wikipedia.org/api/rest_v1/page/summary/${enc(title)}", 7 * Api.DIA
            ) ?: return@withTimeoutOrNull null
            val o = JSONObject(summaryJson)
            if (o.optString("type") != "standard") return@withTimeoutOrNull null // desambiguação etc.
            val extract = o.optString("extract")
                .replace(Regex("\\s*\\([^)]*\\)"), "") // tira datas e pronúncias entre parênteses
                .replace(Regex("\\s+"), " ").trim()
            if (extract.length < 30) return@withTimeoutOrNull null

            val sentences = extract.split(Regex("(?<=[.!?])\\s+(?=[A-ZÁÉÍÓÚÂÊÔÃÕÇ])"))
            var text = sentences.first()
            if (sentences.size > 1 && text.length + sentences[1].length < 300) text += " " + sentences[1]
            if (text.length > 320) text = text.take(320).trimEnd() + "…"

            val words = sentences.first().split(" ")
            val summary = if (words.size <= 18) sentences.first() else words.take(18).joinToString(" ") + "…"
            val shownTitle = o.optString("title").ifBlank { title }
            // foto do próprio artigo, se tiver; senão uma foto do Picsum
            val photo = o.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.startsWith("http") }
            JarvisPart("Segundo a Wikipédia, $text", shownTitle, summary, images = listOf(photo ?: PicsumService.url(shownTitle)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
}
