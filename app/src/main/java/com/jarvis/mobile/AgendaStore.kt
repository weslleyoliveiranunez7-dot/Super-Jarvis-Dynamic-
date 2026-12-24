package com.jarvis.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

/** Um compromisso da agenda. [time] é "HH:mm" ou vazio (compromisso sem hora). */
class AgendaItem(val id: Long, val title: String, val date: LocalDate, val time: String) {
    /** Texto curto para pop-up, ex.: "Dentista — 20/10 às 15:00". */
    fun label(): String {
        val day = date.dayOfMonth.toString().padStart(2, '0')
        val month = date.monthValue.toString().padStart(2, '0')
        return if (time.isBlank()) "$title — $day/$month" else "$title — $day/$month às $time"
    }
}

/** Uma frase do resumo do dia: o que o Jarvis fala + o pop-up dessa frase. */
class BriefPart(val speech: String, val title: String, val summary: String)

/**
 * Agenda local do Jarvis, guardada só no aparelho (SharedPreferences).
 * Fica salva mesmo depois de fechar o app ou desligar o celular.
 */
object AgendaStore {
    private const val PREFS = "jarvis_agenda"
    private const val KEY = "items"
    private const val MAX_ITEMS = 300   // passou disso, o mais antigo sai
    private const val MAX_TITLE = 80    // tamanho máximo do título
    private val TIME_FORMAT = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

    @Synchronized
    private fun load(ctx: Context): MutableList<AgendaItem> {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return mutableListOf()
        val list = mutableListOf<AgendaItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("t")
                val date = runCatching { LocalDate.parse(o.optString("d")) }.getOrNull() ?: continue
                if (title.isBlank()) continue
                list.add(AgendaItem(o.optLong("i"), title, date, o.optString("h")))
            }
        } catch (_: Exception) {
        }
        return list
    }

    @Synchronized
    private fun save(ctx: Context, items: List<AgendaItem>) {
        val arr = JSONArray()
        items.forEach {
            arr.put(
                JSONObject()
                    .put("i", it.id)
                    .put("t", it.title)
                    .put("d", it.date.toString())
                    .put("h", it.time)
            )
        }
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    /** Todos os compromissos, em ordem de data e hora. */
    fun all(ctx: Context): List<AgendaItem> =
        load(ctx).sortedWith(compareBy({ it.date }, { it.time }))

    /**
     * Procura compromissos pelo nome (sem acento, maiúscula ou minúscula tanto faz).
     * Se [date] ("AAAA-MM-DD") vier preenchida, só olha aquele dia.
     */
    fun find(ctx: Context, query: String, date: String): List<AgendaItem> {
        val q = norm(query)
        if (q.length < 2) return emptyList()
        val day = runCatching { LocalDate.parse(date.trim()) }.getOrNull()
        return all(ctx).filter { item ->
            val t = norm(item.title)
            t.length >= 2 && (t.contains(q) || q.contains(t)) && (day == null || item.date == day)
        }
    }

    /** Apaga o compromisso de id [id]. Devolve true se apagou. */
    @Synchronized
    fun delete(ctx: Context, id: Long): Boolean {
        val items = load(ctx)
        val removed = items.removeAll { it.id == id }
        if (removed) save(ctx, items)
        return removed
    }

    /** "Às 14 horas e 30 minutos", "À 1 hora", "Ao meio-dia"... */
    private fun leadTime(time: String): String {
        val h = time.substringBefore(":").toIntOrNull() ?: return "Às $time"
        val m = time.substringAfter(":").toIntOrNull() ?: 0
        if (h == 0 && m == 0) return "À meia-noite"
        if (h == 12 && m == 0) return "Ao meio-dia"
        val hours = if (h == 1) "1 hora" else "$h horas"
        val minutes = if (m == 0) "" else " e $m ${if (m == 1) "minuto" else "minutos"}"
        return (if (h == 1) "À " else "Às ") + hours + minutes
    }

    /**
     * O resumo falado dos compromissos de hoje (até 5 citados; os com hora vêm primeiro).
     * Cada frase vira um pop-up que aparece quando o Jarvis chega nela.
     */
    fun todayBrief(ctx: Context, today: LocalDate, address: String): List<BriefPart> {
        val items = all(ctx).filter { it.date == today }.sortedBy { it.time.isBlank() }
        if (items.isEmpty()) {
            return listOf(BriefPart("Não há compromissos para hoje, $address.", "Agenda de hoje", "Nenhum compromisso"))
        }
        val n = items.size
        val parts = ArrayList<BriefPart>()
        parts.add(
            BriefPart(
                if (n == 1) "Hoje, $address, há 1 compromisso." else "Hoje, $address, há $n compromissos.",
                "Agenda de hoje",
                if (n == 1) "1 compromisso" else "$n compromissos"
            )
        )
        items.take(5).forEach { item ->
            val speech = if (item.time.isBlank()) "${item.title}, sem hora marcada." else "${leadTime(item.time)}, ${item.title}."
            parts.add(BriefPart(speech, item.title, if (item.time.isBlank()) "O dia todo" else item.time))
        }
        if (n > 5) parts.add(BriefPart("E mais ${n - 5}.", "Agenda de hoje", "+${n - 5} compromissos"))
        return parts
    }

    /** Cria um compromisso. [date] vem como "AAAA-MM-DD" e [time] como "HH:mm" (ou vazio). Devolve null se a data não fizer sentido. */
    @Synchronized
    fun add(ctx: Context, title: String, date: String, time: String): AgendaItem? {
        val cleanTitle = title.trim().take(MAX_TITLE)
        if (cleanTitle.isBlank()) return null
        val parsed = runCatching { LocalDate.parse(date.trim()) }.getOrNull() ?: return null
        val cleanTime = time.trim().let { if (TIME_FORMAT.matches(it)) it else "" }
        val items = load(ctx)
        val newId = maxOf(System.currentTimeMillis(), (items.maxOfOrNull { it.id } ?: 0L) + 1) // id nunca repete
        val item = AgendaItem(newId, cleanTitle, parsed, cleanTime)
        items.add(item)
        while (items.size > MAX_ITEMS) items.removeAt(0)
        save(ctx, items)
        return item
    }
}
