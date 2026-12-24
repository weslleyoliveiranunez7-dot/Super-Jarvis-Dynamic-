package com.jarvis.mobile

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.BatteryManager
import android.provider.CalendarContract
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Uma linha do widget: etiqueta pequena em cima (AGORA, HOJE 15:00, FAZER) e o texto embaixo. */
class WidgetLine(val tag: String, val text: String, val color: Int)

/**
 * Lista de tarefas do Jarvis (guardada só no celular). Aparece no widget.
 * Por voz: "anota tarefa comprar pão", "conclui tarefa comprar pão", "minhas tarefas".
 */
object TodoStore {
    private const val PREFS = "jarvis_todos"
    private const val KEY = "items"
    private const val MAX = 30

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    @Synchronized
    fun all(ctx: Context): List<String> {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        val out = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i)?.optString("t").orEmpty()
                if (t.isNotBlank()) out.add(t)
            }
        } catch (_: Exception) {
        }
        return out
    }

    @Synchronized
    private fun save(ctx: Context, list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("t", it)) }
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    @Synchronized
    fun add(ctx: Context, text: String): Boolean {
        val t = text.trim().trimEnd('.', '!', '?').take(90)
        if (t.isBlank()) return false
        val list = all(ctx).toMutableList()
        if (list.none { norm(it) == norm(t) }) list.add(t)
        while (list.size > MAX) list.removeAt(0)
        save(ctx, list)
        JarvisWidgetProvider.refresh(ctx)
        return true
    }

    /** Remove pelo texto (igual, ou parecido se só houver uma candidata). Devolve a tarefa removida. */
    @Synchronized
    fun remove(ctx: Context, text: String): String? {
        val key = norm(text)
        if (key.isEmpty()) return null
        val list = all(ctx).toMutableList()
        val target = list.firstOrNull { norm(it) == key }
            ?: list.filter { norm(it).contains(key) || key.contains(norm(it)) }.singleOrNull()
            ?: return null
        list.remove(target)
        save(ctx, list)
        JarvisWidgetProvider.refresh(ctx)
        return target
    }
}

/**
 * Widget de tela inicial (aparece em Widgets > Jarvis Mobile): bolinha animada à esquerda e 3 linhas
 * (agenda e tarefas) à direita.
 */
open class JarvisWidgetProvider : AppWidgetProvider() {

