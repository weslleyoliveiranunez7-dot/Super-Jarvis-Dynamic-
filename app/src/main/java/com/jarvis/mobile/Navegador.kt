package com.jarvis.mobile

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.TextUtils
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt

/*
 * Navegador do Jarvis (v1.27.0). Inspirado no VelaBrowser (Xbox 360): abas que "dormem" para poupar RAM,
 * escudos contra anúncios/rastreadores, favoritos, histórico, gerenciador de downloads, buscadores
 * trocáveis, versão celular/computador e atalhos na página inicial. Aqui o motor é o WebView do Android.
 * Extras do Jarvis: abre apps (links de app, intent:, "Abrir no app") e abre sites em janelas
 * flutuantes que você arrasta e redimensiona (inclusive os pop-ups que os próprios sites abrem).
 */

// ============================== dados guardados ==============================

class NavSite(val url: String, val titulo: String)

object NavStore {
    private const val PREFS = "jarvis_nav"
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun sites(ctx: Context, chave: String): List<NavSite> {
        val raw = sp(ctx).getString(chave, null) ?: return emptyList()
        val out = mutableListOf<NavSite>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optString("u")
                if (u.isNotBlank()) out.add(NavSite(u, o.optString("t")))
            }
        } catch (_: Exception) {
        }
        return out
    }

    @Synchronized
    private fun gravar(ctx: Context, chave: String, lista: List<NavSite>) {
        val arr = JSONArray()
        lista.forEach { arr.put(JSONObject().put("u", it.url).put("t", it.titulo)) }
        sp(ctx).edit().putString(chave, arr.toString()).apply()
    }

    fun favoritos(ctx: Context) = sites(ctx, "fav")
    fun historico(ctx: Context) = sites(ctx, "hist")
    fun ehFavorito(ctx: Context, url: String) = favoritos(ctx).any { it.url == url }

    /** Liga/desliga o favorito. Devolve true se agora é favorito. */
    @Synchronized
    fun alternarFavorito(ctx: Context, url: String, titulo: String): Boolean {
        val l = favoritos(ctx).toMutableList()
        val tinha = l.removeAll { it.url == url }
        if (!tinha) {
            l.add(0, NavSite(url, titulo.ifBlank { url }))
            while (l.size > 50) l.removeAt(l.lastIndex)
        }
        gravar(ctx, "fav", l)
        return !tinha
    }

    @Synchronized
    fun addHistorico(ctx: Context, url: String, titulo: String) {
        val l = historico(ctx).toMutableList()
        l.removeAll { it.url == url }
        l.add(0, NavSite(url, titulo.ifBlank { url }))
        while (l.size > 100) l.removeAt(l.lastIndex)
        gravar(ctx, "hist", l)
    }

    fun limparHistorico(ctx: Context) {
        sp(ctx).edit().remove("hist").apply()
    }

    fun downloads(ctx: Context): List<Long> {
        val raw = sp(ctx).getString("dl", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getLong(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun addDownload(ctx: Context, id: Long) {
        val l = downloads(ctx).toMutableList()
        l.add(id)
        while (l.size > 32) l.removeAt(0)
        val arr = JSONArray()
        l.forEach { arr.put(it) }
        sp(ctx).edit().putString("dl", arr.toString()).apply()
    }

    fun inteiro(ctx: Context, k: String, padrao: Int) = sp(ctx).getInt(k, padrao)
    fun setInteiro(ctx: Context, k: String, v: Int) = sp(ctx).edit().putInt(k, v).apply()
}

// ============================== escudos (anúncios e rastreadores) ==============================

object NavEscudos {
    // lista pequena e conservadora (não quebra sites); o Vela usa listas ABP bem maiores
    private val bloqueados = hashSetOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com",
        "adservice.google.com", "adnxs.com", "taboola.com", "outbrain.com", "criteo.com", "criteo.net",
        "scorecardresearch.com", "hotjar.com", "pubmatic.com", "rubiconproject.com", "openx.net",
        "adsrvr.org", "amazon-adsystem.com", "moatads.com", "quantserve.com", "mathtag.com",
        "yieldmo.com", "33across.com", "bidswitch.net", "casalemedia.com", "smartadserver.com",
        "adform.net", "advertising.com", "popads.net", "propellerads.com", "exoclick.com",
        "juicyads.com", "trafficjunky.com", "mgid.com", "revcontent.com", "zedo.com", "serving-sys.com",
        "teads.tv", "ads-twitter.com", "analytics.yahoo.com", "adcolony.com", "applovin.com",
        "unityads.unity3d.com", "inmobi.com", "chartbeat.net", "mixpanel.com", "segment.io", "fullstory.com",
        "mouseflow.com", "crazyegg.com", "onesignal.com", "popcash.net", "adsterra.com", "hilltopads.net"
    )

    fun bloqueia(host: String?): Boolean {
        var h = host?.lowercase(Locale.ROOT) ?: return false
        while (true) {
            if (h in bloqueados) return true
            val i = h.indexOf('.')
            if (i < 0) return false
            h = h.substring(i + 1)
        }
    }

    private fun lixo(nome: String) =
        nome.startsWith("utm_") || nome == "fbclid" || nome == "gclid" || nome == "mc_eid" || nome == "igshid" || nome == "msclkid"

    /** Tira utm_*, fbclid, gclid... do endereço (o Vela também faz isso). */
    fun limpa(url: String): String {
        return try {
            val u = Uri.parse(url)
            if (!u.isHierarchical || u.queryParameterNames.none { lixo(it) }) return url
            val b = u.buildUpon().clearQuery()
            for (n in u.queryParameterNames) if (!lixo(n)) for (v in u.getQueryParameters(n)) b.appendQueryParameter(n, v)
            b.build().toString()
        } catch (_: Exception) {
            url
        }
    }

    /** Esconde os quadros de anúncio que passaram (CSS cosmético). */
    const val JS_COSMETICO = """(function(){if(window.__jvs)return;window.__jvs=1;var s=document.createElement('style');s.textContent='ins.adsbygoogle,.adsbygoogle,[id^="google_ads_iframe"],iframe[src*="doubleclick.net"],iframe[src*="googlesyndication"]{display:none!important}';(document.head||document.documentElement).appendChild(s)})();"""
}

// ============================== abas, janelas e estado ==============================

open class NavPagina {
    var url by mutableStateOf("")
    var titulo by mutableStateOf("Nova aba")
    var progresso by mutableIntStateOf(100)
    var voltar by mutableStateOf(false)
    var avancar by mutableStateOf(false)
    var bloqueados by mutableIntStateOf(0)
}

/** Aba: só a aba da frente tem WebView; as outras "dormem" (só o histórico e a rolagem ficam guardados). */
class NavAba(val id: Long) : NavPagina() {
    var estado: Bundle? = null
}

/** Janela flutuante de site: arrasta pelo título, redimensiona pelo canto, toca e usa o site normalmente. */
class NavJanela(val id: Long, val web: WebView) : NavPagina() {
    var x by mutableFloatStateOf(24f)
    var y by mutableFloatStateOf(120f)
    var largura by mutableFloatStateOf(300f)
    var altura by mutableFloatStateOf(380f)
    var z by mutableIntStateOf(0)
}

enum class NavPainel { NENHUM, MENU, ABAS, FAVORITOS, HISTORICO, DOWNLOADS }

class NavDownload(val id: Long, val nome: String, val status: Int, val feito: Long, val total: Long)

class NavState(val ctx: Context, private val aviso: (String, String) -> Unit) {
    companion object {
        const val MAX_ABAS = 6
        const val MAX_JANELAS = 3
        private const val UA_PC =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        val MOTORES = listOf("Google", "DuckDuckGo", "Wikipedia", "Brave")
        private val BUSCA = listOf(
            "https://www.google.com/search?q=", "https://duckduckgo.com/?q=",
            "https://pt.wikipedia.org/w/index.php?search=", "https://search.brave.com/search?q="
        )
    }

    private val main = Handler(Looper.getMainLooper())
    private var ids = 1L
    private var zTop = 1

    var open by mutableStateOf(false)
    val abas = mutableStateListOf<NavAba>()
    var ativa by mutableIntStateOf(0)
    val janelas = mutableStateListOf<NavJanela>()
    var painel by mutableStateOf(NavPainel.NENHUM)
    var linkMenu by mutableStateOf<String?>(null)
    var favVersao by mutableIntStateOf(0)
    var web: WebView? = null          // WebView da aba da frente (só existe com a tela aberta)

    var motor by mutableIntStateOf(NavStore.inteiro(ctx, "motor", 0).coerceIn(0, 3))
    var desktop by mutableStateOf(NavStore.inteiro(ctx, "desktop", 0) == 1)
    var escudos by mutableIntStateOf(NavStore.inteiro(ctx, "escudos", 1))
    var anonimo by mutableStateOf(false)

    init { abas.add(NavAba(ids++)) }

    val abaAtiva: NavAba get() = abas[ativa.coerceIn(0, abas.lastIndex)]

    fun frente(): Int = ++zTop

    // ---------- endereços ----------

    fun ehEndereco(t: String): Boolean {
        val s = t.trim()
        if (s.contains(' ') || s.isEmpty()) return false
        return s.startsWith("http://") || s.startsWith("https://") || s.contains('.')
    }

    fun resolver(texto: String): String {
        val t = texto.trim()
        return when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            ehEndereco(t) -> "https://$t"
            else -> BUSCA[motor] + URLEncoder.encode(t, "UTF-8")
        }
    }

    fun ir(texto: String) {
        val u = resolver(texto)
        val aba = abaAtiva
        aba.url = u
        aba.estado = null
        painel = NavPainel.NENHUM
        web?.loadUrl(u)       // sem WebView ainda (página inicial): a fábrica carrega aba.url ao criar
    }

    fun abrir(url: String? = null) {
        open = true
        if (!url.isNullOrBlank()) ir(url)
    }

    fun fechar() {
        open = false
        painel = NavPainel.NENHUM
        linkMenu = null
        if (anonimo) {   // modo anônimo: ao sair, apaga cookies, cache e dados dos sites
            try {
                CookieManager.getInstance().removeAllCookies(null)
                WebStorage.getInstance().deleteAllData()
                web?.clearCache(true)
            } catch (_: Exception) {
            }
        }
    }

    // ---------- abas ----------

    fun novaAba(url: String? = null): Boolean {
        if (abas.size >= MAX_ABAS) {
            aviso("Abas cheias", "Feche uma aba (máximo $MAX_ABAS, para poupar memória).")
            return false
        }
        abas.add(NavAba(ids++))
        ativa = abas.lastIndex
        painel = NavPainel.NENHUM
        if (!url.isNullOrBlank()) ir(url)
        return true
    }

    fun trocarAba(i: Int) {
        if (i in abas.indices) ativa = i
        painel = NavPainel.NENHUM
    }

    fun fecharAba(i: Int) {
        if (i !in abas.indices) return
        if (abas.size == 1) {
            val a = abas[0]
            a.url = ""; a.titulo = "Nova aba"; a.estado = null
            return
        }
        abas.removeAt(i)
        if (i < ativa) ativa-- else if (ativa > abas.lastIndex) ativa = abas.lastIndex
    }

    /** Aba vai dormir: guarda histórico e rolagem e solta o WebView (libera a RAM). */
    fun dormir(aba: NavAba, w: WebView) {
        try {
            if (aba.url.isNotEmpty()) aba.estado = Bundle().also { w.saveState(it) }
            if (web === w) web = null
            w.stopLoading()
            w.removeAllViews()
            w.destroy()
        } catch (_: Exception) {
        }
    }

    // ---------- WebView ----------

    private fun uaPadrao(): String =
        try { WebSettings.getDefaultUserAgent(ctx).replace("; wv", "") } catch (_: Exception) { UA_PC }

    private fun ua(): String = if (desktop) UA_PC else uaPadrao()

    fun trocarVersao() {
        desktop = !desktop
        NavStore.setInteiro(ctx, "desktop", if (desktop) 1 else 0)
        web?.let { it.settings.userAgentString = ua(); it.settings.loadWithOverviewMode = desktop; it.reload() }
        painel = NavPainel.NENHUM
    }

    fun trocarEscudos() {
        escudos = if (escudos == 0) 1 else 0
        NavStore.setInteiro(ctx, "escudos", escudos)
        web?.reload()
        painel = NavPainel.NENHUM
    }

    fun trocarMotor() {
        motor = (motor + 1) % MOTORES.size
        NavStore.setInteiro(ctx, "motor", motor)
    }

    fun liberarMemoria() {
        try { web?.clearCache(true) } catch (_: Exception) {}
        System.gc()
        painel = NavPainel.NENHUM
        aviso("Memória", "Cache do navegador limpo.")
    }

    fun alternarFavorito() {
        val a = abaAtiva
        if (a.url.isBlank()) return
        val agora = NavStore.alternarFavorito(ctx, a.url, a.titulo)
        favVersao++
        aviso(if (agora) "Favorito salvo" else "Favorito removido", a.titulo)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configurar(w: WebView, p: NavPagina) {
        w.setBackgroundColor(android.graphics.Color.BLACK)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = desktop
            userAgentString = ua()
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
        w.setDownloadListener { url, userAgent, contentDisposition, mime, _ -> baixar(url, userAgent, contentDisposition, mime) }
        w.setOnLongClickListener { v ->
            val h = (v as WebView).hitTestResult
            val e = h.extra
            if ((h.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || h.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) &&
                e != null && e.startsWith("http")
            ) { linkMenu = e; true } else false
        }
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url.toString()
                when (request.url.scheme?.lowercase(Locale.ROOT)) {
                    "http", "https" -> {
                        if (request.isForMainFrame && escudos > 0) {
                            val l = NavEscudos.limpa(u)
                            if (l != u) { view.loadUrl(l); return true }
                        }
                        return false
                    }
                    "about", "blob", "data", "javascript" -> return false
                    "file", "content" -> return true
                    else -> {
                        // whatsapp:, market:, intent:, tel:, mailto:... só abre o app se você tocou (anúncio não abre app sozinho)
                        if (request.hasGesture()) abrirApp(u)
                        return true
                    }
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (escudos > 0 && !request.isForMainFrame && NavEscudos.bloqueia(request.url.host)) {
                    p.bloqueados++
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                p.url = url
                p.progresso = 0
                p.bloqueados = 0
            }

            override fun onPageFinished(view: WebView, url: String) {
                p.url = url
                p.progresso = 100
                p.voltar = view.canGoBack()
                p.avancar = view.canGoForward()
                val t = view.title.orEmpty().ifBlank { Uri.parse(url).host.orEmpty() }
                p.titulo = t
                if (escudos > 0) view.evaluateJavascript(NavEscudos.JS_COSMETICO, null)
                if (!anonimo && url.startsWith("http")) NavStore.addHistorico(ctx, url, t)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                p.url = url
                p.voltar = view.canGoBack()
                p.avancar = view.canGoForward()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                val d = error.description?.toString().orEmpty()
                val dica = if (d.contains("CLEARTEXT")) "Este site não usa HTTPS e o Jarvis bloqueia por segurança." else ""
                val html = "<html><body style='background:#050B14;color:#E6F7FF;font-family:sans-serif;padding:24px'>" +
                    "<h3 style='color:#22D3EE'>Não consegui abrir</h3><p>${TextUtils.htmlEncode(request.url.toString())}</p>" +
                    "<p>${TextUtils.htmlEncode(d)}</p><p>$dica</p></body></html>"
                view.loadDataWithBaseURL(request.url.toString(), html, "text/html", "utf-8", null)
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                p.progresso = newProgress
            }

            override fun onReceivedTitle(view: WebView, title: String) {
                p.titulo = title
            }

            // site pediu uma janela nova (window.open / target=_blank): vira janela flutuante que você mexe
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                if (!isUserGesture) return false            // pop-up automático de anúncio: bloqueado
                val j = criarJanela()
                val t = resultMsg.obj as WebView.WebViewTransport
                t.webView = j.web
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                janelas.firstOrNull { it.web === window }?.let { fecharJanela(it) }
            }
        }
    }

    fun criarWeb(aba: NavAba): WebView {
        val w = WebView(ctx)
        configurar(w, aba)
        web = w
        val st = aba.estado
        if (st != null) w.restoreState(st) else if (aba.url.isNotEmpty()) w.loadUrl(aba.url)
        return w
    }

    // ---------- janelas flutuantes ----------

    private fun criarJanela(): NavJanela {
        while (janelas.size >= MAX_JANELAS) fecharJanela(janelas.first())
        val w = WebView(ctx)
        val j = NavJanela(ids++, w)
        configurar(w, j)
        val n = janelas.size
        j.x = 20f + 26f * n
        j.y = 110f + 26f * n
        j.z = frente()
        janelas.add(j)
        return j
    }

    fun abrirJanela(texto: String? = null): NavJanela {
        val j = criarJanela()
        if (!texto.isNullOrBlank()) j.web.loadUrl(resolver(texto))
        return j
    }

    fun fecharJanela(j: NavJanela) {
        janelas.remove(j)
        // destrói um instante depois: a tela ainda está soltando a view
        main.postDelayed({
            try { j.web.stopLoading(); j.web.removeAllViews(); j.web.destroy() } catch (_: Exception) {}
        }, 400)
    }

    fun fecharJanelas() {
        janelas.toList().forEach { fecharJanela(it) }
    }

    fun janelaParaAba(j: NavJanela) {
        val u = j.url
        fecharJanela(j)
        open = true
        if (u.isNotBlank()) novaAba(u) else novaAba()
    }

    fun paginaParaJanela() {
        val u = abaAtiva.url
        painel = NavPainel.NENHUM
        if (u.isBlank()) aviso("Janela", "Abra uma página primeiro.") else abrirJanela(u)
    }

    // ---------- abrir apps ----------

    /** Abre o app de um link de app (whatsapp:, market:, tel:, intent:...). Devolve true se abriu. */
    fun abrirApp(url: String): Boolean {
        return try {
            val i = if (url.startsWith("intent:")) Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            else Intent(Intent.ACTION_VIEW, Uri.parse(url))
            i.addCategory(Intent.CATEGORY_BROWSABLE)
            i.component = null            // o site não pode apontar para uma tela específica de outro app
            i.selector = null
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            true
        } catch (_: ActivityNotFoundException) {
            val fb = try { Intent.parseUri(url, Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url") } catch (_: Exception) { null }
            if (fb != null && fb.startsWith("http")) { web?.loadUrl(fb); true }
            else { aviso("App não instalado", "Não achei um app para abrir esse link."); false }
        } catch (_: Exception) {
            false
        }
    }

    /** Pacote do app (que não seja navegador) que abre este endereço, ou null. */
    @Suppress("DEPRECATION")
    private fun appParaUrl(url: String): String? {
        return try {
            val pm = ctx.packageManager
            fun pacotes(u: String) = pm.queryIntentActivities(
                Intent(Intent.ACTION_VIEW, Uri.parse(u)).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.MATCH_ALL
            ).map { it.activityInfo.packageName }
            val navegadores = pacotes("https://www.example.com").toSet()
            pacotes(url).firstOrNull { it !in navegadores && it != ctx.packageName }
        } catch (_: Exception) {
            null
        }
    }

    fun abrirNoApp(url: String = abaAtiva.url): Boolean {
        painel = NavPainel.NENHUM
        if (url.isBlank()) { aviso("Abrir no app", "Abra uma página primeiro."); return false }
        val pkg = appParaUrl(url)
        if (pkg == null) { aviso("Abrir no app", "Nenhum app instalado abre este site."); return false }
        return try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            aviso("Abrir no app", "Não consegui abrir o app."); false
        }
    }

    // ---------- downloads ----------

    private fun dm() = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun baixar(url: String, userAgent: String?, contentDisposition: String?, mime: String?) {
        if (!url.startsWith("http")) {
            aviso("Download", "Este tipo de download (blob/data) ainda não é suportado.")
            return
        }
        try {
            val nome = URLUtil.guessFileName(url, contentDisposition, mime)
            val req = DownloadManager.Request(Uri.parse(url))
            req.setTitle(nome)
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            if (!mime.isNullOrEmpty()) req.setMimeType(mime)
            CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
            if (!userAgent.isNullOrEmpty()) req.addRequestHeader("User-Agent", userAgent)
            // Android 10+: pasta pública Downloads sem pedir permissão; antes disso, pasta do app (também sem permissão)
            if (Build.VERSION.SDK_INT >= 29) req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, nome)
            else req.setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_DOWNLOADS, nome)
            NavStore.addDownload(ctx, dm().enqueue(req))
            aviso("Download iniciado", nome)
        } catch (e: Exception) {
            aviso("Download falhou", e.message ?: url)
        }
    }

    fun listarDownloads(): List<NavDownload> {
        val ids = NavStore.downloads(ctx)
        if (ids.isEmpty()) return emptyList()
        val out = mutableListOf<NavDownload>()
        try {
            dm().query(DownloadManager.Query().setFilterById(*ids.toLongArray()))?.use { c ->
                val iId = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
                val iTit = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)
                val iSt = c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                val iFeito = c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val iTot = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                while (c.moveToNext()) {
                    out.add(NavDownload(c.getLong(iId), c.getString(iTit).orEmpty(), c.getInt(iSt), c.getLong(iFeito), c.getLong(iTot)))
                }
            }
        } catch (_: Exception) {
        }
        return out.sortedByDescending { it.id }
    }

    fun abrirDownload(id: Long) {
        try {
            val uri = dm().getUriForDownloadedFile(id)
            if (uri == null) { aviso("Download", "Arquivo não encontrado."); return }
            val mime = dm().getMimeTypeForDownloadedFile(id) ?: "*/*"
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: ActivityNotFoundException) {
            aviso("Download", "Nenhum app abre esse tipo de arquivo.")
        } catch (_: Exception) {
            aviso("Download", "Não consegui abrir o arquivo.")
        }
    }

    fun cancelarDownload(id: Long) {
        try { dm().remove(id) } catch (_: Exception) {}
    }

    fun abrirPastaDownloads() {
        try {
            ctx.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }

    // aviso de "download concluído" mesmo com a tela do navegador fechada
    private val receptor = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val id = i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id < 0 || id !in NavStore.downloads(ctx)) return
            val d = listarDownloads().firstOrNull { it.id == id } ?: return
            when (d.status) {
                DownloadManager.STATUS_SUCCESSFUL -> aviso("Download concluído", d.nome)
                DownloadManager.STATUS_FAILED -> aviso("Download falhou", d.nome)
            }
        }
    }
    private var registrado = false

    fun registrarReceptor() {
        if (registrado) return
        val f = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receptor, f, Context.RECEIVER_EXPORTED) else ctx.registerReceiver(receptor, f)
        registrado = true
    }

    fun removerReceptor() {
        if (!registrado) return
        try { ctx.unregisterReceiver(receptor) } catch (_: Exception) {}
        registrado = false
    }

    fun copiar(texto: String) {
        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("link", texto))
        aviso("Copiado", texto)
    }

    // ---------- voz ----------

    /** Executa um comando falado e devolve a frase que o Jarvis diz. */
    fun executar(c: NavComando): String {
        val t = Personality.ADDRESS
        return when (c.tipo) {
            NavTipo.ABRIR -> { abrir(); "Navegador aberto, $t." }
            NavTipo.FECHAR -> { fechar(); "Navegador fechado, $t." }
            NavTipo.IR -> {
                abrir(c.arg)
                if (ehEndereco(c.arg)) "Abrindo ${c.arg.removePrefix("www.")}, $t." else "Pesquisando ${c.arg}, $t."
            }
            NavTipo.JANELA -> { abrirJanela(c.arg); "Abrindo ${c.arg.removePrefix("www.")} numa janela flutuante, $t." }
            NavTipo.FECHAR_JANELAS -> { fecharJanelas(); "Janelas de sites fechadas, $t." }
            NavTipo.DOWNLOADS -> { open = true; painel = NavPainel.DOWNLOADS; "Seus downloads, $t." }
            NavTipo.FAVORITOS -> { open = true; painel = NavPainel.FAVORITOS; "Seus favoritos, $t." }
            NavTipo.HISTORICO -> { open = true; painel = NavPainel.HISTORICO; "Seu histórico, $t." }
        }
    }
}

