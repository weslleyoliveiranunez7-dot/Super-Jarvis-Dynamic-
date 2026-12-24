package com.jarvis.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Obsidian como "cérebro" do Jarvis.
 * O Android não deixa o app mexer à vontade nas pastas do celular, então você escolhe a pasta do cofre UMA vez
 * (diga "conectar Obsidian") e o Android guarda a permissão. Depois disso o Jarvis:
 *  - salva notas na pasta "Jarvis" dentro do cofre (arquivos .md normais, que o Obsidian abre);
 *  - procura nas notas do cofre inteiro;
 *  - usa as notas parecidas com a sua pergunta como contexto do Gemini;
 *  - copia para o Obsidian tudo que ele salva na memória.
 */
object ObsidianStore {
    private const val PREFS = "jarvis_obsidian"
    private const val KEY_TREE = "tree"
    private const val FOLDER = "Jarvis"
    private const val MAX_FILES = 400
    private const val MAX_BYTES = 40_000
    private const val INDEX_TTL_MS = 3 * 60 * 1000L

    class Note(val docId: String, val name: String, val modified: Long, val text: String, val norm: String)
    class Hit(val note: Note, val score: Int, val snippet: String)
    private class Entry(val docId: String, val name: String, val mime: String, val modified: Long)

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Note>()
    private var builtAt = 0L

    // ---------- conexão ----------

