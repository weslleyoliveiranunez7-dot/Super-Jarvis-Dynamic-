package com.jarvis.mobile

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/**
 * Espelha a agenda do Jarvis no calendário do celular (Google Agenda etc.).
 * É só chamar [syncAll]: cria no calendário o que falta e apaga de lá o que saiu da agenda.
 * Guarda "id do compromisso -> id do evento" para nunca duplicar.
 */
object CalendarSync {
    private const val PREFS = "jarvis_calsync"
    val PERMISSIONS = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

    fun hasPermission(ctx: Context): Boolean = PERMISSIONS.all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }

    /** Calendário onde gravar: o principal da conta, ou o primeiro que aceita escrita. */
    private fun calendarId(ctx: Context): Long? {
        val proj = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY)
        val sel = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}" +
            " AND ${CalendarContract.Calendars.VISIBLE} = 1"
        return ctx.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI, proj, sel, null,
            "${CalendarContract.Calendars.IS_PRIMARY} DESC, ${CalendarContract.Calendars._ID} ASC"
        )?.use { if (it.moveToFirst()) it.getLong(0) else null }
    }

    private fun insert(ctx: Context, calId: Long, item: AgendaItem): Long? {
        val v = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calId)
            put(CalendarContract.Events.TITLE, item.title)
            put(CalendarContract.Events.DESCRIPTION, "Criado pelo Jarvis")
            if (item.time.isBlank()) {
                // dia inteiro: o Android exige meia-noite UTC
                val start = item.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                put(CalendarContract.Events.ALL_DAY, 1)
                put(CalendarContract.Events.DTSTART, start)
                put(CalendarContract.Events.DTEND, start + 24L * 3600 * 1000)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            } else {
                val zone = ZoneId.systemDefault()
                val start = item.date.atTime(LocalTime.parse(item.time)).atZone(zone).toInstant().toEpochMilli()
                put(CalendarContract.Events.DTSTART, start)
                put(CalendarContract.Events.DTEND, start + 3600L * 1000)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            }
        }
        val uri = ctx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) ?: return null
        val eventId = ContentUris.parseId(uri)
        if (item.time.isNotBlank()) {
            // lembrete 15 minutos antes (falha aqui não estraga o evento)
            runCatching {
                ctx.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, eventId)
                    put(CalendarContract.Reminders.MINUTES, 15)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                })
            }
        }
        return eventId
    }

    /** Deixa o calendário igual à agenda. Devolve quantos eventos foram criados. */
    suspend fun syncAll(ctx: Context): Int = withContext(Dispatchers.IO) {
        if (!hasPermission(ctx)) return@withContext 0
        try {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val map = prefs.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap().toMutableMap()
            val items = AgendaStore.all(ctx)
            val alive = items.map { it.id.toString() }.toSet()
            val edit = prefs.edit()
            // saiu da agenda -> sai do calendário
            map.filterKeys { it !in alive }.forEach { (key, eventId) ->
                runCatching {
                    ctx.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId), null, null)
                }
                edit.remove(key)
            }
            // entrou na agenda -> entra no calendário
            var created = 0
            val calId = calendarId(ctx)
            if (calId != null) {
                items.filter { it.date >= LocalDate.now().minusDays(1) && !map.containsKey(it.id.toString()) }.forEach { item ->
                    val eventId = runCatching { insert(ctx, calId, item) }.getOrNull()
                    if (eventId != null) { edit.putLong(item.id.toString(), eventId); created++ }
                }
            }
            edit.apply()
            created
        } catch (e: Exception) {
            0
        }
    }
}
