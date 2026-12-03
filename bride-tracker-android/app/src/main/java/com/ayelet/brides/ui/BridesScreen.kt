package com.ayelet.brides.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ayelet.brides.Nav
import com.ayelet.brides.Route
import com.ayelet.brides.data.Bride
import com.ayelet.brides.data.CalendarRepo
import com.ayelet.brides.data.Matcher
import com.ayelet.brides.data.Store
import com.ayelet.brides.logic.Dates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Lessons done / scheduled for each bride, from the calendar. */
data class LessonCount(val done: Int, val upcoming: Int)

fun lessonCounts(ctx: android.content.Context, brides: List<Bride>): Map<String, LessonCount> {
    val now = System.currentTimeMillis()
    val from = now - 400L * 24 * 3600_000
    val to = now + 400L * 24 * 3600_000
    val events = CalendarRepo.events(ctx, from, to).filter { !it.allDay }
    return brides.associate { b ->
        val mine = events.filter { Matcher.matches(b, it) }
        b.id to LessonCount(mine.count { it.begin < now }, mine.count { it.begin >= now })
    }
}

@Composable
fun BridesScreen(nav: Nav) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(0) } // 0 active, 1 all, 2 archived
    val counts by produceState(emptyMap<String, LessonCount>(), Store.brides, Store.calendarVersion) {
        value = withContext(Dispatchers.IO) { lessonCounts(ctx, Store.brides) }
    }
    val today = LocalDate.now()
    val list = Store.brides
        .filter { when (filter) { 0 -> !it.archived; 2 -> it.archived; else -> true } }
        .filter { query.isBlank() || it.name.contains(query.trim(), true) || it.phone.filter(Char::isDigit).contains(query.filter(Char::isDigit).ifEmpty { "#" }) }
        // Upcoming weddings first (closest on top), then past ones, then without a date.
        .sortedWith(compareBy<Bride>(
            { when { it.weddingDate == null -> 2; it.weddingDate.isBefore(today) -> 1; else -> 0 } },
            { if (it.weddingDate?.isBefore(today) == true) -it.weddingDate.toEpochDay() else it.weddingDate?.toEpochDay() ?: 0 },
            { it.name },
        ))

    Scaffold(
        containerColor = Brand.BlushLight,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { nav.push(Route.Edit(null)) },
                containerColor = Brand.Gold, contentColor = Color.White,
                icon = { Icon(Icons.Filled.Add, null) }, text = { Text("כלה חדשה") },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text("הכלות שלי", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.padding(4.dp))
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    placeholder = { Text("חיפוש לפי שם או טלפון") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(50),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    listOf("פעילות", "הכול", "ארכיון").forEachIndexed { i, t ->
                        FilterChip(
                            selected = filter == i, onClick = { filter = i }, label = { Text(t) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Brand.Blush, selectedLabelColor = Brand.GoldDark),
                        )
                    }
                }
            }
            if (list.isEmpty()) item {
                Muted(if (Store.brides.isEmpty()) "עוד אין כלות. לחצי על \"כלה חדשה\" כדי להוסיף את הראשונה 🌸" else "לא נמצאו כלות", Modifier.padding(top = 24.dp))
            }
            items(list, key = { it.id }) { b -> BrideCard(b, counts[b.id], today) { nav.push(Route.Detail(b.id)) } }
        }
    }
}

@Composable
fun BrideCard(b: Bride, c: LessonCount?, today: LocalDate, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Brand.Blush),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(Brand.Blush), contentAlignment = Alignment.Center) {
                Text(b.firstName.take(1), color = Brand.GoldDark, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(b.name, style = MaterialTheme.typography.titleMedium)
                val w = b.weddingDate
                Text(
                    if (w != null) "💍 ${Dates.full(w)} · ${Dates.countdown(w, today)}" else "💍 תאריך חתונה לא הוזן",
                    color = if (w != null && Dates.daysUntil(w, today) in 0..14) Brand.PinkDeep else Brand.InkSoft,
                )
                b.hefsekDate?.let { if (!it.isBefore(today)) Text("🤍 הפסק טהרה ${Dates.short(it)}", color = Brand.InkSoft) }
            }
            if (c != null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${c.done}/${b.lessonsPlanned}", fontWeight = FontWeight.Bold, color = Brand.GoldDark)
                    Text("שיעורים", style = MaterialTheme.typography.labelSmall, color = Brand.InkSoft)
                    if (c.upcoming > 0) Text("+${c.upcoming} קבועים", style = MaterialTheme.typography.labelSmall, color = Brand.PinkDeep)
                }
            }
        }
    }
}
