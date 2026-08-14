package dubrowgn.wattz

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlin.math.absoluteValue

enum class PlugType {
    Ac,
    Dock,
    Unknown,
    Usb,
    Wireless;

    companion object {
        fun fromRaw(plugType: Int?): PlugType? {
            return when (plugType) {
                null, 0 -> null
                BatteryManager.BATTERY_PLUGGED_AC -> Ac
                BatteryManager.BATTERY_PLUGGED_DOCK -> Dock
                BatteryManager.BATTERY_PLUGGED_USB -> Usb
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> Wireless
                else -> Unknown
            }
        }
    }
}

class Battery(private val ctx: Context) {
    private val mgr = ctx.getSystemService(Activity.BATTERY_SERVICE) as BatteryManager

    // configuration
    var autoDetect = true
    var currentScalar = 1.0
    var invertCurrent = false

    // auto-detection results
    var detectedScalar = 1.0
    var detectedInvert = false
    var onDetectionChanged: ((scalar: Double, invert: Boolean) -> Unit)? = null

    companion object {
        // plausible battery terminal power range, in watts
        private const val minWatts = 0.05
        private const val maxWatts = 150.0
        // candidate scale corrections, most spec-compliant first: µA (spec), mA, nA
        private val scalarCandidates = listOf(1.0, 1000.0, 0.001)
    }

    private fun prop(id: Int): Long? {
        val v = mgr.getLongProperty(id)
        if (v == Long.MIN_VALUE)
            return null

        return v
    }

    private fun prop(id: String): Long? {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent?.hasExtra(id) != true)
            return null

        val v = intent.getIntExtra(id, Int.MIN_VALUE)
        if (v == Int.MIN_VALUE)
            return null

        return v.toLong()
    }

    // Many devices misreport BATTERY_PROPERTY_CURRENT_NOW scale (mA or nA instead
    // of µA) and/or sign (positive while discharging). Infer the scale from
    // whichever interpretation yields a physically plausible battery power, and
    // the sign from the fact that an unplugged phone is always discharging.
    private fun detect(currentRaw: Long?, millivolts: Long?, plugType: PlugType?, level: Double?) {
        currentRaw ?: return
        millivolts ?: return

        val volts = millivolts / 1_000.0
        if (volts < 2.0 || volts > 30.0)
            return

        // trickle current near full charge is too small to classify reliably
        if (plugType != null && (level ?: 0.0) >= 0.95)
            return

        fun watts(scalar: Double): Double =
            currentRaw.toDouble().absoluteValue * scalar / 1_000_000.0 * volts

        var scalar = detectedScalar
        if (watts(scalar) !in minWatts..maxWatts)
            scalar = scalarCandidates.firstOrNull { watts(it) in minWatts..maxWatts } ?: scalar

        var invert = detectedInvert
        // per spec, current is negative while discharging, so an unplugged phone
        // reporting positive current has an inverted sign
        if (plugType == null && watts(scalar) in minWatts..maxWatts)
            invert = currentRaw > 0

        if (scalar != detectedScalar || invert != detectedInvert) {
            detectedScalar = scalar
            detectedInvert = invert
            onDetectionChanged?.invoke(scalar, invert)
        }
    }

    fun snapshot(): BatterySnapshot {
        val levelScale = prop(BatteryManager.EXTRA_SCALE)?.toDouble()
        val level = prop(BatteryManager.EXTRA_LEVEL)?.toDouble().div(levelScale)
        val currentRaw = prop(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val voltsRaw = prop(BatteryManager.EXTRA_VOLTAGE)
        val plugType = PlugType.fromRaw(prop(BatteryManager.EXTRA_PLUGGED)?.toInt())

        if (autoDetect)
            detect(currentRaw, voltsRaw, plugType, level)

        return BatterySnapshot(
            chargeTimeRemainingRaw = mgr.computeChargeTimeRemaining(),
            currentRaw = currentRaw,
            currentScalar = if (autoDetect) detectedScalar else currentScalar,
            energyRaw = prop(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER),
            level = level,
            invertCurrent = if (autoDetect) detectedInvert else invertCurrent,
            isChargingRaw = mgr.isCharging,
            plugType = plugType,
            tempRaw = prop(BatteryManager.EXTRA_TEMPERATURE),
            voltsRaw = voltsRaw,
        )
    }
}
