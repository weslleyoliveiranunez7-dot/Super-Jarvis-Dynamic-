package com.jarvis.mobile

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Uma parte da resposta: o que é falado + o pop-up que aparece enquanto fala. */
data class JarvisPart(val speech: String, val title: String, val summary: String, val fromMemory: Boolean = false, val images: List<String> = emptyList(), val search: String = "")

/** Pedido do modelo para guardar uma memória. */
data class MemoryDraft(val title: String, val content: String)

/** Nota que o Jarvis decidiu escrever sozinho no Obsidian (cérebro). */
data class BrainNote(val title: String, val content: String, val tags: List<String>, val links: List<String>)

/** Pedido do modelo para criar um compromisso na agenda ([date] = AAAA-MM-DD, [time] = HH:mm ou vazio). */
data class AgendaDraft(val title: String, val date: String, val time: String)

/** Pedido do modelo para apagar um compromisso: [title] é o nome falado; [date] (AAAA-MM-DD) só vem se o usuário disse o dia. */
data class AgendaDeleteRequest(val title: String, val date: String)

/** Resposta completa do Jarvis: partes (1 parte = 1 pop-up) + memória a salvar/apagar e compromisso a criar, se houver. */
data class JarvisAnswer(
    val parts: List<JarvisPart>,
    val save: MemoryDraft? = null,
    val forget: String? = null,
    val schedule: AgendaDraft? = null,
    val unschedule: AgendaDeleteRequest? = null,
    val brain: List<BrainNote> = emptyList(),
    val diary: String? = null,
    val tool: String? = null, // frase de ferramenta do celular escolhida pelo Gemini (ex.: "timer de 5 minutos")
    val tools: List<String> = emptyList() // várias ferramentas de uma vez (ex.: lanterna + timer), na ordem pedida; inclui [tool]
)

private class GeminiHttpException(val code: Int, message: String) : IOException(message)

/** Protótipo pessoal: a chave é compilada no APK e pode ser extraída. */
object GeminiService {
    // Se o primeiro modelo falhar (404, 429, 500, 503 ou timeout), tenta o próximo.
    private val MODELS = listOf("gemini-3.8-flash", "gemini-3.6-flash")
    private val ATTEMPTS = MODELS.flatMap { listOf(it to true, it to false) } // (modelo, com raciocínio mínimo?)
    @Volatile private var lastGood: Pair<String, Boolean>? = null
    @Volatile private var lastGoodAt = 0L

    /** Resume uma fala em poucas palavras (usado quando o modelo esquece o resumo). */
    private fun shorten(text: String, maxWords: Int = 18): String {
        val words = text.trim().split(Regex("\\s+"))
        return if (words.size <= maxWords) text.trim() else words.take(maxWords).joinToString(" ") + "…"
    }

