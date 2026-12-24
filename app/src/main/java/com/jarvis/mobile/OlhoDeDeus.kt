package com.jarvis.mobile

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalTime
import java.util.Locale
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/*
 * Olho de Deus: mapa-múndi simples em 2D (sem WebGL, sem servidor, sem chaves).
 * Camadas: aviões ao vivo (adsb.lol), terremotos das últimas 24 h (USGS) e a Estação Espacial Internacional (wheretheiss.at).
 * Só dados públicos. Os contornos dos continentes são bem simplificados, de propósito.
 */

object OlhoData {
    data class Plane(val call: String, val lat: Double, val lon: Double, val track: Double)
    data class Quake(val lat: Double, val lon: Double, val mag: Double)
    data class Iss(val lat: Double, val lon: Double, val altKm: Double, val speedKmh: Double)

    private fun getText(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 10000
            c.setRequestProperty("User-Agent", "JarvisMobile/1.0")
            if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** Aviões num raio (milhas náuticas, máx. 250) em volta de um ponto. Sem chave. */
    suspend fun planes(lat: Double, lon: Double, nm: Int): List<Plane> = withContext(Dispatchers.IO) {
        val url = "https://api.adsb.lol/v2/lat/${String.format(Locale.US, "%.3f", lat)}" +
            "/lon/${String.format(Locale.US, "%.3f", lon)}/dist/$nm"
        val root = JSONObject(getText(url))
        val arr = root.optJSONArray("ac") ?: root.optJSONArray("aircraft")
            ?: return@withContext emptyList<Plane>()
        val out = ArrayList<Plane>()
        for (i in 0 until minOf(arr.length(), 400)) {
            val o = arr.optJSONObject(i) ?: continue
            if (!o.has("lat") || !o.has("lon")) continue
            out.add(Plane(o.optString("flight", "").trim(), o.optDouble("lat"), o.optDouble("lon"), o.optDouble("track", 0.0)))
        }
        out
    }

    /** Posição atual da Estação Espacial Internacional (wheretheiss.at). Sem chave. */
    suspend fun iss(): Iss = withContext(Dispatchers.IO) {
        val o = JSONObject(getText("https://api.wheretheiss.at/v1/satellites/25544"))
        Iss(o.getDouble("latitude"), o.getDouble("longitude"), o.optDouble("altitude", 0.0), o.optDouble("velocity", 0.0))
    }

    /** Terremotos de magnitude 2,5+ nas últimas 24 h, do mundo todo (USGS). Sem chave. */
    suspend fun quakes(): List<Quake> = withContext(Dispatchers.IO) {
        val root = JSONObject(getText("https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/2.5_day.geojson"))
        val feats = root.getJSONArray("features")
        val out = ArrayList<Quake>()
        for (i in 0 until feats.length()) {
            val f = feats.getJSONObject(i)
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val mag = f.getJSONObject("properties").optDouble("mag", 0.0)
            out.add(Quake(c.getDouble(1), c.getDouble(0), if (mag.isNaN()) 0.0 else mag))
        }
        out
    }
}

/** Um contorno de terra: pontos (lon, lat, lon, lat, ...) e a caixa que o envolve (para pular o que está fora da tela). */
private class Poly(val pts: DoubleArray) {
    var minLon = 1e9; var maxLon = -1e9; var minLat = 1e9; var maxLat = -1e9
    init {
        var i = 0
        while (i < pts.size) {
            val lo = pts[i]; val la = pts[i + 1]
            if (lo < minLon) minLon = lo
            if (lo > maxLon) maxLon = lo
            if (la < minLat) minLat = la
            if (la > maxLat) maxLat = la
            i += 2
        }
    }
}

/**
 * Natural Earth (domínio público): lê app/src/main/assets/ne_110m_land.geojson.
 * Se o arquivo não existir ou der erro, devolve null e o mapa continua com o desenho simplificado.
 */
private suspend fun loadNaturalEarthLand(context: Context): List<Poly>? = withContext(Dispatchers.IO) {
    runCatching {
        val text = context.assets.open("ne_110m_land.geojson").bufferedReader().use { it.readText() }
        val feats = JSONObject(text).getJSONArray("features")
        val out = ArrayList<Poly>()
        fun addRing(ring: org.json.JSONArray) {
            val pts = DoubleArray(ring.length() * 2)
            for (k in 0 until ring.length()) {
                val c = ring.getJSONArray(k)
                pts[k * 2] = c.getDouble(0)
                pts[k * 2 + 1] = c.getDouble(1)
            }
            if (pts.size >= 6) out.add(Poly(pts))
        }
        for (i in 0 until feats.length()) {
            val g = feats.getJSONObject(i).optJSONObject("geometry") ?: continue
            val coords = g.optJSONArray("coordinates") ?: continue
            when (g.optString("type")) {
                "Polygon" -> addRing(coords.getJSONArray(0)) // só o contorno externo
                "MultiPolygon" -> for (j in 0 until coords.length()) addRing(coords.getJSONArray(j).getJSONArray(0))
            }
        }
        out.takeIf { it.isNotEmpty() }
    }.getOrNull()
}

// Contornos muito simplificados (lon, lat, lon, lat, ...): reserva, usada se o arquivo do Natural Earth não estiver no app.
private val FALLBACK_LAND_RAW: List<DoubleArray> = listOf(
    // América do Sul
    doubleArrayOf(-77.0, 8.0, -72.0, 12.0, -62.0, 10.5, -52.0, 5.0, -50.0, 0.0, -44.0, -2.5, -35.0, -5.0, -35.0, -9.0,
        -39.0, -15.0, -41.0, -22.0, -48.0, -26.0, -53.0, -34.0, -58.0, -35.0, -57.0, -39.0, -63.0, -41.0, -65.0, -45.0,
        -68.0, -50.0, -69.0, -55.0, -74.0, -52.0, -73.0, -42.0, -71.0, -30.0, -70.0, -18.0, -76.0, -14.0, -81.0, -5.0, -80.0, 0.0),
    // América do Norte e Central
    doubleArrayOf(-165.0, 66.0, -140.0, 70.0, -95.0, 72.0, -80.0, 70.0, -62.0, 58.0, -55.0, 50.0, -67.0, 45.0, -76.0, 38.0,
        -80.0, 31.0, -81.0, 25.0, -84.0, 30.0, -90.0, 29.0, -97.0, 26.0, -97.0, 20.0, -90.0, 21.0, -87.0, 21.0, -83.0, 10.0,
        -77.0, 8.0, -80.0, 8.0, -86.0, 12.0, -92.0, 15.0, -105.0, 20.0, -110.0, 24.0, -115.0, 30.0, -118.0, 34.0, -124.0, 40.0,
        -124.0, 48.0, -135.0, 58.0, -150.0, 60.0, -165.0, 60.0),
    // Groenlândia
    doubleArrayOf(-55.0, 60.0, -45.0, 60.0, -20.0, 70.0, -20.0, 82.0, -60.0, 82.0, -72.0, 78.0),
    // África
    doubleArrayOf(-17.0, 21.0, -10.0, 30.0, -6.0, 36.0, 10.0, 37.0, 20.0, 32.0, 32.0, 31.0, 35.0, 28.0, 43.0, 12.0, 51.0, 12.0,
        42.0, -1.0, 40.0, -15.0, 35.0, -25.0, 27.0, -34.0, 18.0, -34.0, 12.0, -17.0, 9.0, -1.0, 9.0, 4.0, -8.0, 4.0, -17.0, 14.0),
    // Europa
    doubleArrayOf(-10.0, 36.0, -9.0, 43.0, -1.0, 46.0, -5.0, 48.0, 2.0, 51.0, 8.0, 54.0, 10.0, 57.0, 5.0, 62.0, 15.0, 69.0,
        30.0, 71.0, 40.0, 66.0, 30.0, 60.0, 28.0, 55.0, 30.0, 46.0, 28.0, 41.0, 23.0, 36.0, 15.0, 38.0, 12.0, 44.0, 8.0, 44.0,
        3.0, 43.0, -6.0, 36.0),
    // Ásia (com a Arábia)
    doubleArrayOf(30.0, 46.0, 40.0, 66.0, 60.0, 70.0, 80.0, 73.0, 110.0, 77.0, 140.0, 72.0, 170.0, 70.0, 180.0, 65.0,
        160.0, 58.0, 142.0, 52.0, 135.0, 43.0, 129.0, 35.0, 122.0, 30.0, 120.0, 22.0, 108.0, 18.0, 106.0, 10.0, 100.0, 8.0,
        103.0, 1.0, 98.0, 8.0, 92.0, 22.0, 80.0, 15.0, 77.0, 8.0, 72.0, 20.0, 67.0, 25.0, 57.0, 25.0, 59.0, 22.0, 56.0, 17.0,
        44.0, 12.0, 35.0, 28.0, 36.0, 36.0, 30.0, 36.0, 28.0, 41.0),
    // Austrália
    doubleArrayOf(114.0, -22.0, 122.0, -18.0, 130.0, -12.0, 137.0, -12.0, 142.0, -11.0, 146.0, -19.0, 153.0, -26.0,
        150.0, -37.0, 141.0, -38.0, 135.0, -34.0, 124.0, -34.0, 115.0, -34.0)
)
private val FALLBACK_LAND: List<Poly> = FALLBACK_LAND_RAW.map { Poly(it) }

private val OdBody = Color(0xF00A1220)
private val OdBar = Color(0xFF10223A)
private val OdLine = Color(0xFF19D9FF)
private val OdText = Color(0xFFD7E6F5)
private val OdSea = Color(0xFF07101C)
private val OdLand = Color(0xFF12304A)
private val OdPlane = Color(0xFFFFB020)
private val OdQuake = Color(0xFFFF5A4D)
private val OdIss = Color(0xFF3DFFA0)

/** A janela do Olho de Deus. Arraste para mover o mapa, pinça para zoom. Fecha em "FECHAR" ou "fechar Olho de Deus". */
@Composable
fun OlhoDeDeusWindow(onClose: () -> Unit, modifier: Modifier = Modifier) {
    var cLat by remember { mutableStateOf(-7.1028) } // começa em Caldas Brandão (mesmo ponto do clima)
    var cLon by remember { mutableStateOf(-35.3259) }
    var ppd by remember { mutableFloatStateOf(0f) } // pixels por grau
    var canvasW by remember { mutableFloatStateOf(0f) }
    var planes by remember { mutableStateOf<List<OlhoData.Plane>>(emptyList()) }
    var quakes by remember { mutableStateOf<List<OlhoData.Quake>>(emptyList()) }
    var iss by remember { mutableStateOf<OlhoData.Iss?>(null) }
    var status by remember { mutableStateOf("Carregando...") }
    var tab by remember { mutableStateOf(0) } // 0 = mapa, 1 = NASA (fotos e vídeos)
    val context = LocalContext.current
    var land by remember { mutableStateOf(FALLBACK_LAND) }
    val shape = RoundedCornerShape(10.dp)

    // Busca os dados enquanto a janela estiver aberta (para sozinho ao fechar).
    LaunchedEffect(Unit) {
        launch { loadNaturalEarthLand(context)?.let { land = it } }
        launch {
            while (true) {
                runCatching { OlhoData.quakes() }.onSuccess { quakes = it }
                delay(300_000)
            }
        }
        launch {
            while (true) {
                runCatching { OlhoData.iss() }
                    .onSuccess { iss = it }
                    .onFailure { iss = null } // sem sinal: some do mapa em vez de ficar parada num lugar errado
                delay(10_000)
            }
        }
        while (true) {
            val halfDeg = if (ppd > 0f) canvasW / 2.0 / ppd else 6.0
            val nm = (halfDeg * 60.0).toInt().coerceIn(30, 250)
            runCatching { OlhoData.planes(cLat, cLon, nm) }
                .onSuccess {
                    planes = it
                    val t = LocalTime.now()
                    status = String.format(Locale.US, "Atualizado %02d:%02d", t.hour, t.minute)
                }
                .onFailure { status = "Sem sinal dos aviões" }
            delay(20_000)
        }
    }

    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(OdBody)
            .border(1.dp, OdLine.copy(alpha = 0.55f), shape)
            // um toque na janela não interrompe o Jarvis
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Row(
            Modifier.fillMaxWidth().background(OdBar).padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(Color(0xFFFF5F57), Color(0xFFFEBC2E), Color(0xFF28C840)).forEach {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(it))
                }
            }
            BasicText(
                "Olho de Deus",
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                style = TextStyle(color = OdText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            )
            listOf("MAPA", "NASA").forEachIndexed { i, label ->
                BasicText(
                    label,
                    modifier = Modifier.clickable { tab = i }.padding(horizontal = 6.dp, vertical = 4.dp),
                    style = TextStyle(color = if (tab == i) OdLine else OdText.copy(alpha = 0.55f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                )
            }
            BasicText(
                "FECHAR",
                modifier = Modifier.clickable { onClose() }.padding(4.dp),
                style = TextStyle(color = OdLine, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            )
        }

        if (tab == 1) NasaGallery(Modifier.fillMaxWidth().height(380.dp)) else Canvas(
            Modifier
                .fillMaxWidth()
                .height(380.dp)
                .clipToBounds()
                .background(OdSea)
                .onSizeChanged {
                    canvasW = it.width.toFloat()
                    if (ppd == 0f) ppd = it.width / 12f // começa mostrando ~12 graus de largura
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val p = if (ppd > 0f) ppd else return@detectTransformGestures
                        cLon = (cLon - pan.x / p).coerceIn(-180.0, 180.0)
                        cLat = (cLat + pan.y / p).coerceIn(-85.0, 85.0)
                        val w = canvasW
                        ppd = (p * zoom).coerceIn(w / 360f, w / 0.5f)
                    }
                }
        ) {
            val p = ppd
            if (p <= 0f) return@Canvas
            val w = size.width
            val h = size.height
            fun px(lon: Double) = w / 2f + ((lon - cLon) * p).toFloat()
            fun py(lat: Double) = h / 2f - ((lat - cLat) * p).toFloat()

            // continentes
            val viewMinLon = cLon - w / 2.0 / p
            val viewMaxLon = cLon + w / 2.0 / p
            val viewMinLat = cLat - h / 2.0 / p
            val viewMaxLat = cLat + h / 2.0 / p
            for (shapeLand in land) {
                // pula o que está totalmente fora da tela (deixa o arrastar leve no A04)
                if (shapeLand.maxLon < viewMinLon || shapeLand.minLon > viewMaxLon ||
                    shapeLand.maxLat < viewMinLat || shapeLand.minLat > viewMaxLat) continue
                val poly = shapeLand.pts
                val path = Path()
                var i = 0
                while (i < poly.size) {
                    val x = px(poly[i])
                    val y = py(poly[i + 1])
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    i += 2
                }
                path.close()
                drawPath(path, OdLand)
                drawPath(path, OdLine.copy(alpha = 0.35f), style = Stroke(1.dp.toPx()))
            }

            // grade de latitude/longitude
            val step = when {
                p * 10 < 80 -> 30
                p * 10 < 250 -> 10
                else -> 5
            }
            val grid = OdLine.copy(alpha = 0.10f)
            var g = floor((cLon - w / 2.0 / p) / step) * step
            val maxLon = cLon + w / 2.0 / p
            while (g <= maxLon) {
                drawLine(grid, Offset(px(g), 0f), Offset(px(g), h), 1f)
                g += step
            }
            var t = floor((cLat - h / 2.0 / p) / step) * step
            val maxLat = cLat + h / 2.0 / p
            while (t <= maxLat) {
                drawLine(grid, Offset(0f, py(t)), Offset(w, py(t)), 1f)
                t += step
            }

            // terremotos
            for (q in quakes) {
                val x = px(q.lon)
                val y = py(q.lat)
                if (x < -40f || x > w + 40f || y < -40f || y > h + 40f) continue
                val r = (q.mag.toFloat() * 2.5f).coerceAtLeast(3f).dp.toPx()
                drawCircle(OdQuake.copy(alpha = 0.25f), r, Offset(x, y))
                drawCircle(OdQuake, r, Offset(x, y), style = Stroke(1.dp.toPx()))
            }

            // Estação Espacial Internacional (anel verde com cruz)
            iss?.let { s ->
                val x = px(s.lon)
                val y = py(s.lat)
                if (x > -30f && x < w + 30f && y > -30f && y < h + 30f) {
                    val ri = 8.dp.toPx()
                    drawCircle(OdIss.copy(alpha = 0.20f), ri, Offset(x, y))
                    drawCircle(OdIss, ri, Offset(x, y), style = Stroke(1.5.dp.toPx()))
                    drawLine(OdIss, Offset(x - ri * 1.5f, y), Offset(x + ri * 1.5f, y), 1.5.dp.toPx())
                    drawLine(OdIss, Offset(x, y - ri * 1.5f), Offset(x, y + ri * 1.5f), 1.5.dp.toPx())
                }
            }

            // aviões (triângulo apontando para o rumo)
            val r = 6.dp.toPx()
            for (pl in planes) {
                val x = px(pl.lon)
                val y = py(pl.lat)
                if (x < -20f || x > w + 20f || y < -20f || y > h + 20f) continue
                val a = Math.toRadians(pl.track)
                fun pt(angle: Double, d: Float) =
                    Offset(x + (sin(angle) * d).toFloat(), y - (cos(angle) * d).toFloat())
                val path = Path()
                val nose = pt(a, r)
                path.moveTo(nose.x, nose.y)
                val left = pt(a + 2.5, r * 0.7f)
                path.lineTo(left.x, left.y)
                val tail = pt(a + Math.PI, r * 0.3f)
                path.lineTo(tail.x, tail.y)
                val right = pt(a - 2.5, r * 0.7f)
                path.lineTo(right.x, right.y)
                path.close()
                drawPath(path, OdPlane)
            }
        }

        if (tab == 0) Row(
            Modifier.fillMaxWidth().background(OdBar).padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val s = iss
            val issText = if (s != null) "ISS: ${s.altKm.toInt()} km" else "ISS: sem sinal"
            BasicText(
                "Aviões: ${planes.size}   Terremotos: ${quakes.size}   $issText   $status",
                modifier = Modifier.weight(1f),
                style = TextStyle(color = OdText, fontSize = 11.sp)
            )
            if (s != null) {
                BasicText(
                    "IR À ISS",
                    modifier = Modifier
                        .clickable { cLat = s.lat.coerceIn(-85.0, 85.0); cLon = s.lon.coerceIn(-180.0, 180.0) }
                        .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                    style = TextStyle(color = OdIss, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}
