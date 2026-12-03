package com.ayelet.brides.logic

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ayelet.brides.MainActivity
import com.ayelet.brides.R
import com.ayelet.brides.data.Bride
import com.ayelet.brides.data.CalEvent

object Notifier {
    const val CH_BRIEF = "brief"
    const val CH_LESSON = "lessons"
    const val CH_BRIDES = "brides"
    private const val GOLD = 0xFFBA9521.toInt()

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_BRIEF, "בריף בוקר", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "סיכום יומי של השיעורים, הפסקים וחתונות" })
        nm.createNotificationChannel(NotificationChannel(CH_LESSON, "תזכורות לשיעורים", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "תזכורת לפני כל שיעור" })
        nm.createNotificationChannel(NotificationChannel(CH_BRIDES, "הפסק טהרה וחתונות", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "תזכורת לשלוח הודעה לכלה לפני הפסק טהרה וביום החתונה" })
    }

    fun canNotify(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(ctx: Context, brideId: String?, code: Int): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            brideId?.let { putExtra(MainActivity.EXTRA_BRIDE, it) }
        }
        return PendingIntent.getActivity(ctx, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun waAction(ctx: Context, phone: String, text: String, code: Int, label: String): NotificationCompat.Action {
        val pi = PendingIntent.getActivity(ctx, code, Messages.whatsappIntent(ctx, phone, text),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action(0, label, pi)
    }

    private fun post(ctx: Context, id: Int, n: NotificationCompat.Builder) {
        if (!canNotify(ctx)) return
        try { NotificationManagerCompat.from(ctx).notify(id, n.build()) } catch (_: SecurityException) {}
    }

    private fun base(ctx: Context, ch: String, title: String, text: String) =
        NotificationCompat.Builder(ctx, ch)
            .setSmallIcon(R.drawable.ic_stat)
            .setColor(GOLD)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)

    fun brief(ctx: Context) {
        val (title, body) = Brief.morningText(ctx)
        post(ctx, 1, base(ctx, CH_BRIEF, title, body).setContentIntent(openApp(ctx, null, 1)))
    }

    fun lesson(ctx: Context, e: CalEvent, b: Bride?, minutesBefore: Int) {
        val who = b?.name ?: e.title
        val whenTxt = if (minutesBefore >= 60 && minutesBefore % 60 == 0) "בעוד ${minutesBefore / 60} שעות".replace("בעוד 1 שעות", "בעוד שעה")
            else "בעוד $minutesBefore דקות"
        val text = "$whenTxt (${Dates.time(e.start)})" + if (e.location.isNotBlank()) " · ${e.location}" else ""
        val id = ("L" + e.eventId + "_" + e.begin).hashCode()
        val n = base(ctx, CH_LESSON, "שיעור עם $who", text)
            .setContentIntent(openApp(ctx, b?.id, id))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
        if (b != null && b.phone.isNotBlank()) n.addAction(waAction(ctx, b.phone, Messages.lessonMessage(b, e), id + 1, "📲 תזכורת לכלה"))
        post(ctx, id, n)
    }

    fun hefsek(ctx: Context, b: Bride) {
        val s = com.ayelet.brides.data.Store.settings
        val ss = b.hefsekDate?.let { Sun.sunset(it, s.city.lat, s.city.lon) }
        val id = ("H" + b.id + b.hefsekDate).hashCode()
        val text = "לשלוח ל${b.firstName} תזכורת לבדיקת הפסק טהרה לפני השקיעה" + (ss?.let { " (${Dates.time(it)} ב${s.city.name})" } ?: "")
        val n = base(ctx, CH_BRIDES, "🤍 הפסק טהרה היום – ${b.name}", text)
            .setContentIntent(openApp(ctx, b.id, id))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
        n.addAction(waAction(ctx, b.phone, Messages.hefsekMessage(b), id + 1, "📲 שליחת תזכורת"))
        post(ctx, id, n)
    }

    fun wedding(ctx: Context, b: Bride) {
        val id = ("W" + b.id + b.weddingDate).hashCode()
        val n = base(ctx, CH_BRIDES, "💍 היום החתונה של ${b.name}!", "זה הזמן לשלוח לה ברכת מזל טוב 🎉")
            .setContentIntent(openApp(ctx, b.id, id))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
        n.addAction(waAction(ctx, b.phone, Messages.weddingMessage(b), id + 1, "📲 שליחת מזל טוב"))
        post(ctx, id, n)
    }

    fun test(ctx: Context) {
        post(ctx, 999, base(ctx, CH_LESSON, "בדיקת התראות ✔️", "ההתראות עובדות. כך ייראו התזכורות שלך 🌸")
            .setContentIntent(openApp(ctx, null, 999)))
    }
}
