package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Tradução pela API pública MyMemory (grátis, sem chave; limite diário de uso anônimo).
 * Exemplos:
 *   "como se diz obrigado em inglês" · "como se fala bom dia em francês"
 *   "traduz onde fica o banheiro para espanhol" · "traduza hello para português"
 * Qualquer falha devolve null e o Gemini responde no lugar.
 */
object TranslateService {
    private const val LANGS = "ingl[eê]s|espanhol|franc[eê]s|italiano|alem[aã]o|japon[eê]s|portugu[eê]s"

    private val HOW = Regex("""^(?:jarvis )?como (?:se )?(?:diz|fala|escreve) (.+?) (?:em|no|na) (?:o |a )?($LANGS)$""")
    private val TRADUZ = Regex("""^(?:jarvis )?traduz(?:ir|a)? (.+?) (?:para|pro|pra) (?:o |a )?($LANGS)$""")

    private fun code(lang: String): String = when {
        lang.startsWith("ingl") -> "en"
        lang.startsWith("espanhol") -> "es"
        lang.startsWith("franc") -> "fr"
        lang.startsWith("italiano") -> "it"
        lang.startsWith("alem") -> "de"
        lang.startsWith("japon") -> "ja"
        else -> "pt"
    }

    private fun label(code: String): String = when (code) {
        "en" -> "em inglês"; "es" -> "em espanhol"; "fr" -> "em francês"; "it" -> "em italiano"
        "de" -> "em alemão"; "ja" -> "em japonês"; else -> "em português"
    }

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    private fun cleanEntities(s: String): String = s
        .replace("&#39;", "'").replace("&quot;", "\"").replace("&amp;", "&")
        .replace("&lt;", "<").replace("&gt;", ">").trim()

    suspend fun answer(ctx: Context, spoken: String): GovAnswer? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        val m = HOW.find(clean) ?: TRADUZ.find(clean) ?: return null
        val text = m.groupValues[1].trim()
        if (text.isEmpty() || text.length > 200) return null
        val target = code(m.groupValues[2])
        val source = if (target == "pt") "en" else "pt"
        return withTimeoutOrNull(9000L) {
            try {
                val json = Api.get(
                    ctx, "https://api.mymemory.translated.net/get?q=${enc(text)}&langpair=$source%7C$target", 30 * Api.DIA
                ) ?: return@withTimeoutOrNull null
                val root = JSONObject(json)
                if (root.optInt("responseStatus", 200) != 200) return@withTimeoutOrNull null
                val translated = cleanEntities(root.getJSONObject("responseData").optString("translatedText"))
                if (translated.isBlank() || translated.contains("MYMEMORY WARNING", ignoreCase = true)) return@withTimeoutOrNull null
                GovAnswer(
                    "${label(target).replaceFirstChar { it.uppercase() }}: $translated.",
                    "Tradução", "$text  →  $translated", "MyMemory"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
}
