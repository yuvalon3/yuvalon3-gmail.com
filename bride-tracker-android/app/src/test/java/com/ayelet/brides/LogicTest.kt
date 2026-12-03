package com.ayelet.brides

import com.ayelet.brides.data.Bride
import com.ayelet.brides.data.Settings
import com.ayelet.brides.logic.Messages
import com.ayelet.brides.logic.MsgCtx
import com.ayelet.brides.logic.Sun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

class LogicTest {
    private val il = ZoneId.of("Asia/Jerusalem")

    private fun minutes(d: LocalDate, lat: Double, lon: Double): Int {
        val t = Sun.sunset(d, lat, lon, il)!!
        return t.hour * 60 + t.minute
    }

    @Test fun sunsetJerusalem() {
        // Published sea-level sunset, Jerusalem: 3 Dec 2026 ≈ 16:37, 21 Jun 2026 ≈ 19:48 (IDT)
        assertTrue(abs(minutes(LocalDate.of(2026, 12, 3), 31.7683, 35.2137) - (16 * 60 + 37)) <= 3)
        assertTrue(abs(minutes(LocalDate.of(2026, 6, 21), 31.7683, 35.2137) - (19 * 60 + 48)) <= 3)
    }

    @Test fun phoneFormat() {
        assertEquals("972521234567", Messages.waPhone("052-123-4567"))
        assertEquals("972521234567", Messages.waPhone("+972 52 123 4567"))
        assertEquals("972521234567", Messages.waPhone("00972521234567"))
        assertEquals("972521234567", Messages.waPhone("521234567"))
    }

    @Test fun fillTemplate() {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Jerusalem"))
        val b = Bride(name = "שרה כהן", groomName = "דוד", hefsekDate = LocalDate.of(2026, 12, 3))
        val s = Settings(signature = "אילת")
        val out = Messages.fill("היי {שם_פרטי}, שקיעה {שקיעה}. ל{שם_חתן} {חתימה}", b, s, MsgCtx(date = b.hefsekDate))
        assertTrue(out, out.startsWith("היי שרה, שקיעה 16:3"))
        assertTrue(out.endsWith("לדוד אילת"))
    }
}
