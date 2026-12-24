package com.jarvis.mobile

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Sensor de "duas palmas".
 *
 * Escuta o microfone em pedacinhos de 10 ms. Uma palma é um som que:
 *  1) começa de repente (bem mais alto que o instante anterior),
 *  2) passa de um volume mínimo e do dobro do barulho do ambiente,
 *  3) some rápido (em ~100 ms). Voz e música duram mais e são ignoradas.
 * Duas palmas com 0,18 s a 0,9 s de intervalo chamam [onDoubleClap] (na thread principal).
 *
 * Importante: o microfone só pode ser usado por uma coisa por vez. Por isso o app
 * liga este sensor só quando o Jarvis está em descanso, e desliga antes de ouvir você.
 */
class ClapDetector(private val onDoubleClap: () -> Unit) {

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val FRAME = SAMPLE_RATE / 100 // 10 ms

        // Se as palmas não forem detectadas, diminua MIN_LEVEL (ex.: 1200).
        // Se disparar sem querer, aumente (ex.: 2500).
        private const val MIN_LEVEL = 1800.0
        private const val NOISE_FACTOR = 6.0
        private const val DECAY_CHECK_MS = 100L
        private const val MIN_GAP_MS = 180L
        private const val MAX_GAP_MS = 900L
        private const val WARMUP_MS = 800L
        private const val COOLDOWN_MS = 300L
    }

    @Volatile private var running = false
    private var thread: Thread? = null
    private val main = Handler(Looper.getMainLooper())

    /** Liga o sensor. Devolve false se o microfone não estava disponível. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return false
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                max(minBuf, FRAME * 2 * 16)
            )
        } catch (_: Exception) {
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }
        try {
            record.startRecording()
        } catch (_: Exception) {
            record.release()
            return false
        }
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            return false
        }
        running = true
        val t = Thread { listen(record) }
        t.isDaemon = true
        thread = t
        t.start()
        return true
    }

    /** Desliga o sensor e espera o microfone ser liberado. */
    fun stop() {
        running = false
        val t = thread ?: return
        thread = null
        if (t !== Thread.currentThread()) {
            try {
                t.join(600)
            } catch (_: InterruptedException) {
            }
        }
    }

    private fun listen(record: AudioRecord) {
        val buf = ShortArray(FRAME)
        val startedAt = SystemClock.elapsedRealtime()
        var noise = 300.0          // barulho "normal" do ambiente
        var prev = 0.0             // volume do pedacinho anterior
        var lastClap = 0L          // hora da última palma aceita
        var cooldownUntil = 0L
        var candidateAt = -1L      // início de um possível som de palma
        var candidatePeak = 0.0
        try {
            while (running) {
                val n = record.read(buf, 0, FRAME)
                if (n < 0) break
                if (n == 0) continue
                var sum = 0.0
                for (i in 0 until n) {
                    val v = buf[i].toDouble()
                    sum += v * v
                }
                val rms = sqrt(sum / n)
                val now = SystemClock.elapsedRealtime()
                val threshold = max(MIN_LEVEL, noise * NOISE_FACTOR)

                if (candidateAt < 0) {
                    if (now - startedAt > WARMUP_MS && now > cooldownUntil &&
                        rms > threshold && prev < rms * 0.5
                    ) {
                        candidateAt = now
                        candidatePeak = rms
                    } else {
                        // acompanha o barulho do ambiente (devagar, e sem deixar picos subirem demais)
                        noise += (min(rms, threshold) - noise) * 0.02
                    }
                } else {
                    candidatePeak = max(candidatePeak, rms)
                    if (now - candidateAt >= DECAY_CHECK_MS) {
                        val at = candidateAt
                        candidateAt = -1L
                        if (rms < candidatePeak * 0.3) {
                            // som curto e seco: é uma palma
                            val gap = at - lastClap
                            if (lastClap > 0L && gap in MIN_GAP_MS..MAX_GAP_MS) {
                                running = false
                                main.post { onDoubleClap() }
                                break
                            }
                            lastClap = at
                        } else {
                            // som comprido (voz, música): não é palma e zera a contagem
                            lastClap = 0L
                            cooldownUntil = now + COOLDOWN_MS
                        }
                    }
                }
                prev = rms
            }
        } finally {
            try {
                record.stop()
            } catch (_: Exception) {
            }
            record.release()
        }
    }
}
