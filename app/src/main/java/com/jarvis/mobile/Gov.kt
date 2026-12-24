package com.jarvis.mobile

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/** Resposta pronta: fala + pop-up (título, resumo) + a etiqueta do pop-up. */
class GovAnswer(val speech: String, val title: String, val summary: String, val tag: String)

/**
 * Perguntas sobre população (IBGE) e deputados (Câmara dos Deputados), respondidas direto
 * pelas APIs públicas (sem chave). Exemplos:
 *   "população do Brasil" · "população da Paraíba" · "população de Campina Grande"
 *   "população de Recife Pernambuco" · "quantos habitantes tem João Pessoa"
 *   "quem é o deputado Fulano" · "deputados da Paraíba" · "quantos deputados tem o Ceará"
 * Se a frase não for desse tipo, devolve null e o resto do Jarvis responde.
 */
object GovService {
    private const val DEFAULT_UF = "PB" // cidade sem estado dito = Paraíba (a cidade do clima, Caldas Brandão)

    private class Uf(val sigla: String, val code: Int, val nome: String)

    private val UFS = listOf(
        Uf("RO", 11, "Rondônia"), Uf("AC", 12, "Acre"), Uf("AM", 13, "Amazonas"), Uf("RR", 14, "Roraima"),
        Uf("PA", 15, "Pará"), Uf("AP", 16, "Amapá"), Uf("TO", 17, "Tocantins"), Uf("MA", 21, "Maranhão"),
        Uf("PI", 22, "Piauí"), Uf("CE", 23, "Ceará"), Uf("RN", 24, "Rio Grande do Norte"), Uf("PB", 25, "Paraíba"),
        Uf("PE", 26, "Pernambuco"), Uf("AL", 27, "Alagoas"), Uf("SE", 28, "Sergipe"), Uf("BA", 29, "Bahia"),
        Uf("MG", 31, "Minas Gerais"), Uf("ES", 32, "Espírito Santo"), Uf("RJ", 33, "Rio de Janeiro"),
        Uf("SP", 35, "São Paulo"), Uf("PR", 41, "Paraná"), Uf("SC", 42, "Santa Catarina"),
        Uf("RS", 43, "Rio Grande do Sul"), Uf("MS", 50, "Mato Grosso do Sul"), Uf("MT", 51, "Mato Grosso"),
        Uf("GO", 52, "Goiás"), Uf("DF", 53, "Distrito Federal")
    )

    private val POP1 = Regex("^(?:jarvis )?(?:(?:qual|quanto) (?:é|e) )?(?:a )?popula[çc][ãa]o (?:atual )?(?:estimada )?(.+)$")
    private val POP2 = Regex("^(?:jarvis )?quantos habitantes (?:tem|há|ha|possui|existem) (.+)$")
    private val POP3 = Regex("^(?:jarvis )?quantas pessoas (?:moram|vivem) (.+)$")
    private val BANCADA = Regex(
        "^(?:jarvis )?(?:quantos deputados(?: federais)? (?:tem|possui|há|ha|existem)|" +
            "(?:quais (?:são|sao) )?(?:os )?deputados(?: federais)? d[aeo]s?|(?:a )?bancada d[aeo]s?) (.+)$"
    )
    private val DEPUTADO = Regex("^(?:jarvis )?(?:quem (?:é|e) )?(?:o |a )?deputad[oa](?: federal)? (.+)$")

    private val PREPS = setOf("em", "no", "na", "nos", "nas", "de", "do", "da", "dos", "das", "a", "o", "as", "os")

    private fun norm(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    private fun number(n: Long) = String.format(Locale("pt", "BR"), "%,d", n)

    private fun titleCase(text: String): String =
        text.split(" ").joinToString(" ") { w ->
            if (w in setOf("de", "do", "da", "dos", "das", "e")) w else w.replaceFirstChar { it.uppercase() }
        }

    /** Procura um estado no FINAL da lista de palavras; devolve (estado, quantas palavras ele ocupa). */
    private fun stateAtEnd(words: List<String>): Pair<Uf, Int>? {
        for (k in minOf(4, words.size) downTo 1) {
            val suffix = norm(words.takeLast(k).joinToString(" "))
            val uf = UFS.firstOrNull { norm(it.nome) == suffix }
                ?: if (k == 1) UFS.firstOrNull { it.sigla.lowercase() == suffix } else null
            if (uf != null) return uf to k
        }
        return null
    }

    // ---------------------------------------------------------------- entrada

    suspend fun answer(ctx: Context, spoken: String): GovAnswer? {
        val clean = spoken.lowercase(Locale("pt", "BR")).replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        val popRest = POP1.find(clean)?.groupValues?.get(1)
            ?: POP2.find(clean)?.groupValues?.get(1)
            ?: POP3.find(clean)?.groupValues?.get(1)
        if (popRest != null) return guarded { population(ctx, popRest) }
        val bancadaRest = BANCADA.find(clean)?.groupValues?.get(1)
        if (bancadaRest != null) return guarded { bancada(ctx, bancadaRest) }
        val depRest = DEPUTADO.find(clean)?.groupValues?.get(1)
        if (depRest != null) return guarded { deputado(ctx, depRest) }
        return null
    }

    private suspend fun guarded(block: suspend () -> GovAnswer?): GovAnswer? =
        withTimeoutOrNull(12_000L) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }

