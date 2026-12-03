package com.ayelet.brides.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ayelet.brides.Nav
import com.ayelet.brides.Route
import com.ayelet.brides.data.Bride
import com.ayelet.brides.data.CalendarRepo
import com.ayelet.brides.data.Store
import com.ayelet.brides.logic.Brief
import com.ayelet.brides.logic.Dates
import com.ayelet.brides.logic.DayPlan
import com.ayelet.brides.logic.Lesson
import com.ayelet.brides.logic.Messages
import com.ayelet.brides.logic.MsgCtx
import com.ayelet.brides.logic.Notifier
import com.ayelet.brides.logic.Sun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime

private data class Home(val today: DayPlan, val tomorrow: DayPlan, val hasCal: Boolean, val accountOk: Boolean)

/** What's open in the composer: bride + template + context. */
data class Compose(val bride: Bride, val title: String, val text: String)

@Composable
fun TodayScreen(nav: Nav, requestPermissions: () -> Unit) {
    val ctx = LocalContext.current
    val s = Store.settings
    val today = LocalDate.now()
    val home by produceState<Home?>(null, Store.calendarVersion, Store.brides, s) {
        value = withContext(Dispatchers.IO) {
            Home(Brief.plan(ctx, today), Brief.plan(ctx, today.plusDays(1)), CalendarRepo.hasRead(ctx), CalendarRepo.accountFound(ctx))
        }
    }
    var compose by remember { mutableStateOf<Compose?>(null) }
    compose?.let { c -> MessageComposer(c.bride, c.title, c.text) { compose = null } }

    val hour = LocalTime.now().hour
    val hello = when (hour) { in 5..11 -> "בוקר טוב"; in 12..16 -> "צהריים טובים"; in 17..20 -> "ערב טוב"; else -> "לילה טוב" }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(Modifier.padding(top = 8.dp, bottom = 4.dp)) {
                Text("$hello, ${s.greetingName} 🌸", style = MaterialTheme.typography.headlineMedium)
                Text("יום ${Dates.dayName(today.dayOfWeek)}, ${Dates.full(today)} · ${Dates.hebrew(today)}", color = Brand.InkSoft)
                Sun.sunset(today, s.city.lat, s.city.lon)?.let {
                    Text("🌇 שקיעה היום ב${s.city.name}: ${Dates.time(it)}", color = Brand.GoldDark, fontWeight = FontWeight.Medium)
                }
            }
        }
        val h = home
        if (h == null) { item { Muted("טוען…") }; return@LazyColumn }

        if (!h.hasCal) item {
            NoticeCard("כדי לראות את השיעורים מהיומן ולקבל תזכורות, צריך לאשר גישה ליומן ולהתראות.", "אישור הרשאות", requestPermissions)
        } else if (!h.accountOk) item {
            NoticeCard("לא נמצא בטלפון יומן של ${s.calendarAccount}. ודאי שהחשבון מחובר בטלפון ושסנכרון היומן פעיל, או בחרי יומן בהגדרות.", null, null)
        }

        item {
            SectionCard("השיעורים היום", "📅", trailing = { Pill("${h.today.lessons.size}") }) {
                if (h.today.lessons.isEmpty()) Muted("אין שיעורים היום ביומן")
                h.today.lessons.forEach { l -> LessonRow(l, nav) { b -> compose = Compose(b, "תזכורת לשיעור", Messages.lessonMessage(b, l.event)) } }
            }
        }

        val hefsek = Brief.hefsekBetween(today, today.plusDays(3))
        if (hefsek.isNotEmpty()) item {
            SectionCard("הפסק טהרה", "🤍") {
                hefsek.forEach { b ->
                    val d = b.hefsekDate!!
                    val ss = Sun.sunset(d, s.city.lat, s.city.lon)
                    BrideActionRow(
                        b, nav,
                        subtitle = "${Dates.relativeDay(d, today)} (${Dates.short(d)})" + (ss?.let { " · שקיעה ${Dates.time(it)}" } ?: ""),
                        highlight = d == today,
                        button = "תזכורת",
                    ) { compose = Compose(b, "תזכורת הפסק טהרה", Messages.hefsekMessage(b)) }
                }
            }
        }

        val weddingsToday = h.today.weddings
        val weddingsSoon = Brief.weddingsBetween(today.plusDays(1), today.plusDays(14))
        if (weddingsToday.isNotEmpty() || weddingsSoon.isNotEmpty()) item {
            SectionCard("חתונות", "💍") {
                weddingsToday.forEach { b ->
                    BrideActionRow(b, nav, "היום החתונה! 🎉", highlight = true, button = "מזל טוב") {
                        compose = Compose(b, "מזל טוב", Messages.weddingMessage(b))
                    }
                }
                weddingsSoon.forEach { b ->
                    BrideActionRow(b, nav, "${Dates.dayHeader(b.weddingDate!!, today)} · ${Dates.countdown(b.weddingDate, today)}", button = null) {}
                }
            }
        }

        item {
            SectionCard("מחר", "🗓️", trailing = { Pill("${h.tomorrow.lessons.size}") }) {
                if (h.tomorrow.lessons.isEmpty()) Muted("אין שיעורים מחר")
                h.tomorrow.lessons.forEach { l -> LessonRow(l, nav) { b -> compose = Compose(b, "תזכורת לשיעור", Messages.lessonMessage(b, l.event)) } }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { Thread { Notifier.brief(ctx) }.start() }) { Text("☀️ הצגת הבריף כהתראה") }
                OutlinedButton(onClick = { nav.push(Route.Edit(null)) }) { Text("➕ כלה חדשה") }
            }
        }
    }
}

@Composable
fun NoticeCard(text: String, button: String?, onClick: (() -> Unit)?) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Brand.GoldLight),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("⚠️ $text", color = Brand.Ink)
            if (button != null && onClick != null) {
                Spacer(Modifier.padding(4.dp))
                Button(onClick = onClick) { Text(button) }
            }
        }
    }
}

@Composable
fun LessonRow(l: Lesson, nav: Nav, onRemind: (Bride) -> Unit) {
    val b = l.bride
    Row(
        Modifier.fillMaxWidth().clickable(enabled = b != null) { b?.let { nav.push(Route.Detail(it.id)) } }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(Dates.time(l.event.start), fontWeight = FontWeight.Bold, color = Brand.GoldDark, fontSize = 16.sp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(b?.name ?: l.event.title.ifBlank { "(ללא כותרת)" }, fontWeight = FontWeight.Medium)
            val sub = buildList {
                if (b != null && l.event.title != b.name) add(l.event.title)
                if (l.event.location.isNotBlank()) add(l.event.location)
                b?.weddingDate?.let { add("חתונה ${Dates.short(it)}") }
            }.joinToString(" · ")
            if (sub.isNotBlank()) Muted(sub)
        }
        if (b != null) WaButton("תזכורת") { onRemind(b) }
    }
}

@Composable
fun BrideActionRow(b: Bride, nav: Nav, subtitle: String, highlight: Boolean = false, button: String?, onSend: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { nav.push(Route.Detail(b.id)) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(b.name, fontWeight = FontWeight.Medium)
            Text(subtitle, color = if (highlight) Brand.PinkDeep else Brand.InkSoft, fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal)
        }
        if (button != null) WaButton(button, onSend)
    }
}

/** Helper used by several screens. */
fun templateText(key: String, b: Bride, c: MsgCtx = MsgCtx()) = Messages.forTemplate(key, b, c)
