package com.ayelet.brides.logic

import android.content.Context
import com.ayelet.brides.data.Bride
import com.ayelet.brides.data.CalEvent
import com.ayelet.brides.data.CalendarRepo
import com.ayelet.brides.data.Matcher
import com.ayelet.brides.data.Store
import java.time.LocalDate
import java.time.LocalDateTime

data class Lesson(val event: CalEvent, val bride: Bride?)

data class DayPlan(
    val date: LocalDate,
    val lessons: List<Lesson>,
    val hefsek: List<Bride>,
    val weddings: List<Bride>,
    val sunset: LocalDateTime?,
)

/** Builds the daily overview used by the home screen and the morning notification. */
object Brief {

    fun lessons(ctx: Context, from: LocalDate, days: Int): List<Lesson> {
        val s = Store.settings
        val events = CalendarRepo.events(ctx, Dates.startOfDay(from), Dates.startOfDay(from.plusDays(days.toLong())), s)
        return events.filter { !it.allDay }
            .map { Lesson(it, Matcher.brideFor(it)) }
            .filter { !s.onlyBrideEvents || it.bride != null }
    }

    fun plan(ctx: Context, date: LocalDate): DayPlan {
        val s = Store.settings
        val active = Store.brides.filter { !it.archived }
        return DayPlan(
            date = date,
            lessons = lessons(ctx, date, 1),
            hefsek = active.filter { it.hefsekDate == date },
            weddings = active.filter { it.weddingDate == date },
            sunset = Sun.sunset(date, s.city.lat, s.city.lon),
        )
    }

    fun weddingsBetween(from: LocalDate, to: LocalDate): List<Bride> =
        Store.brides.filter { !it.archived && it.weddingDate != null && !it.weddingDate.isBefore(from) && !it.weddingDate.isAfter(to) }
            .sortedBy { it.weddingDate }

    fun hefsekBetween(from: LocalDate, to: LocalDate): List<Bride> =
        Store.brides.filter { !it.archived && it.hefsekDate != null && !it.hefsekDate.isBefore(from) && !it.hefsekDate.isAfter(to) }
            .sortedBy { it.hefsekDate }

    fun lessonLabel(l: Lesson): String = l.bride?.name ?: l.event.title.ifBlank { "(ללא כותרת)" }

    /** Title + body of the morning notification. */
    fun morningText(ctx: Context, today: LocalDate = LocalDate.now()): Pair<String, String> {
        val s = Store.settings
        val p = plan(ctx, today)
        val tomorrow = plan(ctx, today.plusDays(1))
        val lines = mutableListOf<String>()

        if (p.lessons.isEmpty()) lines += "📅 אין שיעורים היום"
        else {
            lines += "📅 ${p.lessons.size} שיעורים היום:"
            p.lessons.forEach { lines += "   • ${Dates.time(it.event.start)} ${lessonLabel(it)}" }
        }
        p.weddings.forEach { lines += "💍 היום החתונה של ${it.name}! לשלוח מזל טוב" }
        p.hefsek.forEach {
            lines += "🤍 היום הפסק טהרה ל${it.name} – לשלוח תזכורת" + (p.sunset?.let { ss -> " (שקיעה ${Dates.time(ss)})" } ?: "")
        }
        tomorrow.hefsek.forEach { lines += "🤍 מחר הפסק טהרה ל${it.name}" }
        tomorrow.weddings.forEach { lines += "💍 מחר החתונה של ${it.name}" }
        val week = weddingsBetween(today.plusDays(2), today.plusDays(7))
        if (week.isNotEmpty()) lines += "🎉 חתונות השבוע: " + week.joinToString(", ") { "${it.firstName} (${Dates.short(it.weddingDate!!)})" }
        if (tomorrow.lessons.isNotEmpty()) lines += "🗓️ מחר: ${tomorrow.lessons.size} שיעורים, הראשון ב-${Dates.time(tomorrow.lessons.first().event.start)}"
        if (!CalendarRepo.hasRead(ctx)) lines += "⚠️ אין הרשאה ליומן – יש לפתוח את האפליקציה"

        val title = "בוקר טוב ${s.greetingName} ☀️  ${Dates.dayHeader(today, today).removePrefix("היום · ")}"
        return title to lines.joinToString("\n")
    }
}