// ============================== comandos de voz ==============================

enum class NavTipo { ABRIR, FECHAR, IR, JANELA, FECHAR_JANELAS, DOWNLOADS, FAVORITOS, HISTORICO }

class NavComando(val tipo: NavTipo, val arg: String = "")

/**
 * "abrir o navegador", "abrir youtube.com", "abrir o site do github", "pesquisar gatos no navegador",
 * "abrir github.com numa janela", "meus downloads", "fechar o navegador". Só texto, resolvido na hora.
 * "Abrir WhatsApp" (nome de app) continua nas ferramentas do celular: não passa por aqui.
 */
object NavCmd {
    private fun norm(s: String) =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace(Regex("[?!,;:]"), " ").replace(Regex("\\s+"), " ").trim().replace(" ponto ", ".")

    private val dominio = Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)*\\.(com|net|org|io|br|gov|edu|app|dev|tv|me|co|info|ai)(/\\S*)?$")

    private fun limpa(a: String): String {
        val t = a.replace(Regex("^(o |a |os |as |um |uma )"), "")
            .replace(Regex("^(site|pagina web|pagina) (d[oae]s? )?"), "").trim()
        val junto = t.replace(" ", "")
        return if (dominio.matches(junto)) junto else t
    }

    fun parse(spoken: String): NavComando? {
        val n = norm(spoken)
        if (Regex("\\b(fech\\w*|sair d\\w+|desligar) (o |do )?navegador\\b").containsMatchIn(n)) return NavComando(NavTipo.FECHAR)
        if (Regex("\\bfech\\w* (as |todas as )?janelas? (flutuantes?|d[oe]s? (sites?|navegador))\\b").containsMatchIn(n)) return NavComando(NavTipo.FECHAR_JANELAS)
        if (Regex("\\b(abr\\w+|inici\\w+|lig\\w+|mostr\\w+) (o )?navegador\\b").containsMatchIn(n)) return NavComando(NavTipo.ABRIR)
        if (Regex("\\b(abr\\w+|mostr\\w+|ver|meus|minhas) (os |as )?downloads?\\b").containsMatchIn(n)) return NavComando(NavTipo.DOWNLOADS)
        if (Regex("\\b(abr\\w+|mostr\\w+|ver|meus) (os )?favoritos\\b").containsMatchIn(n)) return NavComando(NavTipo.FAVORITOS)
        if (Regex("\\bhistorico d\\w+ navegador\\b").containsMatchIn(n)) return NavComando(NavTipo.HISTORICO)
        Regex("\\b(?:abr\\w+|mostr\\w+) (.+?) (?:em|numa|na) (?:uma )?janela(?: flutuante)?\\b").find(n)?.let {
            val a = limpa(it.groupValues[1])
            if (a.isNotBlank()) return NavComando(NavTipo.JANELA, chute(a))
        }
        Regex("\\b(?:pesquis\\w+|busc\\w+|procur\\w+) (.+) (?:no|pelo) navegador\\b").find(n)?.let {
            return NavComando(NavTipo.IR, it.groupValues[1].trim())
        }
        Regex("\\b(?:abr\\w+|acess\\w+|ir para|va para|vai para|entr\\w+ (?:no|na)|naveg\\w+ (?:para|em)) (.+)$").find(n)?.let {
            var a = it.groupValues[1]
            val noNav = Regex(" (no|pelo|em) navegador$").containsMatchIn(a)
            a = a.replace(Regex(" (no|pelo|em) navegador$"), "")
            val site = Regex("^(o |a )?(site|pagina)\\b").containsMatchIn(a)
            val l = limpa(a)
            if (dominio.matches(l) || site || noNav) return NavComando(NavTipo.IR, chute(l))
        }
        return null
    }

    /** "youtube" (uma palavra só, sem ponto) vira www.youtube.com; frases ficam como busca. */
    private fun chute(a: String): String =
        if (dominio.matches(a) || a.contains(' ') || a.contains('.')) a else "www.$a.com"
}

