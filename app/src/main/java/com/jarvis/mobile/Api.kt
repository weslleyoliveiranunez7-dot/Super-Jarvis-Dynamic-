package com.jarvis.mobile

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Base de rede do Jarvis (Etapa 1).
 * - Timeout curto, para o app nunca travar esperando a internet.
 * - Cache no aparelho: se a resposta ainda é recente, nem vai à internet.
 * - Falha silenciosa: sem internet devolve o último cache (mesmo velho) ou null.
 * Todas as próximas integrações usam Api.get().
 */
object Api {
    private const val PREFS = "jarvis_api_cache"
    private const val TIMEOUT_MS = 6000
    private const val MAX_ENTRIES = 40 // o cache guarda no máximo 40 respostas; as mais antigas saem

    /** Mantém o cache pequeno (importante no A04): apaga as respostas mais antigas passando do limite. */
    private fun prune(prefs: SharedPreferences) {
        val times = prefs.all.filterKeys { it.endsWith("_t") }.mapValues { (it.value as? Long) ?: 0L }
        val extra = times.size - MAX_ENTRIES
        if (extra <= 0) return
        val edit = prefs.edit()
        for (entry in times.entries.sortedBy { it.value }.take(extra)) {
            val base = entry.key.removeSuffix("_t")
            edit.remove(base + "_t").remove(base + "_v")
        }
        edit.apply()
    }

    const val HORA = 60L * 60 * 1000
    const val DIA = 24 * HORA

    /** Frase para o Jarvis falar quando uma consulta online falhar e não houver cache. */
    const val SEM_CONEXAO = "Estou sem conexão no momento."

    /**
     * Devolve o texto da resposta de [url], ou null se não conseguiu.
     * [maxAgeMs]: por quanto tempo o cache vale antes de consultar de novo.
     * [useCache]: se false, não lê nem grava cache (para respostas grandes que o chamador guarda do seu jeito).
     * [timeoutMs]: tempo máximo de espera da internet (padrão 6 s; consultas pesadas, como o Overpass, usam mais).
     * [allowStale]: se false, sem internet devolve null em vez de um cache velho (bom para preços).
     */
    suspend fun get(ctx: Context, url: String, maxAgeMs: Long, allowStale: Boolean = true, useCache: Boolean = true, timeoutMs: Int = TIMEOUT_MS): String? =
        withContext(Dispatchers.IO) {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val key = "u" + url.hashCode()
            val cached = if (useCache) prefs.getString(key + "_v", null) else null
            val savedAt = prefs.getLong(key + "_t", 0L)
            val fresh = cached != null && System.currentTimeMillis() - savedAt < maxAgeMs
            if (fresh) return@withContext cached

            var connection: HttpURLConnection? = null
            try {
                connection = URL(url).openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.setRequestProperty("User-Agent", "JarvisMobile/1.0")
                connection.setRequestProperty("Accept", "application/json")
                if (connection.responseCode !in 200..299) return@withContext if (allowStale) cached else null
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                if (body.isBlank()) return@withContext if (allowStale) cached else null
                if (useCache) prefs.edit().putString(key + "_v", body).putLong(key + "_t", System.currentTimeMillis()).apply()
                if (useCache) prune(prefs)
                body
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // sem internet, timeout etc.: usa o cache antigo, se existir
                if (allowStale) cached else null
            } finally {
                connection?.disconnect()
            }
        }
}
