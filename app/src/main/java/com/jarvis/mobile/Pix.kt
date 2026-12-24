package com.jarvis.mobile

import java.util.Locale

/** Dados lidos de um QR code Pix (padrão "Pix copia e cola" do Banco Central). */
class PixData(
    val code: String,        // o código completo (o que o Nubank entende no "copia e cola")
    val name: String,        // nome de quem recebe
    val city: String,
    val amount: Double?,     // null = valor livre (você digita no banco)
    val crcOk: Boolean       // false = código danificado ou adulterado
) {
    val amountText: String?
        get() = amount?.let { String.format(Locale("pt", "BR"), "R$ %.2f", it) }

    /** "25 reais e 50 centavos", para o Jarvis falar. */
    val amountSpoken: String
        get() {
            val v = amount ?: return "valor livre"
            val cents = Math.round(v * 100)
            val reais = cents / 100
            val c = cents % 100
            val r = "$reais ${if (reais == 1L) "real" else "reais"}"
            return if (c == 0L) r else "$r e $c ${if (c == 1L) "centavo" else "centavos"}"
        }
}

/** Lê o código Pix (EMV): quem recebe, cidade e valor. Devolve null se o texto não é um Pix. */
object PixParser {
    private fun tlv(s: String): Map<String, String>? {
        val out = LinkedHashMap<String, String>()
        var i = 0
        while (i + 4 <= s.length) {
            val tag = s.substring(i, i + 2)
            val len = s.substring(i + 2, i + 4).toIntOrNull() ?: return null
            if (i + 4 + len > s.length) return null
            out[tag] = s.substring(i + 4, i + 4 + len)
            i += 4 + len
        }
        return out
    }

    /** CRC16-CCITT usado pelo Pix (confere se o código não foi alterado). */
    private fun crc16(text: String): Int {
        var crc = 0xFFFF
        for (b in text.toByteArray(Charsets.UTF_8)) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) { crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1 }
            crc = crc and 0xFFFF
        }
        return crc
    }

    fun parse(text: String): PixData? {
        val code = text.trim()
        if (!code.startsWith("000201") || !code.contains("br.gov.bcb.pix", ignoreCase = true)) return null
        val fields = tlv(code) ?: return null
        val isPix = (26..51).any { n ->
            fields[n.toString().padStart(2, '0')]?.let { tlv(it)?.get("00")?.equals("br.gov.bcb.pix", true) } == true
        }
        if (!isPix) return null
        val crcField = fields["63"]
        val crcOk = crcField != null && code.length >= 8 &&
            String.format("%04X", crc16(code.substring(0, code.length - 4))).equals(code.takeLast(4), true)
        return PixData(
            code = code,
            name = fields["59"]?.trim().orEmpty().ifBlank { "destinatário não informado" },
            city = fields["60"]?.trim().orEmpty(),
            amount = fields["54"]?.toDoubleOrNull()?.takeIf { it > 0 },
            crcOk = crcOk
        )
    }
}
