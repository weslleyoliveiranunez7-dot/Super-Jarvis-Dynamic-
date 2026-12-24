package com.jarvis.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import org.json.JSONArray
import java.time.LocalDate
import java.time.YearMonth

/**
 * Feriados nacionais do Brasil, calculados dentro do app (funciona sem internet e em qualquer ano).
 * Fixos + os que dependem da Páscoa (Carnaval, Sexta-feira Santa, Corpus Christi).
 */
object BrazilHolidays {
    /** Data da Páscoa no ano (algoritmo clássico). */
    private fun easter(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(year, month, day)
    }

    /** Todos os feriados do ano: data -> nome. */
    fun forYear(year: Int): Map<LocalDate, String> {
        val map = LinkedHashMap<LocalDate, String>()
        map[LocalDate.of(year, 1, 1)] = "Confraternização Universal"
        map[LocalDate.of(year, 4, 21)] = "Tiradentes"
        map[LocalDate.of(year, 5, 1)] = "Dia do Trabalho"
        map[LocalDate.of(year, 9, 7)] = "Independência do Brasil"
        map[LocalDate.of(year, 10, 12)] = "Nossa Senhora Aparecida"
        map[LocalDate.of(year, 11, 2)] = "Finados"
        map[LocalDate.of(year, 11, 15)] = "Proclamação da República"
        map[LocalDate.of(year, 11, 20)] = "Consciência Negra"
        map[LocalDate.of(year, 12, 25)] = "Natal"
        val easter = easter(year)
        map[easter.minusDays(48)] = "Carnaval"
        map[easter.minusDays(47)] = "Carnaval"
        map[easter.minusDays(2)] = "Sexta-feira Santa"
        map[easter] = "Páscoa"
        map[easter.plusDays(60)] = "Corpus Christi"
        return map
    }

    /**
     * Feriados do ano pela BrasilAPI (cache de 30 dias), somados aos calculados no app.
     * Sem internet ou com erro, devolve só os calculados no app (igual a antes).
     */
    suspend fun forYearOnline(ctx: Context, year: Int): Map<LocalDate, String> {
        val local = forYear(year)
        val json = Api.get(ctx, "https://brasilapi.com.br/api/feriados/v1/$year", 30 * Api.DIA)
            ?: return local
        return try {
            val arr = JSONArray(json)
            val map = LinkedHashMap<LocalDate, String>(local)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                map[LocalDate.parse(o.getString("date"))] = o.getString("name")
            }
            map
        } catch (e: Exception) {
            local
        }
    }
}

private val AgBody = Color(0xF00A1220)
private val AgBar = Color(0xFF10223A)
private val AgLine = Color(0xFF19D9FF)
private val AgAmber = Color(0xFFFFC83D)
private val AgText = Color(0xFFD7E6F5)
private val AgMuted = Color(0xFF8DA0B5)
private val AgDark = Color(0xFF02050B)

private val MONTH_NAMES = arrayOf(
    "Janeiro", "Fevereiro", "Março", "Abril", "Maio", "Junho",
    "Julho", "Agosto", "Setembro", "Outubro", "Novembro", "Dezembro"
)
private val WEEKDAY_NAMES = arrayOf(
    "Segunda-feira", "Terça-feira", "Quarta-feira", "Quinta-feira", "Sexta-feira", "Sábado", "Domingo"
)
private val WEEKDAY_LETTERS = arrayOf("D", "S", "T", "Q", "Q", "S", "S")

