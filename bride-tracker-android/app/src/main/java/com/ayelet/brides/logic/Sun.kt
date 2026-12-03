package com.ayelet.brides.logic

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * Sea-level sunset (NOAA / Almanac algorithm, zenith 90°50'), accurate to about a minute.
 */
object Sun {
    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)
    private fun norm(v: Double, max: Double): Double { var x = v % max; if (x < 0) x += max; return x }

    fun sunset(date: LocalDate, lat: Double, lon: Double, zone: ZoneId = ZoneId.systemDefault()): LocalDateTime? {
        val zenith = 90.833
        val n = date.dayOfYear
        val lngHour = lon / 15.0
        val t = n + ((18.0 - lngHour) / 24.0)
        val m = 0.9856 * t - 3.289
        val l = norm(m + 1.916 * sin(rad(m)) + 0.020 * sin(rad(2 * m)) + 282.634, 360.0)
        var ra = norm(deg(atan(0.91764 * tan(rad(l)))), 360.0)
        ra += floor(l / 90.0) * 90.0 - floor(ra / 90.0) * 90.0
        ra /= 15.0
        val sinDec = 0.39782 * sin(rad(l))
        val cosDec = cos(asin(sinDec))
        val cosH = (cos(rad(zenith)) - sinDec * sin(rad(lat))) / (cosDec * cos(rad(lat)))
        if (cosH < -1 || cosH > 1) return null
        val h = deg(acos(cosH)) / 15.0
        val localMeanTime = h + ra - 0.06571 * t - 6.622
        val ut = norm(localMeanTime - lngHour, 24.0)
        val seconds = (ut * 3600).toLong()
        val utc = date.atStartOfDay().plusSeconds(seconds)
        return utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime()
    }
}
