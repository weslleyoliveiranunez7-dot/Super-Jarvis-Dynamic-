package com.jarvis.mobile

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/** O que o robô está fazendo no pop-up. [js] é o nome que a página do robô entende. */
enum class RoboModo(val js: String, val titulo: String) {
    PROGRAMAR("programar", "programando"),
    PESQUISAR("pesquisar", "pesquisando"),
    PRODUZIR("produzir", "produzindo")
}

/** Um pedido que o robô vai "trabalhar": o tipo e o assunto que aparece na tela do monitor dele. */
class RoboPedido(val modo: RoboModo, val texto: String)

/**
 * Decide, só pela frase falada, se o pedido merece o pop-up do robô (programar, escrever, pesquisar).
 * Comandos do celular (timer, lanterna, abrir app...) não abrem o robô. Sem internet e sem Gemini: é só texto.
 */
object RoboTask {
    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace("-", " ")

    private val fazer = Regex("\\b(cria\\w*|faz|fazer|fazendo|monta\\w*|gera\\w*|escrev\\w*|redij\\w*|redig\\w*|prepar\\w*|produz\\w*|elabor\\w*|desenvolv\\w*|codifica\\w*)\\b")
    // palavras que já significam programar; "código", "script" etc. só valem junto de um verbo de criar (evita "código de barras")
    private val programa = Regex("\\b(programar|programe|programando|programador|kotlin|python|javascript|compil\\w*|debug\\w*)\\b")
    private val codigo = Regex("\\b(codigo|script|html|css|funcao|algoritmo|bug)\\b")
    private val sistema = Regex("\\b(app|aplicativo|site|pagina web|sistema|bot|jogo|api|extensao)\\b")
    private val documento = Regex("\\b(texto|e mail|email|carta|resumo|relatorio|roteiro|poema|artigo|redacao|apresentacao|plano|discurso|historia|mensagem longa)\\b")
    private val pesquisa = Regex("\\b(pesquis\\w*|investig\\w*|descobr\\w*|estud\\w+ sobre|procur\\w+ (sobre|informac\\w+))\\b")
    // frases que outras partes do Jarvis já resolvem sozinhas: não abrem o robô
    private val ferramenta = Regex("\\b(google|youtube|obsidian|agenda|tela|notificac\\w*|timer|alarme|lanterna|volume|brilho)\\b")

    /** Limpa a frase para caber na tela do robô: sem "Jarvis", sem pontuação, no máximo 60 letras. */
    private fun assunto(original: String): String {
        val t = original.replace(Regex("(?i)\\b(jarvis|jarves|garvis|javis)\\b"), " ")
            .replace(Regex("[?!.,;:]"), " ").replace(Regex("\\s+"), " ").trim()
        return t.replaceFirstChar { it.uppercase() }.take(60).trim()
    }

    /** "abrir a casa do robô" / "fechar a casa do robô" (também "ver o robô"): liga ou desliga o widget da casa. */
    fun casaCmd(spoken: String): String? {
        val n = norm(spoken)
        val pediu = Regex("\\b(casa|quarto) do robo\\b").containsMatchIn(n) ||
            Regex("\\b(ver|mostrar|mostra|abrir|abre|fechar|fecha|esconde\\w*) (o )?robo\\b").containsMatchIn(n)
        if (!pediu) return null
        return if (Regex("\\b(fechar|fecha|esconde\\w*|sumir|some|tirar|tira)\\b").containsMatchIn(n)) "fechar" else "abrir"
    }

