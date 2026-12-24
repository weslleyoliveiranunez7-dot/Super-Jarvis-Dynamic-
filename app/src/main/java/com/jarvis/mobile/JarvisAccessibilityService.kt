package com.jarvis.mobile

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.text.Normalizer
import java.util.Locale

/** Resultado de uma ação na tela de outro app. */
enum class ScreenRes { OK, NO_APP, NOT_FOUND, BLOCKED, FAILED }

/**
 * Serviço de Acessibilidade do Jarvis (v1.19.0): ler a tela, clicar, digitar, rolar e usar os botões do sistema.
 * Só funciona depois de você ligar "Jarvis Mobile" em Configurações > Acessibilidade.
 *
 * Segurança: o Jarvis NUNCA lê, clica nem digita em apps de banco/carteira, nunca toca em botões de
 * pagamento (pagar, pix, transferir, comprar...) e nunca digita em campo de senha.
 */
class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null

        /** Apps que o Jarvis não toca (começo do nome do pacote). */
        private val BLOCKED = listOf(
            "com.nu.", "com.itau", "com.bradesco", "br.com.bb.", "com.santander", "br.com.intermedium",
            "com.mercadopago", "com.picpay", "com.google.android.apps.walletnfcrel", "br.com.gabba",
            "com.c6bank", "com.pagseguro", "br.com.original", "com.btgpactual", "com.xp.", "com.inter.",
            "com.samsung.android.spay", "com.android.settings.intelligence"
        )

        /** Palavras de dinheiro: o Jarvis recusa clicar. */
        private val PAY = Regex("\\b(pagar|pagamento|pix|transferir|transferencia|comprar|finalizar compra|confirmar compra|doar|depositar|sacar)\\b")
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** A janela do app que está na frente (ignora o próprio Jarvis). null = só o Jarvis na tela. */
    private fun appRoot(): AccessibilityNodeInfo? {
        val own = packageName
        val r = rootInActiveWindow
        if (r != null && r.packageName?.toString() != own) return r
        for (w in windows) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = w.root ?: continue
            if (root.packageName?.toString() != own) return root
        }
        return null
    }

    private fun isBlocked(root: AccessibilityNodeInfo): Boolean {
        val pkg = root.packageName?.toString().orEmpty()
        return BLOCKED.any { pkg.startsWith(it) }
    }

    /** Percorre a árvore da tela. O bloco devolve true para parar. */
    private fun walk(n: AccessibilityNodeInfo?, depth: Int, stop: (AccessibilityNodeInfo) -> Boolean): Boolean {
        if (n == null || depth > 40) return false
        if (stop(n)) return true
        for (i in 0 until n.childCount) {
            if (walk(n.getChild(i), depth + 1, stop)) return true
        }
        return false
    }

    // ---------- botões do sistema ----------
    fun global(action: Int): Boolean = performGlobalAction(action)

    // ---------- texto da tela inteiro, para o Gemini explicar (v1.21.0) ----------
    /** Texto visível do app da frente, em ordem de leitura (até [maxChars]). Pula campos de senha e apps de banco. */
    fun screenText(maxChars: Int = 3500): Pair<ScreenRes, String> {
        val root = appRoot() ?: return ScreenRes.NO_APP to ""
        if (isBlocked(root)) return ScreenRes.BLOCKED to ""
        val seen = LinkedHashSet<String>()
        var total = 0
        walk(root, 0) { n ->
            if (n.isVisibleToUser && !n.isPassword) {
                val t = (n.text ?: n.contentDescription)?.toString()?.trim()
                if (!t.isNullOrBlank() && t.length <= 600 && seen.add(t)) total += t.length + 1
            }
            total >= maxChars
        }
        return ScreenRes.OK to seen.joinToString("\n").take(maxChars)
    }

    // ---------- ler a tela ----------
    fun readScreen(): Pair<ScreenRes, List<String>> {
        val root = appRoot() ?: return ScreenRes.NO_APP to emptyList()
        if (isBlocked(root)) return ScreenRes.BLOCKED to emptyList()
        val seen = LinkedHashSet<String>()
        walk(root, 0) { n ->
            if (n.isVisibleToUser && !n.isPassword) {
                val t = (n.text ?: n.contentDescription)?.toString()?.trim()
                if (!t.isNullOrBlank() && t.length <= 120) seen.add(t)
            }
            seen.size >= 30
        }
        return ScreenRes.OK to seen.toList()
    }

    // ---------- clicar num texto ----------
    fun clickText(query: String): ScreenRes {
        val root = appRoot() ?: return ScreenRes.NO_APP
        if (isBlocked(root)) return ScreenRes.BLOCKED
        val wanted = norm(query)
        if (wanted.isBlank()) return ScreenRes.NOT_FOUND
        if (PAY.containsMatchIn(wanted)) return ScreenRes.BLOCKED
        val found = ArrayList<Pair<AccessibilityNodeInfo, String>>()
        walk(root, 0) { n ->
            if (n.isVisibleToUser) {
                val label = norm("${n.text ?: ""} ${n.contentDescription ?: ""}")
                if (label.isNotBlank() && label.contains(wanted)) found.add(n to label)
            }
            false
        }
        val best = found.firstOrNull { it.second == wanted } ?: found.minByOrNull { it.second.length } ?: return ScreenRes.NOT_FOUND
        if (PAY.containsMatchIn(best.second)) return ScreenRes.BLOCKED
        var c: AccessibilityNodeInfo? = best.first
        while (c != null && !c.isClickable) c = c.parent
        if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return ScreenRes.OK
        val r = Rect()
        best.first.getBoundsInScreen(r)
        return if (tap(r.exactCenterX(), r.exactCenterY())) ScreenRes.OK else ScreenRes.FAILED
    }

    // ---------- digitar no campo selecionado ----------
    fun typeText(text: String): ScreenRes {
        val root = appRoot() ?: return ScreenRes.NO_APP
        if (isBlocked(root)) return ScreenRes.BLOCKED
        var field: AccessibilityNodeInfo? = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (field == null) {
            walk(root, 0) { n ->
                if (n.isEditable && n.isVisibleToUser) { field = n; true } else false
            }
        }
        val f = field ?: return ScreenRes.NOT_FOUND
        if (f.isPassword) return ScreenRes.BLOCKED
        val current = if (f.isShowingHintText) "" else f.text?.toString().orEmpty()
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, current + text)
        }
        return if (f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) ScreenRes.OK else ScreenRes.FAILED
    }

    // ---------- rolar ----------
    fun scroll(forward: Boolean): ScreenRes {
        val root = appRoot() ?: return ScreenRes.NO_APP
        if (isBlocked(root)) return ScreenRes.BLOCKED
        var target: AccessibilityNodeInfo? = null
        walk(root, 0) { n -> if (n.isScrollable && n.isVisibleToUser) { target = n; true } else false }
        val act = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (target?.performAction(act) == true) return ScreenRes.OK
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val ok = if (forward) swipe(x, m.heightPixels * 0.7f, x, m.heightPixels * 0.3f)
        else swipe(x, m.heightPixels * 0.3f, x, m.heightPixels * 0.7f)
        return if (ok) ScreenRes.OK else ScreenRes.FAILED
    }

    private fun tap(x: Float, y: Float): Boolean {
        val p = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 60)).build()
        return dispatchGesture(g, null, null)
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val p = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 350)).build()
        return dispatchGesture(g, null, null)
    }
}
