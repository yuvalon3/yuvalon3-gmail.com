package com.ayelet.brides.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.ayelet.brides.Nav
import com.ayelet.brides.Route
import com.ayelet.brides.data.CalEvent
import com.ayelet.brides.data.CalendarRepo
import com.ayelet.brides.data.Matcher
import com.ayelet.brides.data.Store
import com.ayelet.brides.logic.Dates
import com.ayelet.brides.logic.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun CalendarScreen(nav: Nav) {
    val ctx = LocalContext.current
    val today = LocalDate.now()
    val events by produceState<List<CalEvent>?>(null, Store.calendarVersion, Store.settings) {
        value = withContext(Dispatchers.IO) {
            CalendarRepo.events(ctx, Dates.startOfDay(today), Dates.startOfDay(today.plusDays(30)))
        }
    }
    var linking by remember { mutableStateOf<CalEvent?>(null) }
    linking?.let { e -> LinkDialog(e, nav) { linking = null } }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("היומן – 30 הימים הקרובים", style = MaterialTheme.typography.headlineMedium)
            Muted("מתוך היומן של ${Store.settings.calendarAccount}. אירוע ללא כלה – לחצי עליו כדי לשייך או ליצור כלה.")
        }
        val list = events
        when {
            list == null -> item { Muted("טוען…") }
            !CalendarRepo.hasRead(ctx) -> item { Muted("אין הרשאה ליומן. אפשר לאשר במסך ההגדרות.") }
            list.isEmpty() -> item { Muted("אין אירועים ב-30 הימים הקרובים") }
            else -> list.groupBy { it.start.toLocalDate() }.forEach { (day, evs) ->
                item(key = day.toString()) {
                    SectionCard(Dates.dayHeader(day, today), if (day == today) "⭐" else "📅") {
                        evs.forEach { e ->
                            val b = Matcher.brideFor(e)
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (b != null) nav.push(Route.Detail(b.id)) else linking = e
                                }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(if (e.allDay) "כל היום" else Dates.time(e.start), fontWeight = FontWeight.Bold, color = Brand.GoldDark,
                                    modifier = Modifier.width(64.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(e.title.ifBlank { "(ללא כותרת)" })
                                    if (e.location.isNotBlank()) Muted(e.location)
                                }
                                if (b != null) Pill("💍 ${b.firstName}") else Pill("+ שיוך", bg = Brand.GoldLight, fg = Brand.GoldDark)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkDialog(e: CalEvent, nav: Nav, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val brides = Store.brides.filter { !it.archived }.sortedBy { it.name }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("למי שייך השיעור?") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Muted("\"${e.title}\" · ${Dates.dayHeader(e.start.toLocalDate())} ${Dates.time(e.start)}")
                Spacer(Modifier.padding(4.dp))
                TextButton(onClick = {
                    onDismiss()
                    nav.push(Route.Edit(null, prefillName = cleanTitle(e.title), linkEventId = e.eventId))
                }) { Text("➕ כלה חדשה מהאירוע הזה") }
                brides.forEach { b ->
                    TextButton(onClick = {
                        Store.upsert(ctx, b.copy(linkedEventIds = b.linkedEventIds + e.eventId))
                        Store.calendarVersion++
                        Thread { Scheduler.rescheduleAll(ctx) }.start()
                        onDismiss()
                    }) { Text(b.name) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

/** "שיעור - שרה כהן" -> "שרה כהן" */
private fun cleanTitle(t: String): String =
    t.replace(Regex("^(הדרכת כלה|הדרכה|שיעור( \\d+)?|כלה)\\s*[-–:]?\\s*"), "").trim()
