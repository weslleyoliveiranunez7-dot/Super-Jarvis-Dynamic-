package com.jarvis.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Uma memória guardada no celular: projeto, ideia, lembrete... */
class JarvisMemory(val title: String, val content: String, val savedAt: Long)

/**
 * Memória permanente do Jarvis, guardada só no aparelho (SharedPreferences).
 * Fica salva mesmo depois de fechar o app ou desligar o celular.
 */
object MemoryStore {
    private const val PREFS = "jarvis_memory"
    private const val KEY = "items"
    private const val MAX_ITEMS = 60          // passou disso, a mais antiga sai
    private const val MAX_CONTENT = 800       // tamanho máximo de cada memória
    private const val MAX_PROMPT_CHARS = 7000 // quanto da memória vai junto em cada pergunta

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    @Synchronized
    private fun load(ctx: Context): MutableList<JarvisMemory> {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return mutableListOf()
        val list = mutableListOf<JarvisMemory>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("t")
                if (title.isBlank()) continue
                list.add(JarvisMemory(title, o.optString("c"), o.optLong("d")))
            }
        } catch (_: Exception) {
        }
        return list
    }

    @Synchronized
    private fun persist(ctx: Context, list: List<JarvisMemory>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("t", it.title).put("c", it.content).put("d", it.savedAt))
        }
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    /** Salva. Se já existe memória com o mesmo título, atualiza o conteúdo. */
    @Synchronized
    fun save(ctx: Context, title: String, content: String): Boolean {
        val t = title.trim().take(60)
        val c = content.trim().take(MAX_CONTENT)
        if (t.isBlank() || c.isBlank()) return false
        val list = load(ctx)
        list.removeAll { norm(it.title) == norm(t) }
        list.add(JarvisMemory(t, c, System.currentTimeMillis()))
        while (list.size > MAX_ITEMS) list.removeAt(0)
        persist(ctx, list)
        return true
    }

    /** Apaga pelo título (igual, ou parecido se só houver uma candidata). */
    @Synchronized
    fun delete(ctx: Context, title: String): Boolean {
        val key = norm(title)
        if (key.isEmpty()) return false
        val list = load(ctx)
        val exact = list.firstOrNull { norm(it.title) == key }
        val target = exact ?: list.filter { norm(it.title).contains(key) || key.contains(norm(it.title)) }
            .singleOrNull() ?: return false
        list.remove(target)
        persist(ctx, list)
        return true
    }

    /**
     * Memórias para o Gemini, ordenadas por relevância com a pergunta (busca semântica no aparelho).
     * Com poucas memórias, ou sem pergunta, mantém a ordem antiga (mais novas primeiro).
     */
    @Synchronized
    fun asPrompt(ctx: Context, query: String): String {
        val list = load(ctx)
        if (list.isEmpty()) return "(nenhuma memória salva ainda)"
        if (query.isBlank() || list.size < 4) return asPrompt(ctx)
        val scores = Semantic.rank(query, list.map { it.title + " " + it.title + " " + it.content })
        val order = list.indices.sortedWith(
            compareByDescending<Int> { scores[it] }.thenByDescending { list[it].savedAt }
        )
        val fmt = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR"))
        val sb = StringBuilder()
        for (i in order) {
            val m = list[i]
            val line = "- [${m.title}] (salvo em ${fmt.format(Date(m.savedAt))}): ${m.content}\n"
            if (sb.length + line.length > MAX_PROMPT_CHARS) break
            sb.append(line)
        }
        return sb.toString().trimEnd()
    }

    /** Texto das memórias para entregar ao Gemini (mais novas primeiro). */
    @Synchronized
    fun asPrompt(ctx: Context): String {
        val list = load(ctx)
        if (list.isEmpty()) return "(nenhuma memória salva ainda)"
        val fmt = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR"))
        val sb = StringBuilder()
        for (m in list.asReversed()) {
            val line = "- [${m.title}] (salvo em ${fmt.format(Date(m.savedAt))}): ${m.content}\n"
            if (sb.length + line.length > MAX_PROMPT_CHARS) break
            sb.append(line)
        }
        return sb.toString().trimEnd()
    }
}
