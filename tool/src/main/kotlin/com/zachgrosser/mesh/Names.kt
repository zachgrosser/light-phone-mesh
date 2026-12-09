package com.zachgrosser.mesh

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class Choice(val value: Int, val label: String, val detail: String? = null)

object Roles {
    // ROUTER_CLIENT (3) and REPEATER (4) are deprecated, so they're not offered.
    val choices = listOf(
        Choice(0, "Client", "The usual choice. Sends and relays messages."),
        Choice(1, "Client mute", "Sends but doesn't relay. For a second radio near another."),
        Choice(8, "Client hidden", "Only speaks when spoken to. Saves battery."),
        Choice(12, "Client base", "A home base that favours your own nodes."),
        Choice(5, "Tracker", "Sends its position often."),
        Choice(6, "Sensor", "Sends telemetry often."),
        Choice(9, "Lost and found", "Broadcasts its position to help find it."),
        Choice(7, "TAK", "For ATAK clients."),
        Choice(10, "TAK tracker", "Sends positions for ATAK."),
        Choice(2, "Router", "Infrastructure in a high place. Always relays."),
        Choice(11, "Router late", "Relays only when others didn't."),
    )

    fun name(role: Int): String = when (role) {
        3 -> "Router client"
        4 -> "Repeater"
        else -> choices.firstOrNull { it.value == role }?.label ?: "Role $role"
    }
}

object Regions {
    val choices = listOf(
        Choice(1, "US", "United States"),
        Choice(3, "EU_868", "Europe, 868 MHz"),
        Choice(2, "EU_433", "Europe, 433 MHz"),
        Choice(6, "ANZ", "Australia and New Zealand"),
        Choice(22, "ANZ_433", "Australia and New Zealand, 433 MHz"),
        Choice(11, "NZ_865", "New Zealand, 865 MHz"),
        Choice(26, "BR_902", "Brazil"),
        Choice(4, "CN", "China"),
        Choice(10, "IN", "India"),
        Choice(5, "JP", "Japan"),
        Choice(7, "KR", "Korea"),
        Choice(23, "KZ_433", "Kazakhstan, 433 MHz"),
        Choice(24, "KZ_863", "Kazakhstan, 863 MHz"),
        Choice(16, "MY_433", "Malaysia, 433 MHz"),
        Choice(17, "MY_919", "Malaysia, 919 MHz"),
        Choice(25, "NP_865", "Nepal"),
        Choice(19, "PH_433", "Philippines, 433 MHz"),
        Choice(20, "PH_868", "Philippines, 868 MHz"),
        Choice(21, "PH_915", "Philippines, 915 MHz"),
        Choice(9, "RU", "Russia"),
        Choice(18, "SG_923", "Singapore"),
        Choice(8, "TW", "Taiwan"),
        Choice(12, "TH", "Thailand"),
        Choice(14, "UA_433", "Ukraine, 433 MHz"),
        Choice(15, "UA_868", "Ukraine, 868 MHz"),
        Choice(13, "LORA_24", "2.4 GHz, worldwide (needs a 2.4 GHz radio)"),
    )

    fun name(region: Int): String = when (region) {
        0 -> "Not set"
        else -> choices.firstOrNull { it.value == region }?.label ?: "Region $region"
    }
}

object Presets {
    val choices = listOf(
        Choice(0, "Long Fast", "The default. What most meshes use."),
        Choice(7, "Long Moderate", "Longer range, slower."),
        Choice(1, "Long Slow", "Even longer range, much slower."),
        Choice(4, "Medium Fast", "Shorter range, faster."),
        Choice(3, "Medium Slow", "Shorter range."),
        Choice(6, "Short Fast", "Short range, fast."),
        Choice(5, "Short Slow", "Short range."),
        Choice(8, "Short Turbo", "Short range, fastest. Not legal everywhere."),
    )

