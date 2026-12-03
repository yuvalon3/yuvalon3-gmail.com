package com.ayelet.brides.ui

import android.content.ContentUris
import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ayelet.brides.Nav
import com.ayelet.brides.Route
import com.ayelet.brides.data.Bride
import com.ayelet.brides.data.CalEvent
import com.ayelet.brides.data.CalendarRepo
import com.ayelet.brides.data.Matcher
import com.ayelet.brides.data.Store
import com.ayelet.brides.data.Template
import com.ayelet.brides.logic.Dates
import com.ayelet.brides.logic.Messages
import com.ayelet.brides.logic.MsgCtx
import com.ayelet.brides.logic.Scheduler
import com.ayelet.brides.logic.Sun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") } },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Brand.BlushLight, titleContentColor = Brand.Ink),
    )
}

private fun reschedule(ctx: android.content.Context) = Thread { Scheduler.rescheduleAll(ctx) }.start()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrideDetailScreen(id: String, nav: Nav) {
    val ctx = LocalContext.current
    val b = Store.bride(id)
    if (b == null) { nav.pop(); return }
    val s = Store.settings
    val today = LocalDate.now()
    val events by produceState(emptyList<CalEvent>(), b, Store.calendarVersion) {
        value = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            CalendarRepo.events(ctx, now - 400L * 86_400_000, now + 400L * 86_400_000).filter { !it.allDay && Matcher.matches(b, it) }
        }
    }
    var compose by remember { mutableStateOf<Compose?>(null) }
    var schedule by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    compose?.let { c -> MessageComposer(c.bride, c.title, c.text) { compose = null } }
    if (schedule) ScheduleLessonFlow(b, onDone = { schedule = false }, onCompose = { compose = it })
    if (confirmDelete) ConfirmDialog("מחיקת כלה", "למחוק את ${b.name}? (האירועים ביומן לא יימחקו)", "מחיקה", { confirmDelete = false }) {
        Store.delete(ctx, b.id); reschedule(ctx); nav.pop()
    }

    val now = System.currentTimeMillis()
    val past = events.filter { it.begin < now }
    val future = events.filter { it.begin >= now }
    val nextLesson = future.firstOrNull()

    Scaffold(
        containerColor = Brand.BlushLight,
        topBar = {
            TopBar(b.name, { nav.pop() }) {
                IconButton(onClick = { nav.push(Route.Edit(b.id)) }) { Icon(Icons.Filled.Edit, "עריכה") }
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (b.phone.isNotBlank()) OutlinedButton(onClick = { Messages.call(ctx, b.phone) }) {
                        Icon(Icons.Filled.Call, null); Spacer(Modifier.width(6.dp)); Text(b.phone)
                    }
                    WaButton("הודעה") { compose = Compose(b, "הודעה ל${b.firstName}", "היי ${b.firstName} 🌸\n\n${s.signature}") }
                    Button(onClick = {
                        if (CalendarRepo.hasWrite(ctx)) schedule = true
                        else Toast.makeText(ctx, "צריך לאשר גישה ליומן (בהגדרות)", Toast.LENGTH_LONG).show()
                    }) { Icon(Icons.Filled.DateRange, null); Spacer(Modifier.width(6.dp)); Text("קביעת שיעור") }
                }
            }
            item {
                SectionCard("פרטים", "💍") {
                    InfoLine("חתונה", b.weddingDate?.let { "${Dates.full(it)} · ${Dates.hebrew(it)} · ${Dates.countdown(it, today)}" } ?: "לא הוזן")
                    if (b.groomName.isNotBlank()) InfoLine("חתן", b.groomName)
                    InfoLine("הפסק טהרה", b.hefsekDate?.let { d ->
                        val ss = Sun.sunset(d, s.city.lat, s.city.lon)
                        "${Dates.dayHeader(d, today)}" + (ss?.let { " · שקיעה ${Dates.time(it)}" } ?: "")
                    } ?: "לא הוזן")
                    if (b.notes.isNotBlank()) InfoLine("הערות", b.notes)
                    if (b.archived) Pill("בארכיון")
                }
            }
            item {
                SectionCard("שיעורים", "📚", trailing = { Pill("${past.size} מתוך ${b.lessonsPlanned}") }) {
                    LinearProgressIndicator(
                        progress = { if (b.lessonsPlanned > 0) (past.size.toFloat() / b.lessonsPlanned).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        color = Brand.Gold, trackColor = Brand.Blush,
                    )
                    if (events.isEmpty()) Muted(
                        if (!CalendarRepo.hasRead(ctx)) "אין הרשאה ליומן"
                        else "לא נמצאו שיעורים ביומן. אירוע משויך לכלה כשהשם \"${b.name}\" מופיע בכותרת שלו (או מילת זיהוי / טלפון)."
                    )
                    events.forEachIndexed { i, e -> EventLine(e, i + 1, e.begin < now) }
                }
            }
            item {
                SectionCard("הודעות מוכנות", "✉️") {
                    Muted("לחיצה פותחת את ההודעה לעריכה ושליחה בוואטסאפ ביזנס")
                    s.templates.forEach { t ->
                        val c = when (t.key) {
                            Template.LESSON, Template.SCHEDULE -> MsgCtx(lessonStart = nextLesson?.start)
                            Template.HEFSEK -> MsgCtx(date = b.hefsekDate)
                            Template.WEDDING -> MsgCtx(date = b.weddingDate)
                            else -> MsgCtx()
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable { compose = Compose(b, t.title, Messages.fill(t.body, b, s, c)) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("📲", color = Brand.WhatsApp); Spacer(Modifier.width(10.dp))
                            Text(t.title, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                            Text("‹", color = Brand.InkSoft)
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { Store.upsert(ctx, b.copy(archived = !b.archived)); reschedule(ctx) }) {
                        Text(if (b.archived) "החזרה מהארכיון" else "העברה לארכיון")
                    }
                    TextButton(onClick = { confirmDelete = true }) { Text("מחיקה", color = Brand.PinkDeep) }
                }
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row {
        Text("$label:", color = Brand.InkSoft, modifier = Modifier.width(110.dp))
        Text(value, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun EventLine(e: CalEvent, n: Int, done: Boolean) {
    val ctx = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clickable {
            runCatching {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.eventId))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end))
            }
        }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (done) "✔️" else "⏳")
        Spacer(Modifier.width(8.dp))
        Text("שיעור $n", fontWeight = FontWeight.Medium, modifier = Modifier.width(72.dp))
        Text("${Dates.dayHeader(e.start.toLocalDate())} · ${Dates.time(e.start)}", color = if (done) Brand.InkSoft else Brand.Ink)
    }
}

/** Date → time → added to her Google calendar → offer to send the bride a confirmation. */
@Composable
fun ScheduleLessonFlow(b: Bride, onDone: () -> Unit, onCompose: (Compose) -> Unit) {
    val ctx = LocalContext.current
    var step by remember { mutableIntStateOf(0) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    when (step) {
        0 -> DatePick(date, onDismiss = { if (step == 0) onDone() }) { date = it; step = 1 }
        1 -> TimePick(LocalTime.of(18, 0), "שעת השיעור", onDismiss = { if (step == 1) onDone() }) { t ->
            step = 2
            val start = date.atTime(t)
            val id = CalendarRepo.insertLesson(
                ctx, "הדרכת כלה - ${b.name}", Dates.millis(start), Store.settings.lessonDurationMinutes,
                listOfNotNull(b.phone.ifBlank { null }, b.weddingDate?.let { "חתונה: ${Dates.full(it)}" }).joinToString("\n"),
            )
            if (id == null) {
                Toast.makeText(ctx, "לא הצלחתי להוסיף ליומן – בדקי בהגדרות שהיומן נבחר", Toast.LENGTH_LONG).show()
                onDone()
            } else {
                Store.upsert(ctx, b.copy(linkedEventIds = b.linkedEventIds + id))
                Store.calendarVersion++
                reschedule(ctx)
                Toast.makeText(ctx, "השיעור נוסף ליומן ✔️", Toast.LENGTH_SHORT).show()
                onDone()
                onCompose(Compose(b, "אישור קביעת שיעור", Messages.forTemplate(Template.SCHEDULE, b, MsgCtx(lessonStart = start))))
            }
        }
    }
}

@Composable
fun BrideEditScreen(r: Route.Edit, nav: Nav) {
    val ctx = LocalContext.current
    val s = Store.settings
    val orig = r.id?.let { Store.bride(it) }
    val start = orig ?: Bride(name = r.prefillName, lessonsPlanned = s.defaultLessonsPlanned,
        linkedEventIds = r.linkEventId?.let { setOf(it) } ?: emptySet())
    var name by remember { mutableStateOf(start.name) }
    var phone by remember { mutableStateOf(start.phone) }
    var groom by remember { mutableStateOf(start.groomName) }
    var wedding by remember { mutableStateOf(start.weddingDate) }
    var hefsek by remember { mutableStateOf(start.hefsekDate) }
    var lessons by remember { mutableStateOf(start.lessonsPlanned.toString()) }
    var keywords by remember { mutableStateOf(start.keywords) }
    var notes by remember { mutableStateOf(start.notes) }
    var pick by remember { mutableIntStateOf(0) } // 1 wedding, 2 hefsek
    val scope = rememberCoroutineScope()

    if (pick == 1) DatePick(wedding, { pick = 0 }) { wedding = it }
    if (pick == 2) DatePick(hefsek ?: wedding?.minusDays(12), { pick = 0 }) { hefsek = it }

    fun save() {
        if (name.isBlank()) { Toast.makeText(ctx, "צריך שם", Toast.LENGTH_SHORT).show(); return }
        val b = start.copy(
            name = name.trim(), phone = phone.trim(), groomName = groom.trim(), weddingDate = wedding, hefsekDate = hefsek,
            lessonsPlanned = lessons.toIntOrNull() ?: s.defaultLessonsPlanned, keywords = keywords.trim(), notes = notes.trim(),
        )
        Store.upsert(ctx, b)
        scope.launch(Dispatchers.IO) { Scheduler.rescheduleAll(ctx) }
        if (orig == null) nav.replaceTop(Route.Detail(b.id)) else nav.pop()
    }

    Scaffold(
        containerColor = Brand.BlushLight,
        topBar = { TopBar(if (orig == null) "כלה חדשה" else "עריכת ${orig.name}", { nav.pop() }) { TextButton(onClick = ::save) { Text("שמירה") } } },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(name, { name = it }, label = { Text("שם הכלה *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(phone, { phone = it }, label = { Text("טלפון") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
            OutlinedTextField(groom, { groom = it }, label = { Text("שם החתן") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            DateField("תאריך החתונה", wedding, { pick = 1 }, { wedding = null })
            DateField("יום הפסק טהרה", hefsek, { pick = 2 }, { hefsek = null })
            hefsek?.let { d -> Sun.sunset(d, s.city.lat, s.city.lon)?.let { Muted("השקיעה באותו יום ב${s.city.name}: ${Dates.time(it)} · תזכורת תקפוץ ${s.hefsekMinutesBeforeSunset} דק׳ לפני") } }
            OutlinedTextField(lessons, { lessons = it.filter(Char::isDigit) }, label = { Text("מספר שיעורים בחבילה") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(keywords, { keywords = it }, label = { Text("מילות זיהוי ביומן (לא חובה)") },
                supportingText = { Text("אם ביומן את כותבת שם אחר, למשל רק \"שרה כ\" – הפרידי בפסיק") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(notes, { notes = it }, label = { Text("הערות") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            Button(onClick = ::save, modifier = Modifier.fillMaxWidth()) { Text("שמירה") }
        }
    }
}

@Composable
private fun DateField(label: String, value: LocalDate?, onPick: () -> Unit, onClear: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = onPick, modifier = Modifier.weight(1f)) {
            Text(label + ": " + (value?.let { "${Dates.full(it)} (${Dates.dayName(it.dayOfWeek)})" } ?: "בחירה"),
                color = if (value == null) Brand.InkSoft else Brand.Ink)
        }
        if (value != null) TextButton(onClick = onClear) { Text("ניקוי", color = Brand.PinkDeep) }
    }
    if (value != null) Text(Dates.hebrew(value), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
}