    // ---------------------------------------------------------------- IBGE

    private sealed class Place {
        object Brasil : Place()
        class State(val uf: Uf) : Place()
        class City(val name: String, val uf: Uf) : Place()
    }

    private fun parsePlace(rest: String): Place? {
        val words = rest.split(" ").filter { it.isNotEmpty() }.toMutableList()
        if (words.isNotEmpty() && words[0] in PREPS) words.removeAt(0)
        var cityForced = false
        var stateForced = false
        if (words.size >= 2 && words[0] in setOf("cidade", "município", "municipio")) {
            cityForced = true
            words.removeAt(0)
            if (words.isNotEmpty() && words[0] in PREPS) words.removeAt(0)
        } else if (words.size >= 2 && words[0] == "estado") {
            stateForced = true
            words.removeAt(0)
            if (words.isNotEmpty() && words[0] in PREPS) words.removeAt(0)
        }
        if (words.isEmpty() || words.size > 6) return null
        if (norm(words.joinToString(" ")) == "brasil") return Place.Brasil

        val end = stateAtEnd(words)
        if (end != null) {
            val (uf, k) = end
            if (k == words.size) return if (cityForced) Place.City(words.joinToString(" "), uf) else Place.State(uf)
            val cityWords = words.dropLast(k).toMutableList()
            while (cityWords.isNotEmpty() && cityWords.last() in PREPS) cityWords.removeAt(cityWords.size - 1)
            if (cityWords.isNotEmpty()) return Place.City(cityWords.joinToString(" "), uf)
        }
        if (stateForced) return null
        // sem estado dito: cidade do estado padrão (Paraíba)
        val defaultUf = UFS.first { it.sigla == DEFAULT_UF }
        return Place.City(words.joinToString(" "), defaultUf)
    }

