package com.ayelet.brides.logic

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import com.ayelet.brides.data.Bride
import com.ayelet.brides.data.CalEvent
import com.ayelet.brides.data.Settings
import com.ayelet.brides.data.Store
import com.ayelet.brides.data.Template
import java.time.LocalDate
import java.time.LocalDateTime

/** Context used to fill a template's placeholders. */
data class MsgCtx(
    val lessonStart: LocalDateTime? = null,
    val date: LocalDate? = null,
)

object Messages {

    fun fill(body: String, b: Bride, s: Settings, c: MsgCtx = MsgCtx()): String {
        val date = c.lessonStart?.toLocalDate() ?: c.date
        val sunset = (c.date ?: b.hefsekDate)?.let { Sun.sunset(it, s.city.lat, s.city.lon) }
        val map = mapOf(
            "{שם}" to b.name.trim(),
            "{שם_פרטי}" to b.firstName,
            "{שם_חתן}" to b.groomName.trim().ifEmpty { "החתן" },
            "{יום}" to (date?.let { Dates.relativeDay(it) } ?: ""),
            "{תאריך}" to (date?.let { Dates.short(it) } ?: ""),
            "{שעה}" to (c.lessonStart?.let { Dates.time(it) } ?: ""),
            "{שקיעה}" to (sunset?.let { Dates.time(it) } ?: ""),
            "{תאריך_חתונה}" to (b.weddingDate?.let { Dates.full(it) } ?: ""),
            "{ימים_לחתונה}" to (b.weddingDate?.let { Dates.daysUntil(it).toString() } ?: ""),
            "{חתימה}" to s.signature,
        )
        var out = body
        map.forEach { (k, v) -> out = out.replace(k, v) }
        // Tidy up when a placeholder had no value, e.g. "({})" or double spaces.
        return out.replace("()", "").replace(Regex(" {2,}"), " ").trim()
    }

    fun forTemplate(key: String, b: Bride, c: MsgCtx = MsgCtx()): String {
        val s = Store.settings
        return fill(s.template(key).body, b, s, c)
    }

    /** International format without "+", e.g. 0521234567 -> 972521234567. */
    fun waPhone(raw: String): String {
        var d = raw.filter { it.isDigit() }
        if (d.startsWith("00")) d = d.drop(2)
        if (d.startsWith("0")) d = "972" + d.drop(1)
        if (d.length == 9 && d.startsWith("5")) d = "972$d"
        return d
    }

    fun waLink(phone: String, text: String): String =
        "https://wa.me/${waPhone(phone)}?text=" + Uri.encode(text)

    private fun installed(ctx: Context, pkg: String) = try {
        ctx.packageManager.getPackageInfo(pkg, 0); true
    } catch (_: PackageManager.NameNotFoundException) { false }

    fun whatsappPackage(ctx: Context): String? = when {
        Store.settings.preferBusinessWhatsApp && installed(ctx, "com.whatsapp.w4b") -> "com.whatsapp.w4b"
        installed(ctx, "com.whatsapp") -> "com.whatsapp"
        installed(ctx, "com.whatsapp.w4b") -> "com.whatsapp.w4b"
        else -> null
    }

    /** Intent that opens WhatsApp Business on the bride's chat with the message typed in. */
    fun whatsappIntent(ctx: Context, phone: String, text: String): Intent {
        val uri = if (phone.isBlank()) Uri.parse("https://wa.me/?text=" + Uri.encode(text))
        else Uri.parse("https://api.whatsapp.com/send?phone=${waPhone(phone)}&text=" + Uri.encode(text))
        return Intent(Intent.ACTION_VIEW, uri).apply {
            whatsappPackage(ctx)?.let { setPackage(it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun openWhatsapp(ctx: Context, phone: String, text: String) {
        try {
            ctx.startActivity(whatsappIntent(ctx, phone, text))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(ctx, "וואטסאפ לא מותקן", Toast.LENGTH_LONG).show()
        }
    }

    fun share(ctx: Context, text: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        ctx.startActivity(Intent.createChooser(i, "שיתוף").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun call(ctx: Context, phone: String) {
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + phone.filter { it.isDigit() || it == '+' }))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun lessonMessage(b: Bride, e: CalEvent) = forTemplate(Template.LESSON, b, MsgCtx(lessonStart = e.start))
    fun hefsekMessage(b: Bride) = forTemplate(Template.HEFSEK, b, MsgCtx(date = b.hefsekDate))
    fun weddingMessage(b: Bride) = forTemplate(Template.WEDDING, b, MsgCtx(date = b.weddingDate))
}