    fun detect(spoken: String): RoboPedido? {
        val n = norm(spoken)
        val texto = assunto(spoken)
        if (texto.split(" ").size < 3) return null          // "investigue" sozinho não é um pedido ainda
        val modo = when {
            programa.containsMatchIn(n) ||
                (fazer.containsMatchIn(n) && (sistema.containsMatchIn(n) || codigo.containsMatchIn(n))) -> RoboModo.PROGRAMAR
            fazer.containsMatchIn(n) && documento.containsMatchIn(n) -> RoboModo.PRODUZIR
            Regex("\\bresum\\w*").containsMatchIn(n) && !ferramenta.containsMatchIn(n) && !n.contains("pagina") -> RoboModo.PRODUZIR
            pesquisa.containsMatchIn(n) && !ferramenta.containsMatchIn(n) -> RoboModo.PESQUISAR
            else -> null
        } ?: return null
        return RoboPedido(modo, texto)
    }
}

object RoboCam {
    private const val HOST = "appassets.androidplatform.net"
    /** Depois disto o robô termina o serviço (comemora) e o pop-up fecha logo em seguida. */
    const val PRONTO_MS = 30_000L
    const val FIM_MS = 38_000L

    /** Widget da casa do robô: a rotina normal dele, vista de cima, só para assistir. */
    fun urlCasa(): String = "https://$HOST/robo/index.html?casa"

    fun url(p: RoboPedido): String =
        "https://$HOST/robo/index.html?jarvis&modo=${p.modo.js}&texto=${URLEncoder.encode(p.texto, "UTF-8")}"

    /** Entrega os arquivos da pasta assets/robo/ como se fossem um site (a página usa módulos JS, que o file:// não deixa abrir). */
    private fun asset(ctx: Context, request: WebResourceRequest): WebResourceResponse? {
        val u = request.url
        if (u.host != HOST) return null
        val path = u.path.orEmpty().removePrefix("/")
        if (!path.startsWith("robo/") || path.contains("..")) return erro()
        val mime = when (path.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "html" -> "text/html"
            "js", "mjs" -> "text/javascript"
            "json" -> "application/json"
            "css" -> "text/css"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "application/octet-stream"
        }
        return try {
            WebResourceResponse(mime, "utf-8", ctx.assets.open(path))
        } catch (_: Exception) {
            erro()   // ex.: three.module.min.js local não existe: a página cai para a internet
        }
    }

    private fun erro() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    @SuppressLint("SetJavaScriptEnabled")
    fun criar(ctx: Context, pedido: RoboPedido): WebView = abrir(ctx, url(pedido))

    @SuppressLint("SetJavaScriptEnabled")
    fun abrir(ctx: Context, endereco: String): WebView = WebView(ctx).apply {
        setBackgroundColor(android.graphics.Color.BLACK)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        // o pop-up é só para assistir: tocar nele não mexe no robô
        setOnTouchListener { _, _ -> true }
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = asset(ctx, request)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.url.host != HOST
        }
        loadUrl(endereco)
    }

    /** Troca o trabalho do robô sem recarregar a página (um pedido novo com o pop-up ainda aberto). */
    fun trocar(web: WebView, p: RoboPedido) {
        web.evaluateJavascript("window.jarvis&&window.jarvis.tarefa(${JSONObject.quote(p.modo.js)},${JSONObject.quote(p.texto)})", null)
    }

    fun pronto(web: WebView) {
        web.evaluateJavascript("window.jarvis&&window.jarvis.pronto()", null)
    }

    fun encerrar(web: WebView) {
        web.stopLoading()
        web.loadUrl("about:blank")
        web.removeAllViews()
        web.destroy()
    }
}

private val RoboBody = Color(0xE6061826)
private val RoboBar = Color(0xFF10223A)
private val RoboLine = Color(0xFF19D9FF)

/**
 * Pop-up holográfico com a "câmera" do robô: ele aparece sentado no computador programando,
 * pesquisando ou escrevendo, enquanto o Jarvis responde. Fecha sozinho (ou no ✕).
 * [version] muda a cada pedido novo; com a janela aberta, o robô só troca de tarefa.
 */
