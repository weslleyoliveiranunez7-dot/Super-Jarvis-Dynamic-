package com.jarvis.mobile

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Voz do Jarvis pelo ElevenLabs (text-to-speech).
 * - A chave NÃO fica no código: vem do segredo ELEVENLABS_API_KEY (GitHub Actions), igual ao Gemini.
 * - Sem chave, sem internet ou com erro: o Jarvis fala com a voz do Android, como antes.
 * - Falas longas (mais de [MAX_CHARS] letras) usam a voz do Android, para poupar a cota do plano grátis.
 * - Cada fala fica guardada no aparelho: frases repetidas não gastam cota nem internet.
 */
object ElevenVoice {
    const val VOICE_ID = "GIuLCSVfgJaUuh7hYOY8"
    private const val MODEL = "eleven_flash_v2_5" // rápido e barato, fala português
    const val MAX_CHARS = 600
    private const val MAX_FILES = 40
    private const val TIMEOUT_MS = 10_000

    val enabled: Boolean get() = BuildConfig.ELEVENLABS_API_KEY.isNotBlank()

    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())

    private fun sha(text: String): String =
        MessageDigest.getInstance("SHA-1").digest((VOICE_ID + MODEL + text).toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun dir(ctx: Context): File = File(ctx.cacheDir, "eleven").apply { mkdirs() }

    /** Baixa (ou pega do cache) o áudio da fala. Devolve null se falhar: aí vale a voz do Android. */
    suspend fun fetch(ctx: Context, text: String): File? = withContext(Dispatchers.IO) {
        val folder = dir(ctx)
        val file = File(folder, sha(text) + ".mp3")
        if (file.exists() && file.length() > 0) {
            file.setLastModified(System.currentTimeMillis())
            return@withContext file
        }
        var connection: HttpURLConnection? = null
        try {
            connection = URL("https://api.elevenlabs.io/v1/text-to-speech/$VOICE_ID?output_format=mp3_44100_64")
                .openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("xi-api-key", BuildConfig.ELEVENLABS_API_KEY)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "audio/mpeg")
            val body = JSONObject()
                .put("text", text)
                .put("model_id", MODEL)
                .put("language_code", "pt")
                .toString()
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode !in 200..299) {
                val why = runCatching { connection.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty()
                DevLog.err("ElevenLabs ${connection.responseCode}: ${why.take(160)}")
                return@withContext null
            }
            val bytes = connection.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) return@withContext null
            val tmp = File(folder, file.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) return@withContext null
            prune(folder)
            file
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DevLog.err("ElevenLabs: ${e.javaClass.simpleName}")
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** Mantém só os áudios mais recentes (cache pequeno, importante no A04). */
    private fun prune(folder: File) {
        val files = folder.listFiles { f -> f.name.endsWith(".mp3") } ?: return
        if (files.size <= MAX_FILES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES).forEach { it.delete() }
    }

    /**
     * Toca o áudio. [onStart] quando o som começa; [onEnd] quando acaba (true) ou se der erro (false).
     * [stop] não chama nenhum aviso: quem para já cuida do estado.
     */
    fun play(file: File, onStart: () -> Unit, onEnd: (Boolean) -> Unit) {
        stop()
        val mp = MediaPlayer()
        player = mp
        val finished = AtomicBoolean(false)
        val started = AtomicBoolean(false)
        val end = { ok: Boolean ->
            if (finished.compareAndSet(false, true) && player === mp) {
                stop()
                onEnd(ok)
            }
        }
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(file.absolutePath)
            mp.setOnPreparedListener { started.set(true); it.start(); onStart() }
            mp.setOnCompletionListener { end(true) }
            mp.setOnErrorListener { _, _, _ ->
                file.delete() // áudio estragado: não reaproveita
                end(started.get()) // se já tinha começado, só encerra; senão cai na voz do Android
                true
            }
            mp.prepareAsync()
            handler.postDelayed({ if (!started.get()) end(false) }, 6_000L)
        } catch (e: Exception) {
            end(false)
        }
    }

    fun stop() {
        val p = player ?: return
        player = null
        runCatching { if (p.isPlaying) p.stop() }
        runCatching { p.release() }
    }
}
