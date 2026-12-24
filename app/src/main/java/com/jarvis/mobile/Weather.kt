package com.jarvis.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/** Cidade do clima (fixa). Para mudar, troque estes três valores. */
const val WEATHER_CITY = "Caldas Brandão · PB"
private const val WEATHER_LAT = "-7.1028"
private const val WEATHER_LON = "-35.3259"

/** O clima de hoje: temperatura agora, máxima, mínima (°C) e chance de chuva (%). */
class WeatherInfo(val temp: Double, val max: Double, val min: Double, val rain: Int)

/** Busca o clima no Open-Meteo (grátis, sem chave). Precisa de internet. */
object WeatherService {
    private const val URL_TEXT =
        "https://api.open-meteo.com/v1/forecast?latitude=$WEATHER_LAT&longitude=$WEATHER_LON" +
            "&current=temperature_2m" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=America%2FFortaleza&forecast_days=1"

    suspend fun fetch(): WeatherInfo = withContext(Dispatchers.IO) {
        val connection = URL(URL_TEXT).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 8000
            connection.readTimeout = 10000
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Clima: erro HTTP $code")
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(text)
            val current = json.getJSONObject("current")
            val daily = json.getJSONObject("daily")
            WeatherInfo(
                temp = current.getDouble("temperature_2m"),
                max = daily.getJSONArray("temperature_2m_max").getDouble(0),
                min = daily.getJSONArray("temperature_2m_min").getDouble(0),
                rain = daily.getJSONArray("precipitation_probability_max").optInt(0, 0)
            )
        } finally {
            connection.disconnect()
        }
    }
}

private val WxBody = Color(0xF00A1220)
private val WxBar = Color(0xFF10223A)
private val WxLine = Color(0xFF19D9FF)
private val WxAmber = Color(0xFFFFC83D)
private val WxText = Color(0xFFD7E6F5)
private val WxMuted = Color(0xFF8DA0B5)

private fun degrees(value: Double): String = "${value.roundToInt()}°"

/** Pop-up pequeno do clima. [version] sobe a cada "abrir clima" para buscar de novo. */
@Composable
fun WeatherWindow(version: Int, onClose: () -> Unit, modifier: Modifier = Modifier, preloaded: WeatherInfo? = null) {
    var info by remember(version) { mutableStateOf(preloaded) }
    var failed by remember(version) { mutableStateOf(false) }

    LaunchedEffect(version) {
        if (preloaded != null) return@LaunchedEffect // já veio pronto (modo bom dia)
        try {
            info = WeatherService.fetch()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }

    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(WxBody)
            .border(1.dp, WxLine.copy(alpha = 0.55f), shape)
            // um toque na janela não interrompe o Jarvis
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        // barra de título
        Row(
            Modifier
                .fillMaxWidth()
                .background(WxBar)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(Color(0xFFFF5F57), Color(0xFFFEBC2E), Color(0xFF28C840)).forEach {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(it))
                }
            }
            BasicText(
                "Clima",
                style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(start = 12.dp).weight(1f)
            )
            BasicText(
                "FECHAR",
                style = TextStyle(color = WxLine, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier
                    .pointerInput(Unit) { detectTapGestures { onClose() } }
                    .padding(horizontal = 6.dp, vertical = 10.dp)
            )
        }

        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            BasicText(
                WEATHER_CITY.uppercase(),
                style = TextStyle(color = WxLine, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            )
            val data = info
            when {
                data != null -> {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            BasicText(
                                degrees(data.temp),
                                style = TextStyle(color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.Bold)
                            )
                            BasicText("agora", style = TextStyle(color = WxMuted, fontSize = 12.sp))
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            BasicText(
                                "Máxima  ${degrees(data.max)}",
                                style = TextStyle(color = WxAmber, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            )
                            BasicText(
                                "Mínima  ${degrees(data.min)}",
                                style = TextStyle(color = WxText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                        BasicText(
                            "Chance de chuva hoje",
                            style = TextStyle(color = WxText, fontSize = 13.sp),
                            modifier = Modifier.weight(1f)
                        )
                        BasicText(
                            "${data.rain}%",
                            style = TextStyle(color = WxLine, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        )
                    }
                    // barrinha: quanto mais cheia, maior a chance de chuva
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(WxBar)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(data.rain.coerceIn(0, 100) / 100f)
                                .height(6.dp)
                                .background(WxLine)
                        )
                    }
                }
                failed -> BasicText(
                    "Sem conexão: não consegui buscar o clima agora.",
                    style = TextStyle(color = WxAmber, fontSize = 14.sp),
                    modifier = Modifier.padding(top = 8.dp)
                )
                else -> BasicText(
                    "Buscando o clima…",
                    style = TextStyle(color = WxMuted, fontSize = 14.sp),
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }
}
