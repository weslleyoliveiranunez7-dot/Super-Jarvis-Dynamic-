package com.jarvis.mobile

import java.text.Normalizer
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Busca por semelhança no aparelho (Etapa 3), no espírito do "Cerebro" do Ultron:
 * TF-IDF + cosseno, sem internet e sem biblioteca. Acha a memória certa mesmo quando as palavras
 * não são idênticas (singular/plural, "projeto"/"projetos", acentos).
 */
object Semantic {
    private val STOP = setOf(
        "o", "a", "os", "as", "um", "uma", "de", "do", "da", "dos", "das", "em", "no", "na", "nos", "nas",
        "por", "para", "pra", "com", "sem", "e", "ou", "que", "se", "eu", "meu", "minha", "me", "te",
        "voce", "ele", "ela", "isso", "isto", "esse", "essa", "qual", "quais", "como", "quando", "onde",
        "foi", "ser", "tem", "ter", "tinha", "sobre", "ao", "aos", "jarvis", "sobre", "falar", "fala"
    )

    /** Palavras normalizadas, sem as comuns, cortadas em 5 letras (raiz simples: "projetos" = "projeto"). */
    fun tokens(text: String): List<String> =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .split(" ")
            .filter { it.length > 1 && it !in STOP }
            .map { if (it.length > 5) it.take(5) else it }

    /** Nota de 0 a 1 de cada texto de [docs] em relação à [query]. */
    fun rank(query: String, docs: List<String>): DoubleArray {
        val n = docs.size
        val scores = DoubleArray(n)
        val q = tokens(query)
        if (n == 0 || q.isEmpty()) return scores
        val docTokens = docs.map { tokens(it) }
        val df = HashMap<String, Int>()
        for (d in docTokens) for (t in d.toSet()) df[t] = (df[t] ?: 0) + 1
        fun idf(t: String) = ln((n + 1.0) / ((df[t] ?: 0) + 1.0)) + 1.0
        val qVec = HashMap<String, Double>()
        for (t in q) qVec[t] = (qVec[t] ?: 0.0) + idf(t)
        val qNorm = sqrt(qVec.values.sumOf { it * it })
        if (qNorm == 0.0) return scores
        for (i in 0 until n) {
            val tf = HashMap<String, Int>()
            for (t in docTokens[i]) tf[t] = (tf[t] ?: 0) + 1
            var dot = 0.0
            var dNorm = 0.0
            for ((t, c) in tf) {
                val w = (1.0 + ln(c.toDouble())) * idf(t)
                dNorm += w * w
                val qw = qVec[t]
                if (qw != null) dot += w * qw
            }
            if (dNorm > 0.0) scores[i] = dot / (sqrt(dNorm) * qNorm)
        }
        return scores
    }
}