// ============================== telas ==============================

private val NavFundo = Color(0xFF050B14)
private val NavCorpo = Color(0xF2061826)
private val NavBarra = Color(0xFF10223A)
private val NavLinha = Color(0xFF19D9FF)
private val NavTexto = Color(0xFFE6F7FF)
private val NavSuave = Color(0xFF8FB4C8)

@Composable
private fun NavBotao(texto: String, ativo: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    BasicText(
        texto,
        style = TextStyle(
            color = if (ativo) Color.White else Color(0x55FFFFFF), fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center
        ),
        modifier = modifier.clickable(enabled = ativo) { onClick() }.padding(horizontal = 12.dp, vertical = 10.dp)
    )
}

@Composable
private fun NavTitulo(texto: String, nav: NavState) {
    Row(Modifier.fillMaxWidth().background(NavBarra).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(texto, style = TextStyle(color = NavLinha, fontSize = 12.sp, fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
        NavBotao("✕") { nav.painel = NavPainel.NENHUM }
    }
}

@Composable
private fun NavItem(titulo: String, sub: String = "", destaque: Boolean = false, direita: String = "", onDireita: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(start = 14.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            BasicText(
                titulo, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = if (destaque) NavLinha else NavTexto, fontSize = 15.sp)
            )
            if (sub.isNotEmpty()) BasicText(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = NavSuave, fontSize = 11.sp))
        }
        if (direita.isNotEmpty() && onDireita != null) NavBotao(direita, onClick = onDireita)
    }
}