    private fun tree(ctx: Context): Uri? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TREE, null)?.let { Uri.parse(it) }

    /** Guarda a pasta escolhida e mantém a permissão mesmo depois de fechar o app. */
    fun connect(ctx: Context, uri: Uri): Boolean {
        try {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            return false
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TREE, uri.toString()).apply()
        cache.clear()
        builtAt = 0L
        return vaultName(ctx) != null
    }

    /** Nome da pasta do cofre, ou null se não está conectado (ou a permissão foi perdida). */
    fun vaultName(ctx: Context): String? {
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

    fun isConnected(ctx: Context): Boolean = tree(ctx) != null

    // ---------- acesso às pastas (DocumentsContract) ----------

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
        } catch (e: Exception) {
            // pasta sem acesso: devolve o que deu
        }
        return out
    }

    private fun isDir(e: Entry) = e.mime == DocumentsContract.Document.MIME_TYPE_DIR

    private fun readText(ctx: Context, t: Uri, docId: String, max: Int = MAX_BYTES): String? = try {
        val uri = DocumentsContract.buildDocumentUriUsingTree(t, docId)
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            while (out.size() < max) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
            out.toString("UTF-8")
        }
    } catch (e: Exception) {
        null
    }

    private fun clean(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|#^\[\]]"""), " ").replace(Regex("\\s+"), " ").trim().take(60).trim()

    // ---------- salvar ----------

    private fun ensureFolder(ctx: Context, t: Uri, path: List<String>): String? {
        var id = DocumentsContract.getTreeDocumentId(t)
        for (name in path) {
            val found = list(ctx, t, id).firstOrNull { isDir(it) && it.name.equals(name, true) }?.docId
            id = found ?: DocumentsContract.createDocument(
                ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(t, id),
                DocumentsContract.Document.MIME_TYPE_DIR, name
            )?.let { DocumentsContract.getDocumentId(it) } ?: return null
        }
        return id
    }

    /** Cria o arquivo com [createBody] ou, se já existe, acrescenta [appendBody] no fim. Devolve "criada"/"atualizada" ou null. */
    private fun writeOrAppend(ctx: Context, t: Uri, folderId: String, fileName: String, createBody: String, appendBody: (String) -> String): String? {
        val cr = ctx.contentResolver
        val existing = list(ctx, t, folderId).firstOrNull { !isDir(it) && it.name.equals(fileName, true) }
        if (existing == null) {
            val parent = DocumentsContract.buildDocumentUriUsingTree(t, folderId)
            // "application/octet-stream" evita que o Android acrescente ".txt" ao nome
            val file = DocumentsContract.createDocument(cr, parent, "application/octet-stream", fileName) ?: return null
            cr.openOutputStream(file, "wt")?.use { it.write(createBody.toByteArray()) } ?: return null
            return "criada"
        }
        val old = readText(ctx, t, existing.docId, 400_000) ?: return null
        val uri = DocumentsContract.buildDocumentUriUsingTree(t, existing.docId)
        cr.openOutputStream(uri, "wt")?.use { it.write(appendBody(old).toByteArray()) } ?: return null
        return "atualizada"
    }

    private fun tag(s: String) = norm(s).replace(Regex("[^a-z0-9-]+"), "-").trim('-')

    /**
     * Salva em Jarvis/<título>.md dentro do cofre (ou em Jarvis/<subpasta>). Se a nota já existe, acrescenta no fim.
     * [tags] viram tags do Obsidian e [links] viram [[links]] para outras notas (forma o grafo do cérebro).
     * Notas novas entram também no índice Jarvis/Cérebro.md. Devolve "criada" ou "atualizada", ou null se falhou.
     */
    suspend fun saveNote(
        ctx: Context, title: String, content: String,
        tags: List<String> = emptyList(), links: List<String> = emptyList(), subfolder: String? = null
    ): String? = withContext(Dispatchers.IO) {
        val t = tree(ctx) ?: return@withContext null
        try {
            val safe = clean(title).ifBlank { "Nota " + SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date()) }
            val folder = ensureFolder(ctx, t, listOfNotNull(FOLDER, subfolder)) ?: return@withContext null
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val tagList = (listOf("jarvis") + tags.map { tag(it) }).filter { it.isNotBlank() }.distinct().take(5)
            val linkList = links.map { clean(it) }.filter { it.isNotBlank() && !it.equals(safe, true) }.distinct().take(5)
            val linkBlock = if (linkList.isEmpty()) "" else "\nRelacionadas: " + linkList.joinToString(" ") { "[[$it]]" } + "\n"
            val result = writeOrAppend(
                ctx, t, folder, "$safe.md",
                "---\ncriado: $stamp\norigem: Jarvis\ntags: [${tagList.joinToString(", ")}]\n---\n\n# $safe\n\n${content.trim()}\n$linkBlock"
            ) { old ->
                val newLinks = linkList.filter { !old.contains("[[$it]]") }
                old.trimEnd() + "\n\n---\n*$stamp*\n\n${content.trim()}\n" +
                    if (newLinks.isEmpty()) "" else "\nRelacionadas: " + newLinks.joinToString(" ") { "[[$it]]" } + "\n"
            }
            if (result == "criada" && subfolder == null) {
                // índice do cérebro: uma linha por nota nova (liga tudo no grafo do Obsidian)
                val root = ensureFolder(ctx, t, listOf(FOLDER))
                if (root != null) writeOrAppend(ctx, t, root, "Cérebro.md",
                    "---\ntags: [jarvis, indice]\n---\n\n# Cérebro\n\nÍndice das notas que o Jarvis escreve sozinho.\n\n- [[$safe]]\n"
                ) { it.trimEnd() + "\n- [[$safe]]\n" }
            }
            builtAt = 0L // a próxima busca vê a nota nova
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Apaga uma nota que o Jarvis criou (só na pasta Jarvis do cofre; suas outras notas ficam intocadas).
     * Devolve o nome apagado, ou uma lista de nomes parecidos se houver dúvida, ou null se não achou.
     */
    class DeleteResult(val deleted: String?, val options: List<String>)

    suspend fun deleteNote(ctx: Context, query: String): DeleteResult? = withContext(Dispatchers.IO) {
        val t = tree(ctx) ?: return@withContext null
        try {
            val q = norm(query).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
            if (q.length < 2) return@withContext null
            val folder = ensureFolder(ctx, t, listOf(FOLDER)) ?: return@withContext null
            val notes = list(ctx, t, folder).filter { !isDir(it) && it.name.endsWith(".md", true) && !it.name.equals("Cérebro.md", true) }
            fun key(e: Entry) = norm(e.name.removeSuffix(".md")).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
            val exact = notes.filter { key(it) == q }
            val found = if (exact.size == 1) exact else notes.filter { key(it).contains(q) || q.contains(key(it)) && key(it).length >= 3 }
            if (found.isEmpty()) return@withContext null
            if (found.size > 1) return@withContext DeleteResult(null, found.take(4).map { it.name.removeSuffix(".md") })
            val target = found[0]
            val ok = DocumentsContract.deleteDocument(ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(t, target.docId))
            if (!ok) return@withContext null
            // tira a linha da nota do índice Cérebro.md
            runCatching {
                val idx = list(ctx, t, folder).firstOrNull { it.name.equals("Cérebro.md", true) }
                if (idx != null) {
                    val link = "[[" + target.name.removeSuffix(".md") + "]]"
                    val old = readText(ctx, t, idx.docId, 400_000)
                    if (old != null && old.contains(link)) {
                        val updated = old.lines().filter { !it.contains(link) }.joinToString("\n")
                        ctx.contentResolver.openOutputStream(DocumentsContract.buildDocumentUriUsingTree(t, idx.docId), "wt")
                            ?.use { it.write(updated.toByteArray()) }
                    }
                }
            }
            cache.clear()
            builtAt = 0L
            DeleteResult(target.name.removeSuffix(".md"), emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Uma linha no diário do dia: Jarvis/Diário/AAAA-MM-DD.md. */
    suspend fun addDiary(ctx: Context, line: String): Boolean = withContext(Dispatchers.IO) {
        val t = tree(ctx) ?: return@withContext false
        try {
            val folder = ensureFolder(ctx, t, listOf(FOLDER, "Diário")) ?: return@withContext false
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val hour = SimpleDateFormat("HH:mm", Locale.US).format(Date())
            val entry = "- $hour ${line.trim().replace('\n', ' ')}"
            writeOrAppend(ctx, t, folder, "$day.md", "---\ndata: $day\ntags: [jarvis, diario]\n---\n\n# Diário $day\n\n$entry\n") {
                it.trimEnd() + "\n$entry\n"
            } != null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    /** Começa a ler o cofre em segundo plano (para a primeira pergunta não esperar). */
    fun warmUp(ctx: Context) {
        if (tree(ctx) == null) return
        val app = ctx.applicationContext
        Thread { runCatching { build(app, 10_000L) } }.apply { isDaemon = true }.start()
    }

    // ---------- buscar ----------

    fun norm(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    private val STOP = setOf(
        "que", "para", "com", "uma", "uns", "sobre", "minha", "meu", "meus", "minhas", "dos", "das", "nos", "nas",
        "tem", "tenho", "estao", "esta", "foi", "sao", "por", "pra", "como", "qual", "quais", "voce"
    )

    /** Lê o cofre (só o que mudou desde a última vez) e guarda na memória; para ao passar do [budgetMs]. */
    @Synchronized
    private fun build(ctx: Context, budgetMs: Long) {
        val t = tree(ctx) ?: return
        if (System.currentTimeMillis() - builtAt < INDEX_TTL_MS && cache.isNotEmpty()) return
        val deadline = System.currentTimeMillis() + budgetMs
        val seen = HashSet<String>()
        val stack = ArrayDeque<String>()
        stack.add(DocumentsContract.getTreeDocumentId(t))
        var count = 0
        var finished = true
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            for (e in list(ctx, t, dir)) {
                if (isDir(e)) {
                    if (!e.name.startsWith(".")) stack.add(e.docId) // pula .obsidian e .trash
                    continue
                }
                if (!e.name.endsWith(".md", true)) continue
                if (++count > MAX_FILES) { finished = false; break }
                seen.add(e.docId)
                val old = cache[e.docId]
                if (old != null && old.modified == e.modified) continue
                if (System.currentTimeMillis() > deadline) { finished = false; continue }
                val text = readText(ctx, t, e.docId) ?: continue
                cache[e.docId] = Note(e.docId, e.name.removeSuffix(".md").removeSuffix(".MD"), e.modified, text, norm(text))
            }
            if (!finished && count > MAX_FILES) break
        }
        if (finished) cache.keys.retainAll(seen)
        if (finished) builtAt = System.currentTimeMillis()
    }

    private fun terms(query: String) =
        norm(query).replace(Regex("[^a-z0-9 ]"), " ").split(" ").filter { it.length >= 3 && it !in STOP }.distinct()

    private fun snippetOf(note: Note, ts: List<String>): String {
        var body = note.text
        if (body.startsWith("---")) {
            val end = body.indexOf("\n---", 3)
            if (end > 0) body = body.substring(end + 4)
        }
        body = body.replace(Regex("^\\s*#+\\s+.*\\n"), "").trim()
        val nb = norm(body)
        val at = ts.map { nb.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
        val from = (at - 40).coerceAtLeast(0).coerceAtMost((body.length - 1).coerceAtLeast(0))
        val piece = body.substring(from).replace(Regex("\\s+"), " ").trim()
        return (if (from > 0) "…" else "") + piece.take(220) + if (piece.length > 220) "…" else ""
    }

    /** As notas que mais combinam com [query]: título vale mais que texto. */
    suspend fun search(ctx: Context, query: String, limit: Int = 3, budgetMs: Long = 15_000L): List<Hit> =
        withContext(Dispatchers.IO) {
            try {
                if (tree(ctx) == null) return@withContext emptyList<Hit>()
                val ts = terms(query)
                if (ts.isEmpty()) return@withContext emptyList<Hit>()
                build(ctx, budgetMs)
                val need = maxOf(1, ts.size / 2)
                cache.values.mapNotNull { n ->
                    val title = norm(n.name)
                    var matched = 0
                    var score = 0
                    for (term in ts) {
                        val inTitle = title.contains(term)
                        var inText = 0
                        var from = 0
                        while (inText < 5) {
                            val at = n.norm.indexOf(term, from)
                            if (at < 0) break
                            inText++
                            from = at + term.length
                        }
                        if (inTitle || inText > 0) matched++
                        score += (if (inTitle) 5 else 0) + inText
                    }
                    if (matched < need) null else Hit(n, score, snippetOf(n, ts))
                }.sortedByDescending { it.score }.take(limit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
        }

    /** As notas mais recentes (para "o que tem no Obsidian"). */
    suspend fun recent(ctx: Context, limit: Int = 3): List<Note> = withContext(Dispatchers.IO) {
        try {
            build(ctx, 15_000L)
            cache.values.sortedByDescending { it.modified }.take(limit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Texto extra para o Gemini: lista das notas que já existem (para reaproveitar títulos e fazer links)
     * e trechos das notas parecidas com a pergunta. "" se o Obsidian não está conectado.
     */
    suspend fun brainContext(ctx: Context, spoken: String): String {
        if (!isConnected(ctx)) return ""
        val hits = search(ctx, spoken, limit = 2, budgetMs = 3_000L).filter { it.score >= 3 }
        val titles = cache.values.filter { it.name != "Cérebro" && !it.name.matches(Regex("""\d{4}-\d{2}-\d{2}""")) }
            .sortedByDescending { it.modified }.take(40).map { it.name }
        return "\n\nCÉREBRO (Obsidian do usuário)\n" +
            "Notas que já existem: " + (if (titles.isEmpty()) "(nenhuma ainda)" else titles.joinToString(", ")) + "\n" +
            (if (hits.isEmpty()) "" else "Notas relevantes para esta pergunta (use se ajudarem):\n" +
                hits.joinToString("\n") { "- ${it.note.name}: ${it.note.text.replace(Regex("\\s+"), " ").take(700)}" })
    }
}

/**
 * Comandos de voz do Obsidian (resolvidos aqui, sem Gemini):
 *  "conectar Obsidian" · "salve no Obsidian: comprar cabo USB" · "procure no Obsidian sobre reunião"
 *  · "o que tem no Obsidian" (últimas notas)
 * Qualquer outra frase que cite o Obsidian devolve null e o Gemini responde.
 */
object ObsidianService {
    private fun clean(text: String) = ObsidianStore.norm(text).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    suspend fun answer(ctx: Context, spoken: String, onConnect: () -> Unit): JarvisPart? {
        val c = clean(spoken)
        val word = Regex("""\bobsid\w*""").find(c) ?: return null
        val words = c.split(" ")
        val addr = Personality.ADDRESS

        // conectar / escolher pasta
        if (words.any { it.startsWith("conect") || it.startsWith("vincul") || it.startsWith("configur") || it.startsWith("escolh") }) {
            onConnect()
            return JarvisPart(
                "Escolha a pasta do seu cofre do Obsidian na tela que vai abrir, $addr. Depois toque em usar esta pasta.",
                "Obsidian", "Escolha a pasta do cofre"
            )
        }

        // apagar nota (só as que o Jarvis criou): "apague a nota compras do Obsidian"
        if (words.any { it.startsWith("apag") || it.startsWith("exclu") || it.startsWith("delet") || it.startsWith("remov") }) {
            if (!ObsidianStore.isConnected(ctx) || ObsidianStore.vaultName(ctx) == null) {
                return JarvisPart("O Obsidian ainda não está conectado, $addr. Diga: conectar Obsidian.", "Obsidian", "Não conectado")
            }
            val stop = setOf("apague", "apagar", "apaga", "exclua", "excluir", "exclui", "delete", "deletar", "remova", "remover", "remove",
                "a", "o", "as", "os", "nota", "notas", "do", "da", "no", "na", "de", "meu", "minha", "cofre", "pasta", "chamada", "chamado", "com", "titulo", "o", "por", "favor")
            val name = c.substring(0, word.range.first).split(" ").plus(c.substring(word.range.last + 1).split(" "))
                .filter { it.isNotBlank() && it !in stop && !it.startsWith("obsid") }.joinToString(" ")
            if (name.length < 2) return JarvisPart("Qual nota devo apagar, $addr?", "Obsidian", "Qual nota apagar?")
            val r = ObsidianStore.deleteNote(ctx, name)
                ?: return JarvisPart("Não encontrei essa nota entre as que eu criei, $addr.", "Obsidian", "Nota não encontrada: $name")
            if (r.deleted == null) {
                return JarvisPart("Achei ${r.options.size} notas parecidas, $addr: ${r.options.joinToString(", ")}. Diga o nome completo.", "Obsidian", r.options.joinToString("  ·  "))
            }
            return JarvisPart("Nota ${r.deleted} apagada, $addr.", "Nota apagada", r.deleted)
        }

        val isSave = words.any { it.startsWith("salv") || it.startsWith("anot") || it.startsWith("guard") || it.startsWith("regist") || it.startsWith("adicion") || it.startsWith("escrev") }
        val isSearch = words.any { it.startsWith("procur") || it.startsWith("busc") || it.startsWith("pesquis") || it.startsWith("ach") || it.startsWith("encontr") || it.startsWith("mostr") || it == "le" || it == "ler" } ||
            Regex("""\bo que (?:tem|eu tenho|ha|anotei|guardei|salvei|sei)\b""").containsMatchIn(c)
        if (!isSave && !isSearch) return null

        if (!ObsidianStore.isConnected(ctx) || ObsidianStore.vaultName(ctx) == null) {
            return JarvisPart(
                "O Obsidian ainda não está conectado, $addr. Diga: conectar Obsidian.",
                "Obsidian", "Não conectado. Diga: conectar Obsidian"
            )
        }

        if (isSave) {
            // o texto a salvar é o que vem depois da palavra "obsidian", do jeito que foi dito
            val tail = Regex("""obsid\w*""", RegexOption.IGNORE_CASE).find(spoken)?.let { spoken.substring(it.range.last + 1) }.orEmpty()
                .trim().trimStart(':', ',', '.', '-', ' ').replace(Regex("^(?:que|isso|assim)\\s+", RegexOption.IGNORE_CASE), "").trim()
            if (tail.length < 3) {
                return JarvisPart("O que devo salvar no Obsidian, $addr?", "Obsidian", "O que devo salvar?")
            }
            val title = tail.split(" ").take(6).joinToString(" ").trimEnd('.', ',', '!', '?').replaceFirstChar { it.uppercase() }
            val result = ObsidianStore.saveNote(ctx, title, tail)
                ?: return JarvisPart("Não consegui salvar no Obsidian, $addr. Tente conectar de novo.", "Obsidian", "Falha ao salvar")
            return JarvisPart("Nota $result no Obsidian, $addr.", "Nota $result", title)
        }

        // busca: o assunto vem depois de "obsidian" ("sobre/de/por ...")
        val after = c.substring(word.range.last + 1).trim()
            .replace(Regex("^(?:sobre|por|de|do|da|dos|das|a respeito de|que fala de|que falam de)\\s+"), "").trim()
        if (after.length < 3) {
            val last = ObsidianStore.recent(ctx)
            if (last.isEmpty()) return JarvisPart("Não achei notas no seu cofre, $addr.", "Obsidian", "Nenhuma nota encontrada")
            return JarvisPart(
                "Suas notas mais recentes são: " + last.joinToString("; ") { it.name } + ".",
                "Obsidian", last.joinToString("  ·  ") { it.name }
            )
        }
        val hits = ObsidianStore.search(ctx, after)
        if (hits.isEmpty()) return JarvisPart("Não achei nada sobre isso no Obsidian, $addr.", "Obsidian", "Nada encontrado sobre: $after")
        val top = hits[0]
        val more = if (hits.size > 1) " Também achei: " + hits.drop(1).joinToString(", ") { it.note.name } + "." else ""
        return JarvisPart(
            "Achei ${hits.size} ${if (hits.size == 1) "nota" else "notas"}. A principal é ${top.note.name}: ${top.snippet}.$more",
            top.note.name, hits.joinToString("  ·  ") { it.note.name }
        )
    }
}
