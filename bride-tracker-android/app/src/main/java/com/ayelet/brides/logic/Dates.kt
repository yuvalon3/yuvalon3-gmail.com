package com.ayelet.brides.logic

import android.icu.text.DateFormat
import android.icu.util.HebrewCalendar
import android.icu.util.ULocale
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

object Dates {
    private val dm = DateTimeFormatter.ofPattern("d.M")
    private val dmy = DateTimeFormatter.ofPattern("d.M.yyyy")
    private val hm = DateTimeFormatter.ofPattern("HH:mm")

    fun dayName(d: DayOfWeek): String = when (d) {
        DayOfWeek.SUNDAY -> "ראשון"
        DayOfWeek.MONDAY -> "שני"
        DayOfWeek.TUESDAY -> "שלישי"
        DayOfWeek.WEDNESDAY -> "רביעי"
        DayOfWeek.THURSDAY -> "חמישי"
        DayOfWeek.FRIDAY -> "שישי"
        DayOfWeek.SATURDAY -> "שבת"
    }

    fun short(d: LocalDate): String = d.format(dm)
    fun full(d: LocalDate): String = d.format(dmy)
    fun time(t: LocalTime): String = t.format(hm)
    fun time(t: LocalDateTime): String = t.format(hm)

    /** "היום", "מחר", "ביום רביעי". */
    fun relativeDay(d: LocalDate, today: LocalDate = LocalDate.now()): String = when (ChronoUnit.DAYS.between(today, d)) {
        0L -> "היום"
        1L -> "מחר"
        2L -> "מחרתיים"
        else -> "ביום ${dayName(d.dayOfWeek)}"
    }

    /** "יום רביעי, 3.12" */
    fun dayHeader(d: LocalDate, today: LocalDate = LocalDate.now()): String {
        val rel = when (ChronoUnit.DAYS.between(today, d)) { 0L -> "היום · "; 1L -> "מחר · "; else -> "" }
        return "${rel}יום ${dayName(d.dayOfWeek)}, ${short(d)}"
    }

    fun hebrew(d: LocalDate): String = runCatching {
        val loc = ULocale("he_IL@calendar=hebrew")
        val cal = HebrewCalendar(loc)
        cal.timeInMillis = millis(d.atTime(12, 0))
        DateFormat.getDateInstance(cal, DateFormat.LONG, loc).format(cal.time)
    }.getOrDefault("")

    fun daysUntil(d: LocalDate, today: LocalDate = LocalDate.now()): Long = ChronoUnit.DAYS.between(today, d)

    fun countdown(d: LocalDate, today: LocalDate = LocalDate.now()): String {
        val n = daysUntil(d, today)
        return when {
            n == 0L -> "היום! 💍"
            n == 1L -> "מחר"
            n > 1 -> "בעוד $n ימים"
            n == -1L -> "אתמול"
            else -> "לפני ${-n} ימים"
        }
    }

    fun millis(dt: LocalDateTime): Long = dt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    fun startOfDay(d: LocalDate): Long = millis(d.atStartOfDay())
}
