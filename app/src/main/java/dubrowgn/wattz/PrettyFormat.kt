package dubrowgn.wattz

import kotlin.math.absoluteValue
import kotlin.math.roundToLong

fun fmt(v: Double?): String {
    if (v == null)
        return "- "

    if (v.absoluteValue >= 10.0)
        return "%.0f".format(v)

    return "%.1f".format(v)
}

fun fmtUnit(v: Double?, unit: String): String {
    if (v == null)
        return "–"

    return "${fmt(v)} $unit"
}

fun fmtAmps(amps: Double?): String {
    if (amps == null)
        return "–"

    if (amps.absoluteValue < 1.0)
        return "%,d mA".format((amps * 1_000.0).roundToLong())

    return "${fmt(amps)} A"
}

fun fmtMilliAmpHours(ampHours: Double?): String {
    if (ampHours == null)
        return "–"

    return "%,d mAh".format((ampHours * 1_000.0).roundToLong())
}

fun fmtDuration(seconds: Double?): String {
    if (seconds == null)
        return "–"

    val mins = (seconds / 60.0).toInt()
    if (mins < 1)
        return "<1m"
    if (mins < 60)
        return "${mins}m"

    return "${mins / 60}h ${mins % 60}m"
}
