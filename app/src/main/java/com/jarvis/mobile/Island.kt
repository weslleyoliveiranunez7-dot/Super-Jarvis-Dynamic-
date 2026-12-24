package com.jarvis.mobile

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.speech.*
import android.speech.tts.TextToSpeech
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.compose.runtime.mutableStateOf
import java.util.Locale

/** Comando que a ilha não resolve sozinha vai para o Jarvis completo. */
object IslandBus { val pending = mutableStateOf<String?>(null) }

/** Tela "Jarvis Island": pede as permissões, uma por vez, e liga a barra. */
class IslandSetupActivity : Activity() {
    override fun onResume() {
        super.onResume()
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        when {
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                requestPermissions(perms.toTypedArray(), 1)
            !Settings.canDrawOverlays(this) ->
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            !NotificationReader.hasAccess(this) -> NotificationReader.openAccessSettings(this)
            else -> {
                startForegroundService(Intent(this, IslandService::class.java))
                finish()
            }
        }
    }
}

class IslandService : Service() {
    companion object { @Volatile var instance: IslandService? = null }

    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var root: LinearLayout
    private lateinit var pill: TextView
    private lateinit var panel: LinearLayout
    private lateinit var input: EditText
    private var tts: TextToSpeech? = null
    private var rec: SpeechRecognizer? = null
    private var lastMsg: StatusBarNotification? = null
    private var draft: Pair<StatusBarNotification, String>? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("island", "Jarvis Island", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, IslandService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "island").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Jarvis Island ligada").setContentText("Toque para desligar").setContentIntent(stop).build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(7, n)
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        tts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) tts?.language = Locale("pt", "BR") }
        build()
        instance = this
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == "stop") stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        instance = null
        rec?.destroy()
        tts?.shutdown()
        if (::root.isInitialized) runCatching { wm.removeView(root) }
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun bg() = GradientDrawable().apply {
        setColor(Color.BLACK); cornerRadius = dp(26).toFloat(); setStroke(dp(1), Color.CYAN)
    }

    private fun build() {
        wm = getSystemService(WindowManager::class.java)
        pill = TextView(this).apply {
            text = "◉ Jarvis"; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            maxLines = 4; setPadding(dp(18), dp(8), dp(18), dp(8))
            setOnClickListener { expand(panel.visibility != View.VISIBLE) }
        }
        input = EditText(this).apply {
            hint = "Peça ao Jarvis…"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, _, _ ->
                val t = text.toString(); setText(""); command(t); true
            }
        }
        val row = LinearLayout(this)
        listOf<Pair<String, () -> Unit>>(
            "🎤" to { listen() }, "⏮" to { command("anterior") }, "⏯" to { command("play") },
            "⏭" to { command("próxima") }, "📩" to { command("ler mensagens") }, "✕" to { expand(false) }
        ).forEach { (label, action) ->
            row.addView(TextView(this).apply {
                text = label; textSize = 22f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                setPadding(0, dp(10), 0, dp(10)); setOnClickListener { action() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            addView(input, -1, -2); addView(row, -1, -2)
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = bg()
            addView(pill, -1, -2); addView(panel, -1, -2)
        }
        lp = WindowManager.LayoutParams(
            dp(170), -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(4) }
        wm.addView(root, lp)
    }

    private fun expand(open: Boolean) {
        panel.visibility = if (open) View.VISIBLE else View.GONE
        lp.width = if (open) dp(340) else dp(170)
        lp.flags = if (open) WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        wm.updateViewLayout(root, lp)
        if (open) nowPlaying()?.let { pill.text = "♪ $it" } else pill.text = "◉ Jarvis"
    }

    private fun say(text: String) {
        expand(true)
        pill.text = text
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "island")
    }

    private fun nowPlaying(): String? = runCatching {
        val m = getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(this, JarvisNotificationService::class.java))
            .firstOrNull()?.metadata
        m?.getString(MediaMetadata.METADATA_KEY_TITLE)
    }.getOrNull()

    private fun media(code: Int) {
        val am = getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun replyAction(s: StatusBarNotification) =
        s.notification.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }

    private fun describe(s: StatusBarNotification): String {
        val e = s.notification.extras
        return "${e.getCharSequence(Notification.EXTRA_TITLE) ?: "Alguém"}: ${e.getCharSequence(Notification.EXTRA_TEXT) ?: ""}"
    }

    private fun isMessage(s: StatusBarNotification) = s.packageName != packageName &&
        s.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 && replyAction(s) != null

    /** Chamado pelo serviço de notificações quando chega algo novo. Só mostra, não fala. */
    fun onMessage(s: StatusBarNotification) {
        if (!isMessage(s)) return
        lastMsg = s
        root.post { expand(true); pill.text = "📩 " + describe(s) }
    }

    private fun readMessages() {
        val all = runCatching { JarvisNotificationService.instance?.activeNotifications }.getOrNull()
            ?: return say("Ligue o acesso às notificações do Jarvis.")
        val msgs = all.filter { isMessage(it) }.sortedByDescending { it.postTime }.take(3)
        lastMsg = msgs.firstOrNull()
        say(if (msgs.isEmpty()) "Nenhuma mensagem nova." else msgs.joinToString(". ") { describe(it) })
    }

    private fun send() {
        val (s, text) = draft ?: return say("Não há resposta para enviar.")
        draft = null
        val action = replyAction(s) ?: return say("Essa conversa não aceita resposta.")
        val data = Bundle()
        val inputs = action.remoteInputs!!
        inputs.forEach { data.putCharSequence(it.resultKey, text) }
        val intent = Intent()
        RemoteInput.addResultsToIntent(inputs, intent, data)
        val ok = runCatching { action.actionIntent.send(this, 0, intent) }.isSuccess
        say(if (ok) "Enviado." else "Não consegui enviar.")
    }

    fun command(raw: String) {
        val text = raw.trim().replace(Regex("(?i)^jarvis[, ]*"), "")
        if (text.isEmpty()) return
        val t = text.lowercase().trimEnd('.', '!', '?')
        val reply = Regex("(?i)^(responder|responda|responde)\\s+(.+)").find(text)
        when {
            t in listOf("play", "pause", "pausar", "pausa", "continuar", "tocar", "pausar música", "tocar música") ->
                media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            t in listOf("próxima", "proxima", "próxima música", "pular") -> media(KeyEvent.KEYCODE_MEDIA_NEXT)
            t in listOf("anterior", "música anterior", "voltar música") -> media(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            t in listOf("ler mensagens", "ler mensagem", "leia as mensagens", "minhas mensagens") -> readMessages()
            reply != null -> {
                val s = lastMsg ?: return say("Primeiro diga: ler mensagens.")
                draft = s to reply.groupValues[2]
                val to = s.notification.extras.getCharSequence(Notification.EXTRA_TITLE)
                say("Para $to: ${reply.groupValues[2]}. Diga enviar ou cancelar.")
            }
            t in listOf("enviar", "envia", "confirmar") -> send()
            t == "cancelar" -> { draft = null; say("Cancelado.") }
            else -> {
                expand(false)
                startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("cmd", text))
            }
        }
    }

    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return say("Reconhecimento de voz indisponível.")
        tts?.stop()
        rec?.destroy()
        rec = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(b: Bundle) {
                    command(b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
                }
                override fun onError(e: Int) { pill.text = "Não ouvi. Toque em 🎤" }
                override fun onReadyForSpeech(p: Bundle?) { pill.text = "Ouvindo…" }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(b: Bundle?) {}
                override fun onEvent(t: Int, b: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR"))
        }
    }
}
