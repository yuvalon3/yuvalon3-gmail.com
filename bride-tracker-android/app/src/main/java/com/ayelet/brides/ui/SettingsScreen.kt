package com.ayelet.brides.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as SysSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ayelet.brides.data.CalendarRepo
import com.ayelet.brides.data.ISRAEL_CITIES
import com.ayelet.brides.data.Settings
import com.ayelet.brides.data.Store
import com.ayelet.brides.data.Template
import com.ayelet.brides.logic.Dates
import com.ayelet.brides.logic.Notifier
import com.ayelet.brides.logic.Scheduler
import java.time.LocalDate

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("BatteryLife")
@Composable
fun SettingsScreen(requestPermissions: () -> Unit) {
    val ctx = LocalContext.current
    val s = Store.settings
    fun update(n: Settings) {
        Store.updateSettings(ctx, n); Store.calendarVersion++
        Thread { Scheduler.rescheduleAll(ctx) }.start()
    }
    var timeFor by remember { mutableStateOf<String?>(null) }
    var editTpl by remember { mutableStateOf<Template?>(null) }
    var pickCalendars by remember { mutableStateOf(false) }

    timeFor?.let { which ->
        TimePick(if (which == "brief") s.briefTime else s.weddingWishTime, onDismiss = { timeFor = null }) { t ->
            update(if (which == "brief") s.copy(briefTime = t) else s.copy(weddingWishTime = t))
        }
    }
    editTpl?.let { t -> TemplateEditor(t, { editTpl = null }) { body ->
        update(s.copy(templates = s.templates.map { if (it.key == t.key) it.copy(body = body) else it }))
    } }
    if (pickCalendars) CalendarPicker(s, { pickCalendars = false }) { update(s.copy(calendarIds = it)) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(Store.exportJson().toByteArray()) } }
            .onSuccess { Toast.makeText(ctx, "הגיבוי נשמר ✔️", Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(ctx, "השמירה נכשלה", Toast.LENGTH_LONG).show() }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { Store.importJson(ctx, ctx.contentResolver.openInputStream(uri)!!.bufferedReader().readText()) }
            .onSuccess { Toast.makeText(ctx, "שוחזרו $it כלות ✔️", Toast.LENGTH_SHORT).show(); Thread { Scheduler.rescheduleAll(ctx) }.start() }
            .onFailure { Toast.makeText(ctx, "הקובץ לא תקין", Toast.LENGTH_LONG).show() }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Text("הגדרות", style = MaterialTheme.typography.headlineMedium) }

        item {
            SectionCard("פרטים אישיים", "🌸") {
                TextSetting("שם לברכת הבוקר", s.greetingName) { update(s.copy(greetingName = it)) }
                TextSetting("חתימה בהודעות", s.signature, multi = true) { update(s.copy(signature = it)) }
            }
        }

        item {
            val cals = remember(Store.calendarVersion) { CalendarRepo.calendars(ctx) }
            val active = remember(Store.calendarVersion, s) { CalendarRepo.activeCalendarIds(ctx, s) }
            SectionCard("יומן גוגל", "📅") {
                TextSetting("חשבון גוגל", s.calendarAccount, keyboard = KeyboardType.Email) { update(s.copy(calendarAccount = it.trim(), calendarIds = emptySet())) }
                Muted(
                    if (!CalendarRepo.hasRead(ctx)) "אין הרשאה ליומן"
                    else if (active.isEmpty()) "⚠️ לא נמצא יומן של החשבון בטלפון. ודאי שהחשבון מחובר (הגדרות > חשבונות) וסנכרון היומן פעיל."
                    else "קוראת מ: " + cals.filter { it.id in active }.joinToString(", ") { it.name }
                )
                OutlinedButton(onClick = { pickCalendars = true }) { Text("בחירת יומנים") }
                SwitchSetting("תזכורות רק לשיעורים של כלות", "כבוי = תזכורת לכל אירוע ביומן", s.onlyBrideEvents) { update(s.copy(onlyBrideEvents = it)) }
                NumberSetting("משך שיעור (דקות) בקביעה מהאפליקציה", s.lessonDurationMinutes) { update(s.copy(lessonDurationMinutes = it)) }
                NumberSetting("מספר שיעורים ברירת מחדל לכלה", s.defaultLessonsPlanned) { update(s.copy(defaultLessonsPlanned = it)) }
            }
        }

        item {
            SectionCard("תזכורות", "⏰") {
                ClickRow("בריף בוקר בשעה", Dates.time(s.briefTime)) { timeFor = "brief" }
                NumberSetting("תזכורת לפני שיעור (דקות, 0 = כבוי)", s.lessonReminderMinutes) { update(s.copy(lessonReminderMinutes = it)) }
                NumberSetting("תזכורת הפסק טהרה – דקות לפני השקיעה", s.hefsekMinutesBeforeSunset) { update(s.copy(hefsekMinutesBeforeSunset = it)) }
                ClickRow("ברכת מזל טוב ביום החתונה בשעה", Dates.time(s.weddingWishTime)) { timeFor = "wedding" }
                Text("עיר לחישוב שקיעה", fontWeight = FontWeight.Medium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ISRAEL_CITIES.forEach { c ->
                        FilterChip(
                            selected = c.name == s.cityName, onClick = { update(s.copy(cityName = c.name)) }, label = { Text(c.name) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Brand.Blush, selectedLabelColor = Brand.GoldDark),
                        )
                    }
                }
                Muted("שקיעה מישורית מחושבת (דיוק של כדקה). בזמנים הלכתיים מדויקים יש להיעזר בלוח המקומי.")
            }
        }

        item {
            SectionCard("הודעות וואטסאפ", "✉️") {
                SwitchSetting("לפתוח בוואטסאפ ביזנס", "אם מותקן בטלפון", s.preferBusinessWhatsApp) { update(s.copy(preferBusinessWhatsApp = it)) }
                Muted("לחצי על תבנית כדי לערוך אותה")
                s.templates.forEach { t -> ClickRow(t.title, "עריכה") { editTpl = t } }
            }
        }

        item {
            SectionCard("הרשאות ובדיקה", "🔔") {
                val pm = ctx.getSystemService(PowerManager::class.java)
                Muted("יומן: " + (if (CalendarRepo.hasRead(ctx)) "✔️" else "✖️") + " · התראות: " + (if (Notifier.canNotify(ctx)) "✔️" else "✖️"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = requestPermissions) { Text("אישור הרשאות") }
                    OutlinedButton(onClick = { Notifier.createChannels(ctx); Notifier.test(ctx) }) { Text("התראת בדיקה") }
                    OutlinedButton(onClick = { Thread { Notifier.brief(ctx) }.start() }) { Text("בריף עכשיו") }
                    if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) OutlinedButton(onClick = {
                        runCatching {
                            ctx.startActivity(Intent(SysSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
                        }
                    }) { Text("שהתזכורות לא יתעכבו (חיסכון בסוללה)") }
                    if (Build.VERSION.SDK_INT >= 26) OutlinedButton(onClick = {
                        ctx.startActivity(Intent(SysSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(SysSettings.EXTRA_APP_PACKAGE, ctx.packageName))
                    }) { Text("הגדרות התראות") }
                }
            }
        }

        item {
            SectionCard("גיבוי", "💾") {
                Muted("הנתונים נשמרים בטלפון ומגובים אוטומטית לחשבון הגוגל. אפשר גם לשמור קובץ גיבוי ידני.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { exportLauncher.launch("brides-backup-${LocalDate.now()}.json") }) { Text("שמירת גיבוי") }
                    OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) }) { Text("שחזור מגיבוי") }
                }
            }
        }
        item { Muted("גרסה 1.0 · נבנה באהבה לאילת השחר 🤍", Modifier.padding(bottom = 24.dp)) }
    }
}

