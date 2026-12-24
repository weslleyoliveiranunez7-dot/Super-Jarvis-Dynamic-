package com.jarvis.mobile

/**
 * Lê o JSON do Gemini ENQUANTO ele chega e entrega cada frase de "fala" assim que ela fica pronta,
 * para o Jarvis começar a falar antes de a resposta inteira terminar (streaming).
 *
 * Regras de segurança:
 * - só começa a entregar depois que a chave "partes" aparece;
 * - se um campo de ação (ferramenta, ferramentas, salvar, esquecer, agendar, apagar_agenda) vier ANTES
 *   de "partes", não entrega nada: o app espera a resposta inteira, executa a ação e só então fala;
 * - a frase só sai quando termina em . ! ? seguido de espaço (ou quando a fala acaba), então números
 *   como "3.5" não são cortados.
 */
class SpeechStreamer(private val onSentence: (String) -> Unit) {
    private val actionKeys = setOf("ferramenta", "ferramentas", "salvar", "esquecer", "agendar", "apagar_agenda")

    private val buf = StringBuilder()          // tudo o que já chegou
    private var pos = 0                         // até onde já li
    private var inString = false
    private var esc = false
    private val cur = StringBuilder()           // texto da string em leitura (já sem escapes)
    private var lastString = ""
    private var pendingKey: String? = null      // chave que acabou de ser lida (vem ":" depois)
    private var valueKey: String? = null        // chave do valor em leitura
    private var partesSeen = false
    private var blocked = false
    private val sentence = StringBuilder()
    private var count = 0

    /** Quantas frases já foram entregues. */
    val emitted: Int get() = count

    fun feed(text: String) {
        buf.append(text)
        while (pos < buf.length) {
            val c = buf[pos]
            if (!inString) {
                when (c) {
                    '"' -> { inString = true; esc = false; cur.setLength(0); valueKey = pendingKey; pendingKey = null }
                    ':' -> {
                        pendingKey = lastString
                        if (lastString == "partes") partesSeen = true
                        else if (!partesSeen && lastString in actionKeys) blocked = true
                    }
                    '{', '[', ',', '}', ']' -> pendingKey = null
                }
                pos++
            } else if (esc) {
                when (c) {
                    'n', 't', 'r' -> add(' ')
                    'u' -> {
                        if (pos + 4 >= buf.length) return // faltam dígitos: espera o próximo pedaço
                        val code = buf.substring(pos + 1, pos + 5).toIntOrNull(16)
                        if (code != null) add(code.toChar())
                        pos += 4
                    }
                    else -> add(c)
                }
                esc = false
                pos++
            } else {
                when (c) {
                    '\\' -> esc = true
                    '"' -> { inString = false; closeString() }
                    else -> add(c)
                }
                pos++
            }
        }
    }

    /** Fim do fluxo: nada a fazer (frases incompletas ficam para o app, que compara com a resposta final). */
    fun finish() {}

    private fun speaking() = valueKey == "fala" && partesSeen && !blocked

    private fun add(c: Char) {
        cur.append(c)
        if (!speaking()) return
        sentence.append(c)
        val n = sentence.length
        if (c == ' ' && n >= 2) {
            val prev = sentence[n - 2]
            val min = if (count == 0) 14 else 24
            // fim de frase
            if (prev in ".!?…" && n >= min) { flush(); return }
            // frase muito longa: corta numa vírgula para não esperar demais
            if (prev in ",;:" && n >= 140) flush()
        }
    }

    private fun closeString() {
        lastString = cur.toString()
        if (speaking()) flush()
        valueKey = null
    }

    private fun flush() {
        val text = sentence.toString().trim()
        sentence.setLength(0)
        if (text.isNotBlank()) {
            count++
            onSentence(text)
        }
    }
}
