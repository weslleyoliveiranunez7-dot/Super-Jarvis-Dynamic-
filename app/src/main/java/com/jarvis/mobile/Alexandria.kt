package com.jarvis.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/**
 * Biblioteca de Alexandria: uma pasta do celular com os seus livros (.txt, .md, .html, .epub).
 * O Jarvis lê a pasta inteira (inclusive subpastas), guarda os trechos na memória e, quando a sua
 * pergunta combina com algum livro, entrega os trechos certos ao Gemini para ele responder.
 * Tudo fica no aparelho; só os trechos escolhidos vão junto com a pergunta.
 */
object AlexandriaStore {
    private const val PREFS = "jarvis_alexandria"
    private const val KEY_TREE = "tree"
    private const val MAX_BOOKS = 300
    private const val MAX_BOOK_BYTES = 8_000_000
    private const val MAX_BOOK_CHARS = 2_500_000
    private const val CHUNK = 1400
    private const val INDEX_TTL_MS = 5 * 60 * 1000L
    private val EXTS = setOf("txt", "md", "markdown", "html", "htm", "epub")

    class Book(val docId: String, val name: String, val modified: Long, val chunks: List<String>, val norm: List<String>)
    class Hit(val book: Book, val chunk: String, val score: Int)
    private class Entry(val docId: String, val name: String, val mime: String, val modified: Long)

    private val cache = ConcurrentHashMap<String, Book>()
    private var builtAt = 0L
    @Volatile private var skippedPdf = 0
    @Volatile private var totalFiles = 0

    // ---------- conexão ----------