@Composable
private fun ClickRow(label: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Text(value, color = Brand.GoldDark, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SwitchSetting(label: String, sub: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(label); sub?.let { Muted(it) } }
        Switch(value, onChange)
    }
}

/** Text field that saves when she taps "שמירה". */
@Composable
private fun TextSetting(label: String, value: String, multi: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, onSave: (String) -> Unit) {
    var v by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        v, { v = it }, label = { Text(label) }, singleLine = !multi, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        trailingIcon = if (v != value) ({ TextButton(onClick = { onSave(v) }) { Text("שמירה") } }) else null,
    )
}

@Composable
private fun NumberSetting(label: String, value: Int, onSave: (Int) -> Unit) {
    var v by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        v, { v = it.filter(Char::isDigit).take(4) }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        trailingIcon = if (v != value.toString() && v.isNotEmpty()) ({ TextButton(onClick = { onSave(v.toInt()) }) { Text("שמירה") } }) else null,
    )
}

@Composable
private fun TemplateEditor(t: Template, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var body by remember { mutableStateOf(t.body) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(body, { body = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp))
                Text("אפשר להשתמש ב:", fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
                Template.PLACEHOLDERS.forEach { (k, d) ->
                    Text("$k – $d", style = MaterialTheme.typography.bodySmall, modifier = Modifier.clickable { body += k }.padding(vertical = 2.dp))
                }
                TextButton(onClick = { body = Template.defaults().first { it.key == t.key }.body }) { Text("החזרה לנוסח המקורי") }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(body); onDismiss() }) { Text("שמירה") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

@Composable
private fun CalendarPicker(s: Settings, onDismiss: () -> Unit, onSave: (Set<Long>) -> Unit) {
    val ctx = LocalContext.current
    val cals = remember { CalendarRepo.calendars(ctx) }
    var sel by remember { mutableStateOf(CalendarRepo.activeCalendarIds(ctx, s)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("מאילו יומנים לקרוא?") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (cals.isEmpty()) Muted("לא נמצאו יומנים בטלפון")
                cals.groupBy { it.account }.forEach { (acct, list) ->
                    Text(acct, fontWeight = FontWeight.Bold, color = Brand.GoldDark, modifier = Modifier.padding(top = 8.dp))
                    list.forEach { c ->
                        Row(Modifier.fillMaxWidth().clickable { sel = if (c.id in sel) sel - c.id else sel + c.id }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(c.id in sel, { sel = if (c.id in sel) sel - c.id else sel + c.id })
                            Text(c.name)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(sel); onDismiss() }) { Text("שמירה") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