    private suspend fun municipios(ctx: Context, uf: Uf): List<Pair<String, Long>> {
        val prefs = ctx.applicationContext.getSharedPreferences("jarvis_ibge", Context.MODE_PRIVATE)
        val saved = prefs.getString("mun_${uf.code}", null)
        if (saved != null) {
            return saved.split("\n").mapNotNull { line ->
                val p = line.split("|")
                val id = p.getOrNull(1)?.toLongOrNull()
                if (p.size == 2 && id != null) p[0] to id else null
            }
        }
        val json = Api.get(
            ctx, "https://servicodados.ibge.gov.br/api/v1/localidades/estados/${uf.code}/municipios",
            0L, useCache = false
        ) ?: return emptyList()
        val arr = JSONArray(json)
        val out = ArrayList<Pair<String, Long>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(o.getString("nome") to o.getLong("id"))
        }
        if (out.isNotEmpty()) {
            // guarda só "nome|código" (poucos KB), não a resposta enorme
            prefs.edit().putString("mun_${uf.code}", out.joinToString("\n") { it.first + "|" + it.second }).apply()
        }
        return out
    }

    /** População estimada mais recente: (habitantes, ano) ou null. */
    private suspend fun fetchPopulation(ctx: Context, localidades: String): Pair<Long, String>? {
        val json = Api.get(
            ctx, "https://servicodados.ibge.gov.br/api/v3/agregados/6579/periodos/-1/variaveis/9324?localidades=$localidades",
            30 * Api.DIA
        ) ?: return null
        return try {
            val serie = JSONArray(json).getJSONObject(0).getJSONArray("resultados").getJSONObject(0)
                .getJSONArray("series").getJSONObject(0).getJSONObject("serie")
            val year = serie.keys().next()
            val value = serie.getString(year).toLongOrNull() ?: return null
            value to year
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun population(ctx: Context, rest: String): GovAnswer? {
        val place = parsePlace(rest) ?: return null
        val addr = Personality.ADDRESS
        val fail = GovAnswer("Não consegui consultar o IBGE agora, $addr.", "População", "IBGE sem resposta", "IBGE")
        return when (place) {
            is Place.Brasil -> {
                val (n, year) = fetchPopulation(ctx, "BR") ?: return fail
                GovAnswer(
                    "Segundo a estimativa do IBGE de $year, o Brasil tem ${number(n)} habitantes.",
                    "População: Brasil", "${number(n)} habitantes  ·  IBGE $year", "IBGE"
                )
            }
            is Place.State -> {
                val (n, year) = fetchPopulation(ctx, "N3[${place.uf.code}]") ?: return fail
                GovAnswer(
                    "Segundo a estimativa do IBGE de $year, o estado ${place.uf.nome} tem ${number(n)} habitantes.",
                    "População: ${place.uf.nome}", "${number(n)} habitantes  ·  IBGE $year", "IBGE"
                )
            }
            is Place.City -> {
                val list = municipios(ctx, place.uf)
                if (list.isEmpty()) return fail
                val wanted = norm(place.name)
                val found = list.firstOrNull { norm(it.first) == wanted }
                    ?: list.filter { norm(it.first).contains(wanted) }.singleOrNull()
                if (found == null) {
                    return GovAnswer(
                        "Não encontrei o município ${titleCase(place.name)} no estado ${place.uf.nome}, $addr. Diga também o estado.",
                        "População", "Município não encontrado em ${place.uf.sigla}", "IBGE"
                    )
                }
                val (n, year) = fetchPopulation(ctx, "N6[${found.second}]") ?: return fail
                GovAnswer(
                    "Segundo a estimativa do IBGE de $year, ${found.first} tem ${number(n)} habitantes.",
                    "População: ${found.first}", "${number(n)} habitantes  ·  ${place.uf.sigla}  ·  IBGE $year", "IBGE"
                )
            }
        }
    }

    // ---------------------------------------------------------------- Câmara

    private suspend fun bancada(ctx: Context, rest: String): GovAnswer? {
        val words = rest.split(" ").filter { it.isNotEmpty() }.toMutableList()
        while (words.isNotEmpty() && (words[0] in PREPS || words[0] == "estado")) words.removeAt(0)
        if (words.isEmpty()) return null
        val end = stateAtEnd(words)
        if (end == null || end.second != words.size) return null // só responde se for um estado inteiro
        val uf = end.first
        val addr = Personality.ADDRESS
        val json = Api.get(
            ctx, "https://dadosabertos.camara.leg.br/api/v2/deputados?siglaUf=${uf.sigla}&itens=100&ordem=ASC&ordenarPor=nome",
            Api.DIA
        ) ?: return GovAnswer("Não consegui consultar a Câmara dos Deputados agora, $addr.", "Deputados", "Câmara sem resposta", "Câmara")
        val arr = JSONObject(json).optJSONArray("dados") ?: JSONArray()
        val names = ArrayList<String>()
        val parties = HashMap<String, Int>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            names.add(o.optString("nome"))
            val p = o.optString("siglaPartido")
            if (p.isNotBlank()) parties[p] = (parties[p] ?: 0) + 1
        }
        val count = names.size
        if (count == 0) {
            return GovAnswer("Não encontrei deputados em exercício para ${uf.nome}, $addr.", "Deputados: ${uf.sigla}", "Nenhum encontrado", "Câmara")
        }
        val top = parties.entries.sortedByDescending { it.value }.take(3)
        val topSpeech = top.joinToString("; ") { "${it.key}, com ${it.value}" }
        val topShort = top.joinToString("  ·  ") { "${it.key} ${it.value}" }
        val speech = buildString {
            append("Na Câmara dos Deputados, ${uf.nome} tem $count deputados federais em exercício. ")
            if (count <= 14) append("São eles: ${names.joinToString(", ")}.")
            else append("Os partidos com mais deputados são: $topSpeech.")
        }
        return GovAnswer(speech, "Deputados: ${uf.nome}", "$count deputados  ·  $topShort", "Câmara")
    }

    private suspend fun deputado(ctx: Context, rest: String): GovAnswer? {
        val name = rest.trim()
        val nameWords = name.split(" ").filter { it.isNotEmpty() }
        if (nameWords.isEmpty() || nameWords.size > 5 || name.length < 3) return null
        val addr = Personality.ADDRESS
        val json = Api.get(
            ctx, "https://dadosabertos.camara.leg.br/api/v2/deputados?nome=${enc(name)}&ordem=ASC&ordenarPor=nome&itens=5",
            Api.DIA
        ) ?: return GovAnswer("Não consegui consultar a Câmara dos Deputados agora, $addr.", "Deputado", "Câmara sem resposta", "Câmara")
        val arr = JSONObject(json).optJSONArray("dados") ?: JSONArray()
        if (arr.length() == 0) {
            return GovAnswer(
                "Não encontrei nenhum deputado federal em exercício com o nome ${titleCase(name)}, $addr.",
                "Deputado", "Nenhum encontrado", "Câmara"
            )
        }
        fun ufName(sigla: String) = UFS.firstOrNull { it.sigla == sigla }?.nome ?: sigla
        if (arr.length() == 1) {
            val o = arr.getJSONObject(0)
            val n = o.optString("nome")
            val p = o.optString("siglaPartido")
            val u = o.optString("siglaUf")
            return GovAnswer(
                "$n. Deputado federal pelo partido $p, representando ${ufName(u)}.",
                "Deputado: $n", "$p  ·  $u", "Câmara"
            )
        }
        val shown = minOf(arr.length(), 3)
        val parts = (0 until shown).map { arr.getJSONObject(it) }
        val speech = "Encontrei ${arr.length()} parlamentares com esse nome: " +
            parts.joinToString("; ") { "${it.optString("nome")}, do ${it.optString("siglaPartido")}, de ${ufName(it.optString("siglaUf"))}" } +
            (if (arr.length() > shown) "; e outros." else ".")
        val summary = parts.joinToString("  ·  ") { "${it.optString("nome")} (${it.optString("siglaPartido")}-${it.optString("siglaUf")})" }
        return GovAnswer(speech, "Deputados: ${titleCase(name)}", summary, "Câmara")
    }
}