/** Tela cheia do navegador por cima do Jarvis. */
@Composable
fun NavegadorTela(nav: NavState, modifier: Modifier = Modifier) {
    BackHandler(true) {
        val w = nav.web
        when {
            nav.linkMenu != null -> nav.linkMenu = null
            nav.painel != NavPainel.NENHUM -> nav.painel = NavPainel.NENHUM
            w != null && w.canGoBack() -> w.goBack()
            else -> nav.fechar()
        }
    }
    val aba = nav.abaAtiva
    Column(modifier.background(NavFundo).statusBarsPadding().navigationBarsPadding()) {
        // barra de endereço
        var campo by remember(aba.id) { mutableStateOf(TextFieldValue(aba.url)) }
        var focado by remember { mutableStateOf(false) }
        LaunchedEffect(aba.url, aba.id) { if (!focado) campo = TextFieldValue(aba.url) }
        Row(Modifier.fillMaxWidth().background(NavBarra).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            NavBotao("✕") { nav.fechar() }
            Box(
                Modifier.weight(1f).padding(vertical = 6.dp).clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFF061018)).border(1.dp, NavLinha.copy(alpha = 0.35f), RoundedCornerShape(3.dp))
                    .padding(horizontal = 10.dp, vertical = 9.dp)
            ) {
                if (campo.text.isEmpty()) BasicText("Pesquisar ou digitar endereço", style = TextStyle(color = NavSuave, fontSize = 14.sp))
                BasicTextField(
                    value = campo, onValueChange = { campo = it }, singleLine = true,
                    textStyle = TextStyle(color = NavTexto, fontSize = 14.sp),
                    cursorBrush = SolidColor(NavLinha),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, keyboardType = KeyboardType.Uri),
                    keyboardActions = KeyboardActions(onGo = { if (campo.text.isNotBlank()) nav.ir(campo.text) }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged {
                        focado = it.isFocused
                        if (it.isFocused) campo = campo.copy(selection = TextRange(0, campo.text.length))
                    }
                )
            }
            val fav = remember(aba.url, nav.favVersao) { aba.url.isNotBlank() && NavStore.ehFavorito(nav.ctx, aba.url) }
            NavBotao(if (fav) "★" else "☆", ativo = aba.url.isNotBlank()) { nav.alternarFavorito() }
        }
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (aba.progresso in 1..99) Box(Modifier.fillMaxWidth(aba.progresso / 100f).fillMaxHeight().background(NavLinha))
        }

        // conteúdo: página inicial, site ou um painel por cima
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (aba.url.isEmpty()) {
                NavHome(nav)
            } else {
                key(aba.id) {
                    AndroidView(
                        factory = { nav.criarWeb(aba) },
                        onRelease = { w -> nav.dormir(aba, w) },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            when (nav.painel) {
                NavPainel.MENU -> NavMenu(nav)
                NavPainel.ABAS -> NavAbas(nav)
                NavPainel.FAVORITOS -> NavListaSites(nav, "FAVORITOS", true)
                NavPainel.HISTORICO -> NavListaSites(nav, "HISTÓRICO", false)
                NavPainel.DOWNLOADS -> NavDownloads(nav)
                NavPainel.NENHUM -> {}
            }
            nav.linkMenu?.let { NavLinkMenu(nav, it) }
        }

        // barra de baixo
        Row(Modifier.fillMaxWidth().background(NavBarra), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            NavBotao("‹", aba.voltar) { nav.web?.goBack() }
            NavBotao("›", aba.avancar) { nav.web?.goForward() }
            NavBotao(if (aba.progresso in 1..99) "✕" else "⟳", aba.url.isNotEmpty()) {
                if (aba.progresso in 1..99) nav.web?.stopLoading() else nav.web?.reload()
            }
            NavBotao("▢ ${nav.abas.size}") { nav.painel = if (nav.painel == NavPainel.ABAS) NavPainel.NENHUM else NavPainel.ABAS }
            NavBotao("⋯") { nav.painel = if (nav.painel == NavPainel.MENU) NavPainel.NENHUM else NavPainel.MENU }
        }
    }
}