    /** Layout deste widget; o "Jarvis + Casa do robô" troca só isto (os ids das 3 linhas são os mesmos). */
    protected open val layout: Int = R.layout.jarvis_widget

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, build(context, layout))
        scheduleNext(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, id: Int, newOptions: android.os.Bundle
    ) {
        manager.updateAppWidget(id, build(context, layout))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) updateAll(context)
    }

    override fun onDisabled(context: Context) {
        // só para o alarme quando NENHUM dos widgets de texto está mais na tela inicial
        if (!anyPlaced(context)) {
            try {
                (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(refreshIntent(context))
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.jarvis.mobile.WIDGET_REFRESH"
        private const val EVERY_MS = 15 * 60 * 1000L

        /** Os dois widgets com texto: o normal e o que vem junto com a casa do robô. */
        private val TIPOS = listOf(
            JarvisWidgetProvider::class.java to R.layout.jarvis_widget,
            JarvisCasaWidgetProvider::class.java to R.layout.jarvis_widget_casa
        )

        private fun anyPlaced(ctx: Context): Boolean {
            val mgr = AppWidgetManager.getInstance(ctx)
            return TIPOS.any { (cls, _) -> mgr.getAppWidgetIds(ComponentName(ctx, cls)).isNotEmpty() }
        }

        /** Atualiza todos os widgets de texto que estiverem na tela inicial (e agenda a próxima rodada). */
        private fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            var any = false
            for ((cls, lay) in TIPOS) {
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, cls))
                if (ids.isEmpty()) continue
                any = true
                mgr.updateAppWidget(ids, build(ctx, lay))
            }
            if (any) scheduleNext(ctx)
        }

        private fun refreshIntent(ctx: Context): PendingIntent {
            val i = Intent(ctx, JarvisWidgetProvider::class.java).setAction(ACTION_REFRESH)
            return PendingIntent.getBroadcast(ctx, 1, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        /** Próxima atualização em ~15 min (alarme aproximado: não pede permissão e gasta pouco). */
        private fun scheduleNext(ctx: Context) {
            try {
                val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                am.setAndAllowWhileIdle(
                    AlarmManager.RTC, System.currentTimeMillis() + EVERY_MS, refreshIntent(ctx)
                )
            } catch (_: Exception) {
            }
        }

        /** Pede para o widget se atualizar agora (usado quando uma tarefa muda). */
        fun refresh(ctx: Context) {
            try {
                ctx.sendBroadcast(Intent(ctx, JarvisWidgetProvider::class.java).setAction(ACTION_REFRESH))
            } catch (_: Exception) {
            }
        }

        private val CYAN = Color.parseColor("#22D3EE")
        private val AMBER = Color.parseColor("#FBBF24")
        private val MINT = Color.parseColor("#6EE7B7")

        private fun build(ctx: Context, layout: Int): RemoteViews {
            val rv = RemoteViews(ctx.packageName, layout)
            val lines = try { lines(ctx) } catch (_: Exception) {
                listOf(WidgetLine("JARVIS", "Toque na bolinha para atualizar", CYAN))
            }
            val tags = intArrayOf(R.id.w_tag1, R.id.w_tag2, R.id.w_tag3)
            val txts = intArrayOf(R.id.w_txt1, R.id.w_txt2, R.id.w_txt3)
            for (i in 0..2) {
                val l = lines.getOrNull(i)
                rv.setTextViewText(tags[i], l?.tag ?: "")
                rv.setTextColor(tags[i], l?.color ?: CYAN)
                rv.setTextViewText(txts[i], l?.text ?: "")
            }
            // toque no widget abre o Jarvis; toque na bolinha atualiza na hora
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            rv.setOnClickPendingIntent(R.id.w_root, open)
            rv.setOnClickPendingIntent(R.id.w_orb, refreshIntent(ctx))
            return rv
        }

        // ---------- conteúdo das 3 linhas ----------

        private class Ev(val title: String, val begin: Long, val end: Long, val allDay: Boolean)

        private fun lines(ctx: Context): List<WidgetLine> {
            val hasCal = ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
            val events = if (hasCal) upcoming(ctx) else emptyList()
            val todos = TodoStore.all(ctx)
            val out = mutableListOf<WidgetLine>()

            val evLines = events.map { e ->
                val (tag, urgent) = whenLabel(e)
                WidgetLine(tag, e.title, if (urgent) AMBER else CYAN)
            }
            val todoLines = todos.map { WidgetLine("FAZER", it, MINT) }

            // 2 compromissos + 1 tarefa; o que faltar de um lado é completado pelo outro
            val evFirst = evLines.take(2)
            val todoFirst = todoLines.take(3 - evFirst.size)
            out.addAll(evFirst)
            out.addAll(todoFirst)
            if (out.size < 3) out.addAll(evLines.drop(evFirst.size).take(3 - out.size))

            if (!hasCal && events.isEmpty() && out.size < 3)
                out.add(WidgetLine("AGENDA", "Abra o Jarvis e libere a Agenda", CYAN))
            if (hasCal && evLines.isEmpty() && out.size < 3)
                out.add(WidgetLine("AGENDA", "Nada marcado nos próximos dias", CYAN))
            if (todoLines.isEmpty() && out.size < 3)
                out.add(WidgetLine("FAZER", "Diga: Jarvis, anota tarefa …", MINT))
            if (out.size < 3) {
                val bat = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                val pct = bat.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                out.add(WidgetLine("BATERIA", "$pct%", if (pct in 1..19) AMBER else CYAN))
            }
            return out.take(3)
        }

        private fun upcoming(ctx: Context): List<Ev> {
            val now = System.currentTimeMillis()
            val to = now + 7L * 24 * 3600 * 1000
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath(now.toString()).appendPath(to.toString()).build()
            val proj = arrayOf(
                CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.SELF_ATTENDEE_STATUS
            )
            val list = mutableListOf<Ev>()
            ctx.contentResolver.query(uri, proj, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext() && list.size < 8) {
                    if (c.getInt(4) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue // recusado
                    val title = c.getString(0).orEmpty().ifBlank { "(sem título)" }
                    list.add(Ev(title, c.getLong(1), c.getLong(2), c.getInt(3) == 1))
                }
            }
            return list
        }

        /** Etiqueta de quando acontece + se é urgente (agora ou em menos de 30 min). */
        private fun whenLabel(e: Ev): Pair<String, Boolean> {
            val now = System.currentTimeMillis()
            val pt = Locale("pt", "BR")
            if (e.allDay) {
                // evento de dia inteiro vem em UTC: pega só a data e compara com hoje (horário local)
                val u = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = e.begin }
                val d = Calendar.getInstance().apply {
                    set(u.get(Calendar.YEAR), u.get(Calendar.MONTH), u.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
                }
                val today = Calendar.getInstance()
                val diff = daysBetween(today, d)
                return when {
                    diff <= 0 -> "HOJE · DIA TODO" to false
                    diff == 1 -> "AMANHÃ · DIA TODO" to false
                    else -> (SimpleDateFormat("EEE dd/MM", pt).format(d.time).uppercase(pt) + " · DIA TODO") to false
                }
            }
            if (e.begin <= now) return "AGORA" to true
            val mins = ((e.begin - now) / 60000).toInt()
            if (mins < 60) return "EM $mins MIN" to (mins <= 30)
            val begin = Calendar.getInstance().apply { timeInMillis = e.begin }
            val hm = SimpleDateFormat("HH:mm", pt).format(Date(e.begin))
            return when (daysBetween(Calendar.getInstance(), begin)) {
                0 -> "HOJE $hm"
                1 -> "AMANHÃ $hm"
                else -> SimpleDateFormat("EEE dd/MM", pt).format(Date(e.begin)).uppercase(pt) + " $hm"
            } to false
        }

        private fun daysBetween(a: Calendar, b: Calendar): Int {
            fun day(c: Calendar) = Calendar.getInstance().apply {
                set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH), 12, 0, 0)
            }.timeInMillis / 86_400_000L
            return (day(b) - day(a)).toInt()
        }
    }
}

/** Widget "Jarvis + Casa do robô": as 3 linhas com a bolinha em cima e o quarto do robô animado embaixo. */
class JarvisCasaWidgetProvider : JarvisWidgetProvider() {
    override val layout: Int = R.layout.jarvis_widget_casa
}

/**
 * Widget "Casa do robô" sozinho. A tela inicial não roda WebView nem 3D, então o quarto é um desenho
 * em 13 quadros (res/drawable/jarvis_casa_00..12.xml) que o próprio launcher troca (ViewFlipper):
 * o Jarvis não gasta bateria. Tocar nele abre o Jarvis.
 */
class RoboCasaHomeWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val rv = RemoteViews(context.packageName, R.layout.jarvis_widget_casa_sozinho)
        val open = PendingIntent.getActivity(
            context, 2, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        rv.setOnClickPendingIntent(R.id.c_root, open)
        for (id in ids) manager.updateAppWidget(id, rv)
    }
}