    /** Lê o JSON do modelo. Toda parte sai com título e resumo, para sempre ter pop-up. */
    private fun parseAnswer(raw: String, maxParts: Int = 4): JarvisAnswer {
        val text = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        try {
            val root = JSONObject(text)
            val arr = root.optJSONArray("partes")
            val parts = buildList {
                if (arr != null) for (i in 0 until minOf(arr.length(), maxParts)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val speech = o.optString("fala").trim()
                    if (speech.isBlank()) continue
                    add(
                        JarvisPart(
                            speech = speech,
                            title = o.optString("titulo").trim().ifBlank { "Jarvis" },
                            summary = o.optString("resumo").trim().ifBlank { shorten(speech) },
                            fromMemory = o.optString("origem").trim().equals("memoria", ignoreCase = true),
                            search = o.optString("busca").trim()
                        )
                    )
                }
            }
            val save = root.optJSONObject("salvar")?.let {
                val t = it.optString("titulo").trim()
                val c = it.optString("conteudo").trim()
                if (t.isNotBlank() && c.isNotBlank()) MemoryDraft(t, c) else null
            }
            val forget = root.optString("esquecer").trim().ifBlank { null }
            val schedule = root.optJSONObject("agendar")?.let {
                val t = it.optString("titulo").trim()
                val d = it.optString("data").trim()
                if (t.isNotBlank() && d.isNotBlank()) AgendaDraft(t, d, it.optString("hora").trim()) else null
            }
            val unschedule = root.optJSONObject("apagar_agenda")?.let {
                val t = it.optString("titulo").trim()
                if (t.isNotBlank()) AgendaDeleteRequest(t, it.optString("data").trim()) else null
            }
            val brain = buildList {
                val notes = root.optJSONArray("cerebro")
                if (notes != null) for (i in 0 until minOf(notes.length(), 2)) {
                    val o = notes.optJSONObject(i) ?: continue
                    val t = o.optString("titulo").trim()
                    val c = o.optString("conteudo").trim()
                    if (t.isBlank() || c.isBlank()) continue
                    fun strings(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotBlank() }
                    add(BrainNote(t, c, strings(o.optJSONArray("tags")), strings(o.optJSONArray("links"))))
                }
            }
            val diary = root.optString("diario").trim().ifBlank { null }
            // "ferramentas" (lista) e "ferramenta" (uma só, ou lista por engano) viram uma lista só, até 5
            val toolList = buildList {
                fun addFrom(a: JSONArray?) {
                    if (a != null) for (i in 0 until a.length()) a.optString(i).trim().takeIf { it.isNotBlank() }?.let { add(it) }
                }
                addFrom(root.optJSONArray("ferramentas"))
                addFrom(root.optJSONArray("ferramenta"))
                if (root.optJSONArray("ferramenta") == null) root.optString("ferramenta").trim().takeIf { it.isNotBlank() }?.let { add(it) }
            }.distinct().take(5)
            val tool = toolList.firstOrNull()
            if (parts.isNotEmpty()) return JarvisAnswer(parts, save, forget, schedule, unschedule, brain, diary, tool, toolList)
            if (tool != null) {
                return JarvisAnswer(listOf(JarvisPart("Certamente.", "Jarvis", "Certamente")), tool = tool, tools = toolList)
            }
        } catch (_: Exception) {
        }
        return JarvisAnswer(listOf(JarvisPart(raw.trim(), "Jarvis", shorten(raw))))
    }

    /** history: pares ("user"|"model", texto) das falas anteriores da conversa. */
    /** [deep] = modo investigue: resposta longa (até 7 partes), mais tokens e mais tempo; [systemOverride] troca o prompt do sistema. */
    suspend fun ask(
        history: List<Pair<String, String>>, question: String, memories: String, brain: Boolean = false, image: ByteArray? = null,
        systemOverride: String? = null, deep: Boolean = false, mime: String = "image/jpeg",
        onSentence: ((String) -> Unit)? = null // streaming: recebe cada frase falada assim que ela fica pronta (thread de rede)
    ): JarvisAnswer = withContext(Dispatchers.IO) {
        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isBlank()) {
            throw IOException("Chave Gemini ausente. Confira o Secret GEMINI_API_KEY no GitHub.")
        }