@Composable
private fun NavHome(nav: NavState) {
    val favs = remember(nav.favVersao) { NavStore.favoritos(nav.ctx).take(6) }
    val atalhos = listOf(
        NavSite("https://m.youtube.com", "YouTube"), NavSite("https://github.com", "GitHub"),
        NavSite("https://pt.wikipedia.org", "Wikipedia"), NavSite("https://www.reddit.com", "Reddit"),
        NavSite("https://www.google.com", "Google")
    )
    @Composable
    fun grade(lista: List<NavSite>) {
        lista.chunked(3).forEach { linha ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                linha.forEach { s ->
                    Box(
                        Modifier.weight(1f).aspectRatio(1.5f).clip(RoundedCornerShape(3.dp)).background(NavBarra)
                            .border(1.dp, NavLinha.copy(alpha = 0.3f), RoundedCornerShape(3.dp)).clickable { nav.ir(s.url) },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            BasicText(s.titulo.take(1).uppercase(), style = TextStyle(color = NavLinha, fontSize = 24.sp, fontWeight = FontWeight.Bold))
                            BasicText(s.titulo, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(color = NavTexto, fontSize = 11.sp),
                                modifier = Modifier.padding(horizontal = 6.dp))
                        }
                    }
                }
                repeat(3 - linha.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        BasicText("JARVIS · NAVEGADOR", style = TextStyle(color = NavLinha, fontSize = 12.sp, fontWeight = FontWeight.Bold))
        Spacer(Modifier.height(14.dp))
        grade(atalhos)
        if (favs.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            BasicText("FAVORITOS", style = TextStyle(color = NavSuave, fontSize = 11.sp, fontWeight = FontWeight.Bold))
            Spacer(Modifier.height(8.dp))
            grade(favs)
        }
    }
}

@Composable
private fun NavMenu(nav: NavState) {
    val aba = nav.abaAtiva
    Column(Modifier.fillMaxSize().background(NavCorpo)) {
        NavTitulo("MENU", nav)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            NavItem("Nova aba") { nav.novaAba() }
            NavItem("Favoritos") { nav.painel = NavPainel.FAVORITOS }
            NavItem("Histórico") { nav.painel = NavPainel.HISTORICO }
            NavItem("Downloads") { nav.painel = NavPainel.DOWNLOADS }
            NavItem("Abrir esta página numa janela flutuante", "Arraste, redimensione e use o site por cima do Jarvis") { nav.paginaParaJanela() }
            NavItem("Abrir no app", "Se o site tiver app instalado (YouTube, Instagram...)") { nav.abrirNoApp() }
            NavItem("Versão: ${if (nav.desktop) "computador" else "celular"}", "Toque para trocar") { nav.trocarVersao() }
            NavItem(
                "Escudos: ${if (nav.escudos > 0) "ligados" else "desligados"}",
                "Bloqueia anúncios e rastreadores · ${aba.bloqueados} nesta página"
            ) { nav.trocarEscudos() }
            NavItem("Buscador: ${NavState.MOTORES[nav.motor]}", "Toque para trocar") { nav.trocarMotor() }
            NavItem(
                "Modo anônimo: ${if (nav.anonimo) "ligado" else "desligado"}",
                "Sem histórico; ao fechar o navegador apaga cookies e cache"
            ) { nav.anonimo = !nav.anonimo }
            NavItem("Liberar memória", "Limpa o cache do navegador") { nav.liberarMemoria() }
            NavItem("Limpar histórico") { NavStore.limparHistorico(nav.ctx); nav.painel = NavPainel.NENHUM }
        }
    }
}