@Composable
fun RoboWindow(pedido: RoboPedido, version: Int, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val holder = remember { arrayOfNulls<WebView>(1) }
    val carregada = remember { intArrayOf(version) }
    val shape = RoundedCornerShape(3.dp)

    // fecha sozinho; um pouco antes o robô avisa que terminou (comemora)
    LaunchedEffect(version) {
        delay(RoboCam.PRONTO_MS)
        holder[0]?.let { RoboCam.pronto(it) }
        delay(RoboCam.FIM_MS - RoboCam.PRONTO_MS)
        onClose()
    }
    // libera a memória/GPU da página quando o pop-up some
    DisposableEffect(Unit) { onDispose { holder[0]?.let { RoboCam.encerrar(it) }; holder[0] = null } }

    val piscar by rememberInfiniteTransition(label = "rec").animateFloat(
        initialValue = 0.25f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "recDot"
    )

    Column(
        modifier
            .clip(shape)
            .background(RoboBody)
            .border(1.dp, RoboLine.copy(alpha = 0.4f), shape)
            .holoFrame(RoboLine, lines = false)
            // um toque na janela não interrompe o Jarvis
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Row(
            Modifier.fillMaxWidth().background(RoboBar).padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(8.dp).alpha(piscar).background(Color(0xFFFF3B3B), CircleShape))
            BasicText(
                "Câmera · Robô",
                style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                modifier = Modifier.padding(start = 10.dp).weight(1f)
            )
            BasicText(
                pedido.modo.titulo.uppercase(),
                style = TextStyle(color = RoboLine, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier.padding(end = 12.dp)
            )
            BasicText(
                "✕",
                style = TextStyle(color = Color.White, fontSize = 16.sp),
                modifier = Modifier.pointerInput(Unit) { detectTapGestures { onClose() } }.padding(horizontal = 4.dp)
            )
        }
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(Color.Black)) {
            AndroidView(
                factory = { c -> RoboCam.criar(c, pedido).also { holder[0] = it; carregada[0] = version } },
                update = { w ->
                    if (carregada[0] != version) {
                        carregada[0] = version
                        RoboCam.trocar(w, pedido)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        if (pedido.texto.isNotBlank()) {
            BasicText(
                pedido.texto,
                style = TextStyle(color = Color(0xFFD7E6F5), fontSize = 13.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

/**
 * Widget "Casa do robô": um cartãozinho com o quarto do robô ao vivo, na tela do Jarvis. Toque nele para
 * aumentar ou diminuir; no ✕ ele some (\"abrir a casa do robô\" traz de volta). O tamanho vem do [modifier].
 */
@Composable
fun RoboCasaWidget(grande: Boolean, onToggle: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val holder = remember { arrayOfNulls<WebView>(1) }
    val shape = RoundedCornerShape(3.dp)
    DisposableEffect(Unit) { onDispose { holder[0]?.let { RoboCam.encerrar(it) }; holder[0] = null } }
    val piscar by rememberInfiniteTransition(label = "casa").animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "casaDot"
    )
    Column(
        modifier
            .clip(shape)
            .background(RoboBody)
            .border(1.dp, RoboLine.copy(alpha = 0.4f), shape)
            .holoFrame(RoboLine, arm = 10.dp, lines = false)
    ) {
        Row(
            Modifier.fillMaxWidth().background(RoboBar).padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).alpha(piscar).background(Color(0xFF3BE08A), CircleShape))
            BasicText(
                "Casa do robô",
                style = TextStyle(color = Color.White, fontSize = if (grande) 14.sp else 12.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp).weight(1f)
            )
            BasicText(
                "✕",
                style = TextStyle(color = Color.White, fontSize = 15.sp),
                modifier = Modifier.pointerInput(Unit) { detectTapGestures { onClose() } }.padding(horizontal = 4.dp)
            )
        }
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(Color.Black)) {
            AndroidView(
                factory = { c -> RoboCam.abrir(c, RoboCam.urlCasa()).also { holder[0] = it } },
                modifier = Modifier.fillMaxSize()
            )
            // o WebView não recebe toque: a camada por cima aumenta/diminui o widget
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onToggle() } })
        }
    }
}
