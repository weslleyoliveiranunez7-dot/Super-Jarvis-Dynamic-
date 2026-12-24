package com.jarvis.mobile

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Um protocolo: nome falado + lista de ações (frases que o Jarvis já entende, ou "@agenda amanha" etc.). */
class Protocol(val name: String, val actions: List<String>)

/**
 * Protocolos (etapa A3): rotinas por uma frase. Guardados só no celular.
 * Enquanto você nunca criar/apagar nenhum, valem os 4 padrões abaixo.
 */
object ProtocolStore {
    private const val PREFS = "jarvis_protocols"
    private const val KEY = "items"
    private const val MAX_PROTOCOLS = 20
    private const val MAX_ACTIONS = 12

    private val DEFAULTS = listOf(
        Protocol("dormir", listOf("modo dormir", "@agenda amanha")),
        Protocol("cinema", listOf("modo cinema")),
        Protocol("estudo", listOf("modo estudo")),
        Protocol("sair", listOf("modo normal", "@agenda hoje", "@bateria"))
    )

    fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9@]+"), " ")
            .trim()

    @Synchronized
    fun all(ctx: Context): List<Protocol> {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return DEFAULTS
        val out = mutableListOf<Protocol>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("n")
                val acts = o.optJSONArray("a")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }
                    ?: emptyList()
                if (name.isNotBlank()) out.add(Protocol(name, acts))
            }
        } catch (_: Exception) {
        }
        return out
    }

    @Synchronized
    private fun save(ctx: Context, list: List<Protocol>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().put("n", p.name).put("a", JSONArray(p.actions)))
        }
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    fun find(ctx: Context, name: String): Protocol? {
        val key = norm(name)
        if (key.isEmpty()) return null
        val list = all(ctx)
        return list.firstOrNull { norm(it.name) == key }
            ?: list.filter { norm(it.name).contains(key) || key.contains(norm(it.name)) }.singleOrNull()
    }

    /** Cria ou substitui (mesmo nome). */
    @Synchronized
    fun put(ctx: Context, name: String, actions: List<String>): Boolean {
        val n = norm(name).take(30)
        val acts = actions.map { it.trim() }.filter { it.isNotBlank() }.take(MAX_ACTIONS)
        if (n.isBlank() || acts.isEmpty()) return false
        val list = all(ctx).toMutableList()
        list.removeAll { norm(it.name) == n }
        list.add(Protocol(n, acts))
        while (list.size > MAX_PROTOCOLS) list.removeAt(0)
        save(ctx, list)
        return true
    }

    @Synchronized
    fun remove(ctx: Context, name: String): Protocol? {
        val p = find(ctx, name) ?: return null
        save(ctx, all(ctx).filter { it !== p && norm(it.name) != norm(p.name) })
        return p
    }
}

/** Texto falado da agenda de hoje ou de amanhã (lê o Google Agenda direto). */
object AgendaSpeech {
    fun day(ctx: Context, tomorrow: Boolean, addr: String): String {
        val label = if (tomorrow) "amanhã" else "hoje"
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED)
            return "Não tenho acesso à agenda para $label, $addr. Abra o Jarvis e libere a Agenda."
        val dayStart = Calendar.getInstance().apply {
            if (tomorrow) add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val y = dayStart.get(Calendar.YEAR); val mo = dayStart.get(Calendar.MONTH); val d = dayStart.get(Calendar.DAY_OF_MONTH)
        val dayEnd = (dayStart.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        val from = if (tomorrow) dayStart.timeInMillis else maxOf(System.currentTimeMillis(), dayStart.timeInMillis)
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(from.toString()).appendPath(dayEnd.timeInMillis.toString()).build()
        val proj = arrayOf(
            CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.SELF_ATTENDEE_STATUS
        )
        val items = mutableListOf<Pair<Long, String>>() // (ordem, frase)
        val hm = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
        try {
            ctx.contentResolver.query(uri, proj, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext() && items.size < 12) {
                    if (c.getInt(3) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    val title = c.getString(0).orEmpty().ifBlank { "compromisso sem título" }
                    val begin = c.getLong(1)
                    if (c.getInt(2) == 1) {
                        // dia inteiro vem em UTC: só vale se a data for a do dia pedido
                        val u = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = begin }
                        if (u.get(Calendar.YEAR) == y && u.get(Calendar.MONTH) == mo && u.get(Calendar.DAY_OF_MONTH) == d)
                            items.add(Long.MIN_VALUE to "o dia todo, $title")
                    } else {
                        items.add(begin to "às ${hm.format(Date(begin))}, $title")
                    }
                }
            }
        } catch (_: Exception) {
            return "Não consegui ler a agenda de $label, $addr."
        }
        if (items.isEmpty()) return "Sua agenda de $label está livre, $addr."
        val sorted = items.sortedBy { it.first }.map { it.second }
        val n = sorted.size
        val head = "${if (tomorrow) "Amanhã" else "Hoje"} você tem $n compromisso${if (n > 1) "s" else ""}, $addr: "
        return head + sorted.take(5).joinToString("; ") + (if (n > 5) "; e mais ${n - 5}." else ".")
    }
}
