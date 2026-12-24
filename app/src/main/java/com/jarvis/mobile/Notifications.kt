package com.jarvis.mobile

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Serviço que o Android liga quando você dá "Acesso às notificações" ao Jarvis.
 * Ele só guarda uma referência; a leitura é feita na hora do comando (NotificationReader).
 */
class JarvisNotificationService : NotificationListenerService() {
    override fun onListenerConnected() {
        instance = this
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        IslandService.instance?.onMessage(sbn)
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
    }

    companion object {
        @Volatile
        var instance: JarvisNotificationService? = null
    }
}

/** Uma notificação já "limpa": só o que interessa para ler em voz alta. */
private class Note(
    val app: String,
    val title: String,
    val text: String,
    val score: Int,
    val time: Long
)

/** Resultado do pedido "ler notificações". */
sealed class NotifResult {
    /** O acesso às notificações ainda não foi dado ao Jarvis. */
    object NoAccess : NotifResult()

    /** O acesso foi dado, mas o Android ainda não ligou o serviço. */
    object Connecting : NotifResult()

    /** Quantidade total + falas/pop-ups (um por app). */
    class Ok(val count: Int, val parts: List<BriefPart>) : NotifResult()
}

object NotificationReader {
    private const val MAX_APPS = 4        // quantos apps são citados no resumo
    private const val MAX_TEXT = 90       // tamanho máximo do texto lido de cada notificação

    private val KNOWN_APPS = mapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp Business",
        "org.telegram.messenger" to "Telegram",
        "com.instagram.android" to "Instagram",
        "com.zhiliaoapp.musically" to "TikTok",
        "com.ss.android.ugc.trill" to "TikTok",
        "com.facebook.orca" to "Messenger",
        "com.facebook.katana" to "Facebook",
        "com.google.android.gm" to "Gmail",
        "com.google.android.apps.messaging" to "Mensagens",
        "com.samsung.android.messaging" to "Mensagens",
        "com.google.android.youtube" to "YouTube",
        "com.discord" to "Discord",
        "com.twitter.android" to "X",
        "com.android.vending" to "Play Store"
    )

    /** O Jarvis está na lista de "Acesso às notificações" do Android? */
    fun hasAccess(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners").orEmpty()
        return flat.split(":").any { ComponentName.unflattenFromString(it)?.packageName == ctx.packageName }
    }

    /** Abre a tela do Android onde se liga o acesso às notificações. */
    fun openAccessSettings(ctx: Context) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }

    fun read(ctx: Context, address: String): NotifResult {
        if (!hasAccess(ctx)) return NotifResult.NoAccess
        val service = JarvisNotificationService.instance
        if (service == null) {
            // acesso dado, mas o serviço ainda não conectou: pede para o Android religar
            runCatching {
                NotificationListenerService.requestRebind(ComponentName(ctx, JarvisNotificationService::class.java))
            }
            return NotifResult.Connecting
        }
        val active = runCatching { service.activeNotifications }.getOrNull().orEmpty()
        val notes = active.mapNotNull { toNote(ctx, it) }
        if (notes.isEmpty()) {
            return NotifResult.Ok(
                0,
                listOf(BriefPart("Não há notificações novas, $address.", "Notificações", "Nenhuma notificação"))
            )
        }

        // agrupa por app; os apps mais importantes (e mais recentes) vêm primeiro
        val groups = notes.groupBy { it.app }.values
            .map { list -> list.sortedByDescending { it.time } }
            .sortedWith(compareByDescending<List<Note>> { g -> g.maxOf { it.score } }.thenByDescending { it[0].time })

        val n = notes.size
        val parts = ArrayList<BriefPart>()
        parts.add(
            BriefPart(
                if (n == 1) "O $address tem 1 notificação." else "O $address tem $n notificações.",
                "Notificações",
                if (n == 1) "1 notificação" else "$n notificações"
            )
        )
        val shown = groups.take(MAX_APPS)
        for (group in shown) {
            val latest = group[0]
            val who = latest.title.ifBlank { null }
            val body = latest.text.ifBlank { null }
            val what = listOfNotNull(who, body).joinToString(": ")
            val speech = if (group.size == 1) {
                "${latest.app}${if (what.isNotBlank()) ", $what" else ""}."
            } else {
                "${latest.app}, ${group.size} notificações. A mais recente${if (what.isNotBlank()) ", $what" else ""}."
            }
            val summary = if (group.size == 1) what.ifBlank { "Nova notificação" } else "${group.size} novas · $what"
            parts.add(BriefPart(speech, latest.app, summary.take(80)))
        }
        val others = groups.drop(MAX_APPS).sumOf { it.size }
        if (others > 0) {
            parts.add(BriefPart("E mais $others de outros aplicativos.", "Outras", "Mais $others notificações"))
        }
        return NotifResult.Ok(n, parts)
    }

    private fun toNote(ctx: Context, sbn: StatusBarNotification): Note? {
        if (sbn.packageName == ctx.packageName) return null
        val n = sbn.notification ?: return null
        // ignora as "fixas" (música tocando, download, VPN...) e os resumos de grupo (repetem as filhas)
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return null
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val extras = n.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty().trim()
        if (title.isBlank() && text.isBlank()) return null
        val score = when (n.category) {
            Notification.CATEGORY_CALL -> 5
            Notification.CATEGORY_MESSAGE -> 4
            Notification.CATEGORY_EMAIL, Notification.CATEGORY_REMINDER,
            Notification.CATEGORY_ALARM, Notification.CATEGORY_EVENT -> 3
            Notification.CATEGORY_SOCIAL -> 2
            else -> 1
        }
        return Note(appName(ctx, sbn.packageName), cleanText(title, 40), cleanText(text, MAX_TEXT), score, sbn.postTime)
    }

    private fun cleanText(raw: String, max: Int): String {
        val t = raw.replace(Regex("\\s+"), " ").trim()
        return if (t.length <= max) t else t.take(max).trimEnd() + "…"
    }

    private fun appName(ctx: Context, pkg: String): String {
        KNOWN_APPS[pkg]?.let { return it }
        return try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }
}