    // The default name a primary channel takes from its preset.
    fun channelName(preset: Int): String = when (preset) {
        0 -> "LongFast"
        1 -> "LongSlow"
        2 -> "VLongSlow"
        3 -> "MediumSlow"
        4 -> "MediumFast"
        5 -> "ShortSlow"
        6 -> "ShortFast"
        7 -> "LongMod"
        8 -> "ShortTurbo"
        9 -> "LongTurbo"
        else -> "Preset $preset"
    }

    fun name(preset: Int): String = choices.firstOrNull { it.value == preset }?.label ?: channelName(preset)
}

data class LoRaSettings(
    val usePreset: Boolean,
    val modemPreset: Int,
    val region: Int,
    val hopLimit: Int,
    val txEnabled: Boolean,
    val raw: Proto,
)

fun decodeLoRa(p: Proto) = LoRaSettings(
    usePreset = p.bool(1),
    modemPreset = p.int(2),
    region = p.int(7),
    hopLimit = p.int(8),
    txEnabled = p.bool(9),
    raw = p,
)

object Format {
    fun ago(epochSeconds: Long, nowSeconds: Long): String {
        if (epochSeconds <= 0) return "Never"
        val s = (nowSeconds - epochSeconds).coerceAtLeast(0)
        return when {
            s < 60 -> "Now"
            s < 3600 -> "${s / 60} min ago"
            s < 86_400 -> "${s / 3600} h ago"
            else -> "${s / 86_400} d ago"
        }
    }

    // A time today, a weekday and time this week, otherwise a date.
    fun clock(millis: Long, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val time = Instant.ofEpochMilli(millis).atZone(zone)
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val days = now.toLocalDate().toEpochDay() - time.toLocalDate().toEpochDay()
        val clock = time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
        return when {
            days <= 0 -> clock
            days < 7 -> time.format(DateTimeFormatter.ofPattern("EEE")) + " " + clock
            else -> time.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        }
    }

    fun duration(seconds: Long): String = when {
        seconds < 3600 -> "${seconds / 60} min"
        seconds < 86_400 -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
        else -> "${seconds / 86_400} d ${seconds % 86_400 / 3600} h"
    }

    // Level 101 means the radio is on external power.
    fun battery(metrics: DeviceMetrics?): String? {
        metrics ?: return null
        val level = metrics.batteryLevel
        val volts = metrics.voltage?.takeIf { it > 0f }?.let { "%.2f V".format(Locale.ROOT, it) }
        val main = when {
            level == null -> null
            level > 100 -> "Plugged in"
            else -> "$level%"
        }
        return listOfNotNull(main, volts).joinToString(" · ").ifEmpty { null }
    }

    fun percent(value: Float): String = "%.1f%%".format(Locale.ROOT, value)

    fun snr(value: Float): String = "%.1f dB".format(Locale.ROOT, value)

    fun hops(hops: Int?): String? = when (hops) {
        null -> null
        0 -> "Direct"
        1 -> "1 hop"
        else -> "$hops hops"
    }

    fun coordinates(position: Position): String =
        "%.5f, %.5f".format(Locale.ROOT, position.latitude, position.longitude)

    fun distance(meters: Double, imperial: Boolean = usesMiles()): String = if (imperial) {
        val miles = meters / 1609.344
        if (miles < 0.1) "${(meters * 3.28084).roundToInt()} ft" else "%.1f mi".format(Locale.ROOT, miles)
    } else {
        if (meters < 1000) "${meters.roundToInt()} m" else "%.1f km".format(Locale.ROOT, meters / 1000)
    }

    private fun usesMiles() = Locale.getDefault().country in setOf("US", "GB", "LR", "MM")
}

fun distanceMeters(a: Position, b: Position): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(b.latitude - a.latitude)
    val dLon = Math.toRadians(b.longitude - a.longitude)
    val h = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(a.latitude)) * cos(Math.toRadians(b.latitude)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * r * atan2(sqrt(h), sqrt(1 - h))
}