        val system = systemOverride ?: Personality.systemPrompt(memories, brain)
        // Começa pela combinação que funcionou da última vez (por até 10 min): evita tentativas perdidas.
        val good = lastGood?.takeIf { SystemClock.elapsedRealtime() - lastGoodAt < 600_000L }
        val attempts = if (good != null) listOf(good) + ATTEMPTS.filter { it != good } else ATTEMPTS
        val skipModels = mutableSetOf<String>() // modelo que acabou de falhar não é tentado de novo
        var lastError: Exception? = null
        var spoke = false // já entreguei alguma frase ao app? Então não dá para tentar outro modelo (repetiria a fala)
        val sink: ((String) -> Unit)? = onSentence?.let { cb -> { s: String -> spoke = true; cb(s) } }
        for ((model, thinking) in attempts) {
            if (model in skipModels) continue
            try {
                val answer = parseAnswer(call(model, apiKey, system, history, question, thinking, image, deep, mime, sink), if (deep) 7 else 4)
                lastGood = model to thinking
                lastGoodAt = SystemClock.elapsedRealtime()
                return@withContext answer
            } catch (e: GeminiHttpException) {
                if (spoke) throw e
                lastError = e
                when {
                    // modelo não aceitou thinkingConfig: o próximo da lista é o mesmo modelo sem ele
                    e.code == 400 && thinking -> Unit
                    // modelo indisponível/sobrecarregado: pula para o próximo modelo
                    e.code in listOf(404, 429, 500, 503) -> skipModels.add(model)
                    else -> throw e
                }
            } catch (e: SocketTimeoutException) {
                if (spoke) throw e
                lastError = IOException("O Gemini demorou demais para responder (timeout).")
                skipModels.add(model)
            } catch (e: UnknownHostException) {
                throw IOException("Sem internet. Confira o Wi-Fi ou os dados móveis.")
            }
        }
        throw lastError ?: IOException("Não consegui falar com o Gemini.")
    }

    /** Abre a conexão (DNS + TLS) antes da pergunta, para a resposta sair mais rápido. */
    fun warmUp() {
        Thread {
            runCatching {
                val c = URL("https://generativelanguage.googleapis.com/").openConnection() as HttpURLConnection
                c.requestMethod = "HEAD"
                c.connectTimeout = 4000
                c.readTimeout = 4000
                val code = c.responseCode
                (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun call(
        model: String, apiKey: String, system: String, history: List<Pair<String, String>>,
        question: String, withThinking: Boolean, image: ByteArray? = null, deep: Boolean = false, mime: String = "image/jpeg",
        onSentence: ((String) -> Unit)? = null
    ): String {
        val streaming = onSentence != null
        val connection = (URL(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:" +
                if (streaming) "streamGenerateContent?alt=sse" else "generateContent"
        ).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 4000
            readTimeout = if (deep) 18000 else if (image != null) (if (image.size > 1_000_000) 60000 else 25000) else if (question.length > 8000) 30000 else 12000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }

        try {
            val generationConfig = JSONObject().put("maxOutputTokens", if (deep) 2200 else 900).put("responseMimeType", "application/json")
            if (withThinking) {
                // Pensar menos = responder bem mais rápido
                generationConfig.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
            }
            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(
                    JSONObject().put("text", system)
                )))
                .put("contents", JSONArray().apply {
                    for ((role, text) in history.takeLast(12)) {
                        put(JSONObject().put("role", role).put("parts", JSONArray().put(
                            JSONObject().put("text", text)
                        )))
                    }
                    put(JSONObject().put("role", "user").put("parts", JSONArray().apply {
                        put(JSONObject().put("text", question))
                        if (image != null) {
                            put(JSONObject().put("inline_data", JSONObject()
                                .put("mime_type", mime)
                                .put("data", android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP))))
                        }
                    }))
                })
                .put("generationConfig", generationConfig)

            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = connection.responseCode

            // Streaming (SSE): cada linha "data: {...}" traz um pedaço do JSON da resposta.
            if (streaming && code in 200..299) {
                val streamer = SpeechStreamer(onSentence!!)
                val all = StringBuilder()
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val payload = line.removePrefix("data:").trim()
                        if (payload.isEmpty() || payload == "[DONE]") continue
                        val chunk = try { JSONObject(payload) } catch (_: Exception) { continue }
                        val ps = chunk.optJSONArray("candidates")?.optJSONObject(0)
                            ?.optJSONObject("content")?.optJSONArray("parts") ?: continue
                        for (i in 0 until ps.length()) {
                            val piece = ps.optJSONObject(i)?.optString("text").orEmpty()
                            if (piece.isNotEmpty()) { all.append(piece); streamer.feed(piece) }
                        }
                    }
                }
                streamer.finish()
                return all.toString().trim().ifBlank { throw IOException("O Gemini retornou uma resposta sem texto.") }
            }

            val responseText = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                val message = try {
                    JSONObject(responseText).optJSONObject("error")?.optString("message")
                } catch (_: Exception) { null }
                throw GeminiHttpException(
                    code,
                    message?.takeIf { it.isNotBlank() } ?: "Gemini retornou erro HTTP $code."
                )
            }

            val json = JSONObject(responseText)
            val candidates = json.optJSONArray("candidates")
                ?: throw IOException("O Gemini não retornou uma resposta. Confira os limites da API e tente novamente.")
            val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                ?: throw IOException("A resposta do Gemini veio vazia.")
            val result = buildString {
                for (i in 0 until parts.length()) {
                    val text = parts.optJSONObject(i)?.optString("text").orEmpty()
                    if (text.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append(text)
                    }
                }
            }.trim()
            return result.ifBlank { throw IOException("O Gemini retornou uma resposta sem texto.") }
        } finally {
            // NÃO chama disconnect(): assim a conexão fica aberta (keep-alive) e a próxima pergunta
            // pula o DNS + TLS, que são ~0,3 a 0,8 s no A04. Os fluxos já foram lidos e fechados acima.
        }
    }
}