@Composable
private fun NavAbas(nav: NavState) {
    Column(Modifier.fillMaxSize().background(NavCorpo)) {
        NavTitulo("ABAS (${nav.abas.size}/${NavState.MAX_ABAS})", nav)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            nav.abas.forEachIndexed { i, a ->
                NavItem(
                    a.titulo.ifBlank { "Nova aba" }, a.url.ifBlank { "página inicial" },
                    destaque = i == nav.ativa, direita = "✕", onDireita = { nav.fecharAba(i) }
                ) { nav.trocarAba(i) }
            }
        }
        NavItem("+ Nova aba", destaque = true) { nav.novaAba() }
    }
}

@Composable
private fun NavListaSites(nav: NavState, titulo: String, favoritos: Boolean) {
    var lista by remember(nav.favVersao) { mutableStateOf(if (favoritos) NavStore.favoritos(nav.ctx) else NavStore.historico(nav.ctx)) }
    Column(Modifier.fillMaxSize().background(NavCorpo)) {
        NavTitulo(titulo, nav)
        if (lista.isEmpty()) {
            BasicText("Nada por aqui ainda.", style = TextStyle(color = NavSuave, fontSize = 14.sp), modifier = Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.weight(1f)) {
            items(lista) { s ->
                NavItem(
                    s.titulo, s.url,
                    direita = if (favoritos) "✕" else "",
                    onDireita = if (favoritos) ({
                        NavStore.alternarFavorito(nav.ctx, s.url, s.titulo)
                        lista = NavStore.favoritos(nav.ctx)
                        nav.favVersao++
                    }) else null
                ) { nav.ir(s.url) }
            }
        }
    }
}

private fun tamanho(b: Long): String = when {
    b >= 1_048_576L -> "%.1f MB".format(Locale.US, b / 1_048_576.0)
    b >= 1024L -> "${b / 1024} KB"
    else -> "$b B"
}

@Composable
private fun NavDownloads(nav: NavState) {
    var itens by remember { mutableStateOf(nav.listarDownloads()) }
    // atualiza o progresso enquanto a lista estiver aberta
    LaunchedEffect(Unit) {
        while (true) {
            itens = nav.listarDownloads()
            delay(1000)
        }
    }
    Column(Modifier.fillMaxSize().background(NavCorpo)) {
        NavTitulo("DOWNLOADS", nav)
        if (itens.isEmpty()) {
            BasicText("Nenhum download ainda. Toque num arquivo do site para baixar.", style = TextStyle(color = NavSuave, fontSize = 14.sp), modifier = Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.weight(1f)) {
            items(itens) { d ->
                val estado = when (d.status) {
                    DownloadManager.STATUS_SUCCESSFUL -> "Concluído · ${tamanho(d.total)} · toque para abrir"
                    DownloadManager.STATUS_FAILED -> "Falhou"
                    DownloadManager.STATUS_PAUSED -> "Pausado"
                    DownloadManager.STATUS_PENDING -> "Na fila"
                    else -> if (d.total > 0) "Baixando ${tamanho(d.feito)} de ${tamanho(d.total)} (${(d.feito * 100 / d.total)}%)" else "Baixando ${tamanho(d.feito)}"
                }
                val rodando = d.status == DownloadManager.STATUS_RUNNING || d.status == DownloadManager.STATUS_PENDING
                NavItem(
                    d.nome, estado, destaque = d.status == DownloadManager.STATUS_SUCCESSFUL,
                    direita = "✕", onDireita = { nav.cancelarDownload(d.id); itens = nav.listarDownloads() }
                ) { if (d.status == DownloadManager.STATUS_SUCCESSFUL) nav.abrirDownload(d.id) else if (!rodando) Unit }
            }
        }
        NavItem("Abrir a pasta Downloads", destaque = true) { nav.abrirPastaDownloads() }
    }
}

@Composable
private fun NavLinkMenu(nav: NavState, url: String) {
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable { nav.linkMenu = null }, contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(24.dp).clip(RoundedCornerShape(4.dp)).background(NavBarra)
                .border(1.dp, NavLinha.copy(alpha = 0.5f), RoundedCornerShape(4.dp)).clickable { }
        ) {
            BasicText(url, maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(color = NavSuave, fontSize = 11.sp), modifier = Modifier.padding(14.dp))
            NavItem("Abrir em nova aba") { nav.linkMenu = null; nav.novaAba(url) }
            NavItem("Abrir em janela flutuante") { nav.linkMenu = null; nav.abrirJanela(url) }
            NavItem("Abrir no app") { nav.linkMenu = null; nav.abrirNoApp(url) }
            NavItem("Baixar") { nav.linkMenu = null; nav.baixar(url, null, null, null) }
            NavItem("Copiar link") { nav.linkMenu = null; nav.copiar(url) }
        }
    }
}

