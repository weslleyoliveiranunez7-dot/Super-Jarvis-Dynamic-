package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/** Resultado de uma investigação: partes (1 parte = 1 pop-up, com fotos quando achou) + de onde veio a informação. */
class Investigation(val parts: List<JarvisPart>, val sources: String)

/**
 * Modo investigue: "Jarvis, investigue buracos negros" -> resposta longa, em várias partes,
 * cada uma com seu pop-up (título + texto + foto quando existe).
 * Base: introdução da Wikipédia em português (grátis, sem chave) + Gemini organizando em partes.
 * Sem internet ou sem Gemini, ainda dá para montar uma investigação simples só com a Wikipédia.
 */
object InvestigateService {
    private class WikiInfo(val title: String, val extract: String, val thumb: String?)

    private fun norm(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    /**
     * Frase de investigar? Devolve o assunto ("Jarvis, investigue os buracos negros" -> "buracos negros"),
     * "" se disse só "investigue" (aí o Jarvis pergunta o quê), ou null se não for o comando.
     * "investigue" precisa estar no começo da frase (no máximo 2 palavras antes, como "Jarvis" ou "modo").
     */
    fun parse(spoken: String): String? {
        val tokens = spoken.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val idx = tokens.indexOfFirst { norm(it).startsWith("investig") }
        if (idx < 0 || idx > 3) return null
        // antes de "investigue" só vale "Jarvis" e palavrinhas de pedido ("modo", "por favor", "pode"...):
        // assim "como investigar um crime" não dispara o modo
        val allowed = setOf("modo", "por", "favor", "pode", "poderia", "pra", "mim", "para", "quero", "que", "voce", "vc", "entao", "ok", "agora")
        if (tokens.take(idx).any { t -> val n = norm(t); !n.startsWith("jarv") && n !in allowed && n !in setOf("javis", "garvis", "charvis", "jarbis", "jarbas", "djarvis") }) return null
        var topic = tokens.drop(idx + 1).joinToString(" ")
            .replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        // tira palavrinhas de ligação do começo ("sobre", "a respeito de", "o", "a"...)
        val lead = Regex("^(?:(?:para|pra) mim\\s+|por favor\\s+)?(?:sobre|a respeito d[aeo]s?|acerca d[aeo]s?|o|a|os|as|um|uma)\\s+", RegexOption.IGNORE_CASE)
        repeat(2) { topic = topic.replace(lead, "").trim() }
        if (topic.split(" ").size > 12) topic = topic.split(" ").take(12).joinToString(" ")
        return topic
    }

    /** O título da Wikipédia só vale se tiver as palavras do assunto (aceita plural: "buracos" casa com "buraco"). */
    private fun titleMatches(title: String, topic: String): Boolean {
        val key = norm(topic).split(" ").filter { it.length >= 3 }
        val nt = norm(title)
        if (key.isEmpty()) return nt == norm(topic)
        return key.all { w -> nt.contains(if (w.length > 5) w.take(maxOf(4, w.length - 2)) else w) }
    }

    /** Introdução da Wikipédia (vários parágrafos) + foto principal. null se não achar ou se for página de desambiguação. */
    private suspend fun wiki(ctx: Context, topic: String): WikiInfo? = withTimeoutOrNull(6000L) {
        try {
            val search = Api.get(ctx, "https://pt.wikipedia.org/w/rest.php/v1/search/title?q=${enc(topic)}&limit=4", 7 * Api.DIA)
                ?: return@withTimeoutOrNull null
            val pages = JSONObject(search).optJSONArray("pages") ?: return@withTimeoutOrNull null
            var title: String? = null
            for (i in 0 until pages.length()) {
                val t = pages.getJSONObject(i).optString("title")
                if (titleMatches(t, topic)) { title = t; break }
            }
            if (title == null) return@withTimeoutOrNull null

            val url = "https://pt.wikipedia.org/w/api.php?action=query&prop=extracts%7Cpageimages&exintro=1&explaintext=1" +
                "&piprop=thumbnail&pithumbsize=500&redirects=1&format=json&titles=${enc(title)}"
            val body = Api.get(ctx, url, 7 * Api.DIA) ?: return@withTimeoutOrNull null
            val pagesObj = JSONObject(body).optJSONObject("query")?.optJSONObject("pages") ?: return@withTimeoutOrNull null
            val first = pagesObj.keys().asSequence().firstOrNull() ?: return@withTimeoutOrNull null
            val page = pagesObj.optJSONObject(first) ?: return@withTimeoutOrNull null
            val extract = page.optString("extract")
                .replace(Regex("\\s*\\([^)]*\\)"), "") // tira datas e pronúncias entre parênteses
                .replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{2,}"), "\n").trim()
            if (extract.length < 80 || extract.contains("pode referir-se", ignoreCase = true)) return@withTimeoutOrNull null
            val thumb = page.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.startsWith("http") }
            WikiInfo(page.optString("title").ifBlank { title }, extract.take(2800), thumb)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Foto de um termo (artigo da Wikipédia com esse nome). null se não achar. */
    private suspend fun thumbFor(ctx: Context, term: String): String? = withTimeoutOrNull(4000L) {
        try {
            val search = Api.get(ctx, "https://pt.wikipedia.org/w/rest.php/v1/search/title?q=${enc(term)}&limit=2", 7 * Api.DIA)
                ?: return@withTimeoutOrNull null
            val pages = JSONObject(search).optJSONArray("pages") ?: return@withTimeoutOrNull null
            val hit = (0 until pages.length()).map { pages.getJSONObject(it) }
                .firstOrNull { titleMatches(it.optString("title"), term) } ?: return@withTimeoutOrNull null
            val title = hit.optString("title")
            val summary = Api.get(ctx, "https://pt.wikipedia.org/api/rest_v1/page/summary/${enc(title)}", 7 * Api.DIA)
                ?: return@withTimeoutOrNull null
            JSONObject(summary).optJSONObject("thumbnail")?.optString("source")?.takeIf { it.startsWith("http") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Plano B sem Gemini: quebra a introdução da Wikipédia em até 4 partes. */
    private fun fromWikiOnly(w: WikiInfo): List<JarvisPart> {
        val sentences = w.extract.replace("\n", " ").split(Regex("(?<=[.!?])\\s+(?=[A-ZÁÉÍÓÚÂÊÔÃÕÇ])")).filter { it.length > 20 }
        if (sentences.isEmpty()) return emptyList()
        val titles = listOf(w.title, "Em detalhe", "Mais um ponto", "Para completar")
        return sentences.chunked(2).take(4).mapIndexed { i, group ->
            val text = group.joinToString(" ").take(380)
            val words = text.split(" ")
            JarvisPart(
                speech = if (i == 0) "Segundo a Wikipédia, $text" else text,
                title = titles[i],
                summary = if (words.size <= 26) text else words.take(26).joinToString(" ") + "…",
                images = if (i == 0) listOfNotNull(w.thumb) else emptyList()
            )
        }
    }

    /** Faz a investigação toda. null = não consegui nada (o chamador fala o erro). */
    suspend fun run(ctx: Context, topic: String, history: List<Pair<String, String>>, memories: String): Investigation? =
        withTimeoutOrNull(50_000L) {
            val info = wiki(ctx, topic)
            val answer = try {
                GeminiService.ask(
                    history, "Investigue: $topic", memories,
                    systemOverride = Personality.investigatePrompt(memories, topic, info?.extract.orEmpty()),
                    deep = true
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }

            // JSON cortado no meio vira uma parte começando com "{": não serve, cai no plano B da Wikipédia
            val usable = answer?.parts?.takeIf { it.isNotEmpty() && !(it.size == 1 && it[0].speech.trimStart().startsWith("{")) }
            val parts = usable ?: info?.let { fromWikiOnly(it) }.orEmpty()
            if (parts.isEmpty()) return@withTimeoutOrNull null

            // fotos: a principal vem da Wikipédia; as outras, só das partes que o Gemini marcou com "busca" (até 3)
            val withImages = coroutineScope {
                val extra = parts.mapIndexed { i, p ->
                    if (i == 0 || p.images.isNotEmpty() || p.search.isBlank()) null
                    else async { thumbFor(ctx, p.search) }
                }
                val limited = extra.withIndex().filter { it.value != null }.take(3).map { it.index }.toSet()
                parts.mapIndexed { i, p ->
                    when {
                        p.images.isNotEmpty() -> p
                        i == 0 -> {
                            val photo = info?.thumb ?: PicsumService.url(topic)
                            JarvisPart(p.speech, p.title, p.summary, p.fromMemory, listOf(photo), p.search)
                        }
                        i in limited -> {
                            val photo = extra[i]?.await()
                            if (photo != null) JarvisPart(p.speech, p.title, p.summary, p.fromMemory, listOf(photo), p.search) else p
                        }
                        else -> { extra[i]?.cancel(); p }
                    }
                }
            }
            val sources = when {
                info != null && usable != null -> "Wikipédia + análise do Gemini"
                info != null -> "Wikipédia"
                else -> "Análise do Gemini"
            }
            Investigation(withImages, sources)
        }
}