    private fun tree(ctx: Context): Uri? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TREE, null)?.let { Uri.parse(it) }

    fun isConnected(ctx: Context) = tree(ctx) != null

    fun connect(ctx: Context, uri: Uri): Boolean {
        try {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (e: Exception) {
            return false
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TREE, uri.toString()).apply()
        refresh()
        return folderName(ctx) != null
    }

    fun folderName(ctx: Context): String? {
        val t = tree(ctx) ?: return null
        return try {
            val doc = DocumentsContract.buildDocumentUriUsingTree(t, DocumentsContract.getTreeDocumentId(t))
            ctx.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Esquece o que já leu: a próxima busca lê a pasta de novo (livros novos entram). */
    fun refresh() { cache.clear(); builtAt = 0L }

    fun warmUp(ctx: Context) {
        if (tree(ctx) == null) return
        val app = ctx.applicationContext
        Thread { runCatching { build(app, 20_000L) } }.apply { isDaemon = true }.start()
    }

    // ---------- leitura da pasta ----------

    private fun list(ctx: Context, t: Uri, parentId: String): List<Entry> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(t, parentId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val out = ArrayList<Entry>()
        try {
            ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) out.add(Entry(c.getString(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getLong(3)))
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun readBytes(ctx: Context, t: Uri, docId: String): ByteArray? = try {
        ctx.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(t, docId))?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (out.size() < MAX_BOOK_BYTES) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    } catch (e: Exception) {
        null
    }

    private fun decode(bytes: ByteArray): String {
        val s = String(bytes, Charsets.UTF_8)
        val bad = s.count { it == '\uFFFD' }
        return if (bad > s.length / 100 + 3) String(bytes, Charsets.ISO_8859_1) else s.removePrefix("\uFEFF")
    }

    private fun htmlToText(h: String): String = h
        .replace(Regex("(?is)<(script|style|head)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)</(p|div|h[1-6]|li|tr|br)\\s*>|<br\\s*/?>"), "\n")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: " " }

    private fun epubText(bytes: ByteArray): String {
        val parts = ArrayList<Pair<String, String>>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            var total = 0
            while (true) {
                val e = zip.nextEntry ?: break
                val n = e.name.lowercase(Locale.ROOT)
                if (e.isDirectory || !(n.endsWith(".xhtml") || n.endsWith(".html") || n.endsWith(".htm"))) continue
                if (total > MAX_BOOK_CHARS) break
                val txt = decode(zip.readBytes())
                total += txt.length
                parts.add(e.name to htmlToText(txt))
            }
        }
        return parts.sortedBy { it.first }.joinToString("\n\n") { it.second }
    }

    private fun extractText(name: String, bytes: ByteArray): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "epub" -> epubText(bytes)
        "html", "htm" -> htmlToText(decode(bytes))
        else -> decode(bytes)
    }

    /** Corta o livro em trechos de ~1400 letras, respeitando os parágrafos. */
    private fun chunk(text: String): List<String> {
        val paras = text.replace("\r", "").split(Regex("\\n\\s*\\n|\\n")).map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var used = 0
        for (p in paras) {
            used += p.length
            if (used > MAX_BOOK_CHARS) break
            if (sb.isNotEmpty() && sb.length + p.length > CHUNK) { out.add(sb.toString()); sb.clear() }
            if (p.length > CHUNK) { p.chunked(CHUNK).forEach { out.add(it) } } else { if (sb.isNotEmpty()) sb.append(' '); sb.append(p) }
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }

    fun norm(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /** Lê a pasta (só o que mudou desde a última vez). Para ao passar do [budgetMs]. */
    @Synchronized
    private fun build(ctx: Context, budgetMs: Long) {
        val t = tree(ctx) ?: return
        if (System.currentTimeMillis() - builtAt < INDEX_TTL_MS && cache.isNotEmpty()) return
        val deadline = System.currentTimeMillis() + budgetMs
        val seen = HashSet<String>()
        val stack = ArrayDeque<String>()
        stack.add(DocumentsContract.getTreeDocumentId(t))
        var count = 0
        var pdfs = 0
        var finished = true
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            for (e in list(ctx, t, dir)) {
                if (e.mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (!e.name.startsWith(".")) stack.add(e.docId)
                    continue
                }
                val ext = e.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (ext == "pdf") { pdfs++; continue }
                if (ext !in EXTS) continue
                if (++count > MAX_BOOKS) { finished = false; break }
                seen.add(e.docId)
                val old = cache[e.docId]
                if (old != null && old.modified == e.modified) continue
                if (System.currentTimeMillis() > deadline) { finished = false; continue }
                val bytes = readBytes(ctx, t, e.docId) ?: continue
                val text = runCatching { extractText(e.name, bytes) }.getOrNull() ?: continue
                val chunks = chunk(text)
                if (chunks.isEmpty()) continue
                cache[e.docId] = Book(e.docId, e.name.substringBeforeLast('.'), e.modified, chunks, chunks.map { norm(it) })
            }
            if (!finished && count > MAX_BOOKS) break
        }
        skippedPdf = pdfs
        totalFiles = count
        if (finished) { cache.keys.retainAll(seen); builtAt = System.currentTimeMillis() }
    }

    // ---------- consultas ----------

    private val STOP = setOf(
        "que", "para", "com", "uma", "uns", "sobre", "minha", "meu", "meus", "minhas", "dos", "das", "nos", "nas",
        "tem", "tenho", "esta", "foi", "sao", "por", "pra", "como", "qual", "quais", "voce", "livro", "livros",
        "biblioteca", "alexandria", "segundo", "diz", "fala", "falam", "onde", "quem", "quando", "porque", "isso", "esse", "essa"
    )

    private fun terms(q: String) = norm(q).replace(Regex("[^a-z0-9 ]"), " ").split(" ")
        .filter { it.length >= 3 && it !in STOP }.distinct().take(8)

    suspend fun titles(ctx: Context): List<String> = withContext(Dispatchers.IO) {
        try { build(ctx, 20_000L); cache.values.map { it.name }.sorted() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }

    fun pdfIgnored() = skippedPdf

    /** Os trechos que mais combinam com [query]. Título do livro também conta. */
    suspend fun search(ctx: Context, query: String, limit: Int = 4): List<Hit> = withContext(Dispatchers.IO) {
        try {
            if (tree(ctx) == null) return@withContext emptyList<Hit>()
            val ts = terms(query)
            if (ts.isEmpty()) return@withContext emptyList<Hit>()
            build(ctx, 20_000L)
            val need = maxOf(1, (ts.size + 1) / 2)
            val hits = ArrayList<Hit>()
            for (b in cache.values) {
                val title = norm(b.name)
                val titleBonus = ts.count { title.contains(it) } * 6
                for (i in b.norm.indices) {
                    val text = b.norm[i]
                    var matched = 0
                    var score = titleBonus
                    for (term in ts) {
                        var n = 0
                        var from = text.indexOf(term)
                        while (from >= 0 && n < 5) { n++; from = text.indexOf(term, from + term.length) }
                        if (n > 0) { matched++; score += 2 + n }
                    }
                    if (matched >= need) hits.add(Hit(b, b.chunks[i], score + matched * 3))
                }
            }
            hits.sortedByDescending { it.score }.take(limit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Texto extra para o Gemini com os trechos dos livros que combinam com a pergunta.
     * "" se a biblioteca não está conectada ou nada combina o bastante (assim não gasta à toa).
     */
    suspend fun context(ctx: Context, spoken: String): String {
        if (!isConnected(ctx)) return ""
        val asked = Regex("""\b(biblioteca|alexandria|livro|livros)\b""").containsMatchIn(norm(spoken))
        val hits = search(ctx, spoken, 3).filter { asked || it.score >= 12 }
        if (hits.isEmpty()) return ""
        return "\nTrechos dos livros da Biblioteca de Alexandria do usuário (use se ajudarem e diga de qual livro vem; se não ajudarem, ignore):\n" +
            hits.joinToString("\n") { "- [${it.book.name}] ${it.chunk.take(1200)}" }
    }
}

/**
 * Comandos de voz da biblioteca (sem Gemini):
 *  "conectar biblioteca de Alexandria" · "quais livros tenho na biblioteca" · "atualizar biblioteca"
 * Perguntas sobre o conteúdo dos livros seguem para o Gemini, que recebe os trechos certos.
 */
object AlexandriaService {
    private fun clean(text: String) = AlexandriaStore.norm(text).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    suspend fun answer(ctx: Context, spoken: String, onConnect: () -> Unit): JarvisPart? {
        val c = clean(spoken)
        val words = c.split(" ")
        val mentions = Regex("""\balexandria\b""").containsMatchIn(c) || Regex("""\bbiblioteca\b""").containsMatchIn(c)
        if (!mentions) return null
        val addr = Personality.ADDRESS

        if (words.any { it.startsWith("conect") || it.startsWith("vincul") || it.startsWith("configur") || it.startsWith("escolh") }) {
            onConnect()
            return JarvisPart(
                "Escolha a pasta dos seus livros na tela que vai abrir, $addr. Depois toque em usar esta pasta.",
                "Biblioteca de Alexandria", "Escolha a pasta dos livros"
            )
        }
        val wantsRefresh = words.any { it.startsWith("atualiz") || it.startsWith("recarreg") || it.startsWith("reler") }
        val wantsList = wantsRefresh || Regex("""\b(quais|quantos|lista|listar|mostr\w*|o que (?:tem|ha)|que livros)\b""").containsMatchIn(c)
        if (!wantsList) return null

        if (!AlexandriaStore.isConnected(ctx) || AlexandriaStore.folderName(ctx) == null) {
            return JarvisPart(
                "A biblioteca ainda não está conectada, $addr. Diga: conectar biblioteca de Alexandria.",
                "Biblioteca de Alexandria", "Não conectada. Diga: conectar biblioteca"
            )
        }
        if (wantsRefresh) AlexandriaStore.refresh()
        val titles = AlexandriaStore.titles(ctx)
        val pdf = AlexandriaStore.pdfIgnored()
        val pdfNote = if (pdf > 0) " Deixei $pdf PDF${if (pdf == 1) "" else "s"} de fora, pois ainda não leio PDF; converta para texto ou epub." else ""
        if (titles.isEmpty()) {
            return JarvisPart("Não achei livros na pasta, $addr. Coloque arquivos txt, epub, html ou md.$pdfNote", "Biblioteca de Alexandria", "Nenhum livro encontrado")
        }
        val shown = titles.take(8)
        val more = if (titles.size > shown.size) " e mais ${titles.size - shown.size}" else ""
        return JarvisPart(
            "A biblioteca tem ${titles.size} ${if (titles.size == 1) "livro" else "livros"}, $addr: ${shown.joinToString(", ")}$more.$pdfNote",
            "Biblioteca de Alexandria", titles.size.toString() + " livros  ·  " + shown.joinToString("  ·  ")
        )
    }
}