/** A janela da agenda: um mini aplicativo dentro de um pop-up. Fecha em "FECHAR" ou dizendo "fechar agenda". */
@Composable
fun AgendaWindow(onClose: () -> Unit, modifier: Modifier = Modifier, version: Int = 0) {
    val context = LocalContext.current
    val today = remember { LocalDate.now() }
    // compromissos: lidos de novo sempre que a agenda muda (version sobe)
    var localTick by remember { mutableStateOf(0) } // sobe quando apago pela própria janela
    val scope = rememberCoroutineScope()
    val byDate = remember(version, localTick) { AgendaStore.all(context).groupBy { it.date } }
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var selected by remember { mutableStateOf(today) }
    // começa com os feriados do app (instantâneo) e troca pelos da internet quando chegarem
    var holidays by remember { mutableStateOf(BrazilHolidays.forYear(month.year)) }
    LaunchedEffect(month.year) {
        holidays = BrazilHolidays.forYear(month.year)
        holidays = BrazilHolidays.forYearOnline(context, month.year)
    }
    val shape = RoundedCornerShape(10.dp)

    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AgBody)
            .border(1.dp, AgLine.copy(alpha = 0.55f), shape)
            // um toque na janela não interrompe o Jarvis
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        // barra de título
        Row(
            Modifier
                .fillMaxWidth()
                .background(AgBar)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(Color(0xFFFF5F57), Color(0xFFFEBC2E), Color(0xFF28C840)).forEach {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(it))
                }
            }
            BasicText(
                "Agenda",
                style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(start = 12.dp).weight(1f)
            )
            BasicText(
                "FECHAR",
                style = TextStyle(color = AgLine, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier
                    .pointerInput(Unit) { detectTapGestures { onClose() } }
                    .padding(horizontal = 6.dp, vertical = 10.dp)
            )
        }

        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            // mês e setas
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ArrowButton("‹") { month = month.minusMonths(1) }
                BasicText(
                    "${MONTH_NAMES[month.monthValue - 1]} ${month.year}",
                    style = TextStyle(
                        color = Color.White, fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center
                    ),
                    modifier = Modifier.weight(1f)
                )
                ArrowButton("›") { month = month.plusMonths(1) }
            }

            // letras dos dias da semana
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                WEEKDAY_LETTERS.forEach { letter ->
                    BasicText(
                        letter,
                        style = TextStyle(
                            color = AgMuted, fontSize = 12.sp,
                            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // os dias do mês (domingo é a primeira coluna)
            val lead = month.atDay(1).dayOfWeek.value % 7
            val total = month.lengthOfMonth()
            val rows = (lead + total + 6) / 7
            for (r in 0 until rows) {
                Row(Modifier.fillMaxWidth()) {
                    for (c in 0 until 7) {
                        val dayNumber = r * 7 + c - lead + 1
                        if (dayNumber in 1..total) {
                            val date = month.atDay(dayNumber)
                            DayCell(
                                day = dayNumber,
                                isToday = date == today,
                                isHoliday = holidays.containsKey(date),
                                hasEvents = byDate.containsKey(date),
                                isSelected = date == selected,
                                modifier = Modifier.weight(1f),
                                onClick = { selected = date }
                            )
                        } else {
                            Spacer(Modifier.weight(1f).aspectRatio(1f))
                        }
                    }
                }
            }

            // o dia escolhido (começa em hoje)
            val dayName = WEEKDAY_NAMES[selected.dayOfWeek.value - 1]
            BasicText(
                "$dayName, ${selected.dayOfMonth} de ${MONTH_NAMES[selected.monthValue - 1].lowercase()}" +
                    if (selected == today) "  •  HOJE" else "",
                style = TextStyle(color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(top = 10.dp)
            )
            val holidayOfDay = holidays[selected]
            BasicText(
                holidayOfDay ?: "Sem feriado",
                style = TextStyle(
                    color = if (holidayOfDay != null) AgAmber else AgMuted,
                    fontSize = 13.sp
                ),
                modifier = Modifier.padding(top = 2.dp)
            )

            // compromissos do dia escolhido
            val dayItems = byDate[selected].orEmpty()
            BasicText(
                "COMPROMISSOS",
                style = TextStyle(color = AgLine, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier.padding(top = 10.dp)
            )
            if (dayItems.isEmpty()) {
                BasicText(
                    "Nenhum compromisso neste dia.",
                    style = TextStyle(color = AgMuted, fontSize = 13.sp),
                    modifier = Modifier.padding(top = 2.dp)
                )
            } else {
                dayItems.forEach { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(AgBar.copy(alpha = 0.6f))
                            .padding(start = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BasicText(
                            (if (item.time.isBlank()) "o dia todo" else item.time) + "  ·  " + item.title,
                            style = TextStyle(color = AgText, fontSize = 13.sp, lineHeight = 18.sp),
                            modifier = Modifier.weight(1f).padding(vertical = 8.dp)
                        )
                        BasicText(
                            "APAGAR",
                            style = TextStyle(color = Color(0xFFFF414D), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            modifier = Modifier
                                .pointerInput(item.id) {
                                    detectTapGestures {
                                        AgendaStore.delete(context, item.id)
                                        localTick++
                                        scope.launch { CalendarSync.syncAll(context) }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                        )
                    }
                }
            }

            // feriados do mês que está na tela
            val monthHolidays = holidays.entries
                .filter { YearMonth.from(it.key) == month }
                .sortedBy { it.key.dayOfMonth }
            BasicText(
                "FERIADOS DO MÊS",
                style = TextStyle(color = AgLine, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier.padding(top = 10.dp)
            )
            if (monthHolidays.isEmpty()) {
                BasicText(
                    "Nenhum feriado neste mês.",
                    style = TextStyle(color = AgMuted, fontSize = 13.sp),
                    modifier = Modifier.padding(top = 2.dp)
                )
            } else {
                monthHolidays.forEach { entry ->
                    BasicText(
                        "${entry.key.dayOfMonth}  ·  ${entry.value}",
                        style = TextStyle(color = AgText, fontSize = 13.sp, lineHeight = 18.sp),
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ArrowButton(symbol: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .pointerInput(Unit) { detectTapGestures { onClick() } },
        contentAlignment = Alignment.Center
    ) {
        BasicText(symbol, style = TextStyle(color = AgLine, fontSize = 24.sp, fontWeight = FontWeight.Bold))
    }
}

@Composable
private fun DayCell(
    day: Int, isToday: Boolean, isHoliday: Boolean, isSelected: Boolean, hasEvents: Boolean,
    modifier: Modifier = Modifier, onClick: () -> Unit
) {
    val background = when {
        isToday -> AgLine
        isSelected -> AgLine.copy(alpha = 0.22f)
        else -> Color.Transparent
    }
    val textColor = when {
        isToday -> AgDark
        isHoliday -> AgAmber
        else -> Color.White
    }
    Box(
        modifier
            .aspectRatio(1f)
            .padding(2.dp)
            .clip(CircleShape)
            .background(background)
            .then(if (isHoliday && !isToday) Modifier.border(1.dp, AgAmber, CircleShape) else Modifier)
            .pointerInput(Unit) { detectTapGestures { onClick() } },
        contentAlignment = Alignment.Center
    ) {
        BasicText(
            day.toString(),
            style = TextStyle(
                color = textColor, fontSize = 14.sp,
                fontWeight = if (isToday || isHoliday) FontWeight.Bold else FontWeight.Normal
            )
        )
        // bolinha embaixo do número: tem compromisso nesse dia
        if (hasEvents) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 3.dp)
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(if (isToday) AgDark else AgLine)
            )
        }
    }
}