/**
 * Janelas flutuantes dos sites. Ficam por cima do Jarvis mesmo com a tela cheia do navegador fechada.
 * Também registra o aviso de "download concluído".
 */
@Composable
fun NavJanelas(nav: NavState) {
    DisposableEffect(Unit) {
        nav.registrarReceptor()
        onDispose { nav.removerReceptor() }
    }
    val cfg = LocalConfiguration.current
    nav.janelas.toList().forEach { j ->
        key(j.id) { NavJanelaSite(nav, j, cfg.screenWidthDp.toFloat(), cfg.screenHeightDp.toFloat()) }
    }
}

@Composable
private fun NavJanelaSite(nav: NavState, j: NavJanela, telaL: Float, telaA: Float) {
    val dens = LocalDensity.current.density
    val shape = RoundedCornerShape(3.dp)
    val host = remember(j.url) { Uri.parse(j.url).host.orEmpty().removePrefix("www.") }
    Column(
        Modifier
            .zIndex(j.z.toFloat())
            .offset { IntOffset((j.x * dens).roundToInt(), (j.y * dens).roundToInt()) }
            .width(j.largura.dp).height(j.altura.dp)
            .clip(shape).background(NavCorpo)
            .border(1.dp, NavLinha.copy(alpha = 0.45f), shape)
    ) {
        // título: arrastar mexe a janela
        Row(
            Modifier.fillMaxWidth().background(NavBarra)
                .pointerInput(j) {
                    detectDragGestures(onDragStart = { j.z = nav.frente() }) { change, d ->
                        change.consume()
                        j.x = (j.x + d.x / dens).coerceIn(-j.largura + 70f, telaL - 70f)
                        j.y = (j.y + d.y / dens).coerceIn(0f, telaA - 44f)
                    }
                }
                .padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicText(
                if (j.titulo.isBlank() || j.titulo == "Nova aba") host.ifBlank { "Janela" } else j.titulo,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.weight(1f)
            )
            NavBotao("⤢") { nav.janelaParaAba(j) }
            NavBotao("✕") { nav.fecharJanela(j) }
        }
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (j.progresso in 1..99) Box(Modifier.fillMaxWidth(j.progresso / 100f).fillMaxHeight().background(NavLinha))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(factory = { j.web }, modifier = Modifier.fillMaxSize())
        }
        // canto para redimensionar
        Row(
            Modifier.fillMaxWidth().background(NavBarra).height(22.dp)
                .pointerInput(j) {
                    detectDragGestures(onDragStart = { j.z = nav.frente() }) { change, d ->
                        change.consume()
                        j.largura = (j.largura + d.x / dens).coerceIn(180f, telaL)
                        j.altura = (j.altura + d.y / dens).coerceIn(160f, telaA - 40f)
                    }
                },
            horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically
        ) {
            BasicText("◢  arraste", style = TextStyle(color = NavLinha, fontSize = 10.sp), modifier = Modifier.padding(end = 8.dp))
        }
    }
}
