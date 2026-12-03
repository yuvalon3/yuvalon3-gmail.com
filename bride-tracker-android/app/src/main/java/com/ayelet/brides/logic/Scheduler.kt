package com.ayelet.brides.logic

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.ayelet.brides.data.CalendarRepo
import com.ayelet.brides.data.Store
import java.time.LocalDate

/**
 * Sets one alarm per upcoming reminder. Runs when the app opens, every hour,
 * every morning, after a reboot, and after any change to a bride.
 */
object Scheduler {
    const val EXTRA_TYPE = "type"
    const val EXTRA_EVENT = "event"
    const val EXTRA_BEGIN = "begin"
    const val EXTRA_BRIDE = "bride"
    const val EXTRA_DATE = "date"
    const val T_BRIEF = "brief"
    const val T_REFRESH = "refresh"
    const val T_LESSON = "lesson"
    const val T_HEFSEK = "hefsek"
    const val T_WEDDING = "wedding"

    private const val PREFS = "alarms"
    private const val KEY = "keys"

    private fun pi(ctx: Context, key: String, create: Boolean = true, extras: Intent.() -> Unit = {}): PendingIntent? {
        val i = Intent(ctx, AlarmReceiver::class.java).setData(Uri.parse("brides://alarm/" + Uri.encode(key))).apply(extras)
        val flags = PendingIntent.FLAG_IMMUTABLE or if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(ctx, 0, i, flags)
    }

    private fun setAlarm(ctx: Context, at: Long, p: PendingIntent, exact: Boolean = true) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val canExact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            if (exact && canExact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        }
    }

    @Synchronized
    fun rescheduleAll(ctx: Context) {
        val app = ctx.applicationContext
        Store.load(app)
        Notifier.createChannels(app)
        val s = Store.settings
        val now = System.currentTimeMillis()
        val am = app.getSystemService(AlarmManager::class.java)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        // Cancel the reminders set last time (they may be outdated).
        prefs.getStringSet(KEY, emptySet())!!.forEach { k -> pi(app, k, create = false)?.let { am.cancel(it); it.cancel() } }
        val keys = mutableSetOf<String>()

        // Morning brief.
        val today = LocalDate.now()
        var briefAt = Dates.millis(today.atTime(s.briefTime))
        if (briefAt <= now) briefAt = Dates.millis(today.plusDays(1).atTime(s.briefTime))
        setAlarm(app, briefAt, pi(app, T_BRIEF) { putExtra(EXTRA_TYPE, T_BRIEF) }!!)

        // Hourly refresh, to pick up lessons that were added to the calendar.
        setAlarm(app, now + 60 * 60_000L, pi(app, T_REFRESH) { putExtra(EXTRA_TYPE, T_REFRESH) }!!, exact = false)

        // Lessons in the next 3 days.
        if (CalendarRepo.hasRead(app) && s.lessonReminderMinutes > 0) {
            Brief.lessons(app, today, 3).forEach { l ->
                val at = l.event.begin - s.lessonReminderMinutes * 60_000L
                if (at > now) {
                    val k = "L${l.event.eventId}_${l.event.begin}"
                    setAlarm(app, at, pi(app, k) {
                        putExtra(EXTRA_TYPE, T_LESSON); putExtra(EXTRA_EVENT, l.event.eventId); putExtra(EXTRA_BEGIN, l.event.begin)
                    }!!)
                    keys += k
                }
            }
        }

        Store.brides.filter { !it.archived }.forEach { b ->
            // Hefsek tahara: X minutes before sunset on that day.
            b.hefsekDate?.let { d ->
                if (!d.isBefore(today) && !d.isAfter(today.plusDays(7))) {
                    val sunset = Sun.sunset(d, s.city.lat, s.city.lon) ?: d.atTime(16, 30)
                    var at = Dates.millis(sunset.minusMinutes(s.hefsekMinutesBeforeSunset.toLong()))
                    if (at <= now && now < Dates.millis(sunset) && !alreadyFired(app, "H${b.id}_$d")) at = now + 5_000
                    if (at > now) {
                        val k = "H${b.id}_$d"
                        setAlarm(app, at, pi(app, k) { putExtra(EXTRA_TYPE, T_HEFSEK); putExtra(EXTRA_BRIDE, b.id); putExtra(EXTRA_DATE, d.toString()) }!!)
                        keys += k
                    }
                }
            }
            // Wedding day: congratulations at the chosen hour.
            b.weddingDate?.let { d ->
                if (!d.isBefore(today) && !d.isAfter(today.plusDays(7))) {
                    var at = Dates.millis(d.atTime(s.weddingWishTime))
                    if (at <= now && d == today && !alreadyFired(app, "W${b.id}_$d")) at = now + 5_000
                    if (at > now) {
                        val k = "W${b.id}_$d"
                        setAlarm(app, at, pi(app, k) { putExtra(EXTRA_TYPE, T_WEDDING); putExtra(EXTRA_BRIDE, b.id); putExtra(EXTRA_DATE, d.toString()) }!!)
                        keys += k
                    }
                }
            }
        }
        prefs.edit().putStringSet(KEY, keys).apply()
    }

    // Remember which one-off reminders already fired, so a reschedule later the same day doesn't repeat them.
    fun markFired(ctx: Context, key: String) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now().toString()
        val set = p.getStringSet("fired", emptySet())!!.filter { it.substringAfterLast('|') >= LocalDate.now().minusDays(10).toString() }.toMutableSet()
        set += "$key|$today"
        p.edit().putStringSet("fired", set).apply()
    }

    private fun alreadyFired(ctx: Context, key: String) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet("fired", emptySet())!!.any { it.startsWith("$key|") }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try {
                val app = ctx.applicationContext
                Store.load(app)
                Notifier.createChannels(app)
                val s = Store.settings
                when (intent.getStringExtra(Scheduler.EXTRA_TYPE)) {
                    Scheduler.T_BRIEF -> Notifier.brief(app)
                    Scheduler.T_LESSON -> {
                        val id = intent.getLongExtra(Scheduler.EXTRA_EVENT, -1)
                        val begin = intent.getLongExtra(Scheduler.EXTRA_BEGIN, -1)
                        // Re-read the calendar: the lesson may have been moved or cancelled.
                        val e = CalendarRepo.events(app, begin - 60_000, begin + 60_000).firstOrNull { it.eventId == id && it.begin == begin }
                        if (e != null) Notifier.lesson(app, e, com.ayelet.brides.data.Matcher.brideFor(e), s.lessonReminderMinutes)
                    }
                    Scheduler.T_HEFSEK -> {
                        val b = Store.bride(intent.getStringExtra(Scheduler.EXTRA_BRIDE))
                        val d = intent.getStringExtra(Scheduler.EXTRA_DATE)
                        if (b != null && !b.archived && b.hefsekDate?.toString() == d) {
                            Notifier.hefsek(app, b); Scheduler.markFired(app, "H${b.id}_$d")
                        }
                    }
                    Scheduler.T_WEDDING -> {
                        val b = Store.bride(intent.getStringExtra(Scheduler.EXTRA_BRIDE))
                        val d = intent.getStringExtra(Scheduler.EXTRA_DATE)
                        if (b != null && !b.archived && b.weddingDate?.toString() == d) {
                            Notifier.wedding(app, b); Scheduler.markFired(app, "W${b.id}_$d")
                        }
                    }
                }
                Scheduler.rescheduleAll(app)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        Thread { try { Scheduler.rescheduleAll(ctx) } finally { pending.finish() } }.start()
    }
}
