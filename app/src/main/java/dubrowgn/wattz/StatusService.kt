package dubrowgn.wattz

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.*
import android.graphics.drawable.Icon
import android.os.IBinder
import android.util.Log
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.absoluteValue
import kotlin.math.roundToInt


class StatusService : Service() {
    private lateinit var battery: Battery
    private val timeFmt = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    private var indicatorUnits: String? = null
    private lateinit var noteBuilder: Notification.Builder
    private lateinit var noteMgr: NotificationManager
    private var pluggedInAt: ZonedDateTime? = null
    private lateinit var snapshot: BatterySnapshot
    private val task = PeriodicTask({ update() }, intervalMs)
    private var tempFahrenheit = false

    private fun debug(msg: String) {
        Log.d(this::class.java.name, msg)
    }

    private inner class MsgReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                batteryDataReq -> updateData()
                settingsUpdateInd -> {
                    loadSettings()
                    update()
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    pluggedInAt = ZonedDateTime.now()
                    update()
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    pluggedInAt = null
                    update()
                }
                Intent.ACTION_SCREEN_OFF -> task.stop()
                Intent.ACTION_SCREEN_ON -> task.start()
            }
        }
    }

    private fun loadSettings() {
        val settings = getSharedPreferences(settingsName, MODE_MULTI_PROCESS)
        battery.autoDetect = settings.getBoolean("autoDetect", true)
        battery.currentScalar = settings.getFloat("currentScalar", 1f).toDouble()
        battery.invertCurrent = settings.getBoolean("invertCurrent", false)
        // seed auto-detection with any previously detected or manually chosen values
        battery.detectedScalar = settings
            .getFloat("detectedScalar", settings.getFloat("currentScalar", 1f))
            .toDouble()
        battery.detectedInvert = settings
            .getBoolean("detectedInvert", settings.getBoolean("invertCurrent", false))
        indicatorUnits = settings.getString("indicatorUnits", null);
        tempFahrenheit = settings.getBoolean("tempFahrenheit", false)
    }

    private fun init() {
        battery = Battery(applicationContext)
        battery.onDetectionChanged = { scalar, invert ->
            getSharedPreferences(settingsName, MODE_MULTI_PROCESS)
                .edit()
                .putFloat("detectedScalar", scalar.toFloat())
                .putBoolean("detectedInvert", invert)
                .apply()
        }
        snapshot = battery.snapshot()

        noteMgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        noteMgr.createNotificationChannel(
            NotificationChannel(
                noteChannelId,
                "Power Status",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Continuously displays current battery power consumption"
            }
        )

        val noteIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val ind = getString(R.string.indeterminate)
        noteBuilder = Notification.Builder(this, noteChannelId)
            .setContentTitle("Battery Draw: $ind W")
            .setSmallIcon(renderIcon(ind, "W"))
            .setContentIntent(noteIntent)
            .setOnlyAlertOnce(true)

        registerReceiver(
            MsgReceiver(),
            IntentFilter().apply {
                addAction(batteryDataReq)
                addAction(settingsUpdateInd)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
            RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        debug("onStartCommand()")

        super.onStartCommand(intent, flags, startId)

        init()
        loadSettings()
        task.start()

        try {
            startForeground(noteId, noteBuilder.build())
        } catch (e: Exception) {
            error("Failed to foreground StatusService: ${e.message}")
        }

        return START_STICKY;
    }

    override fun onDestroy() {
        debug("onDestroy()")

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    private fun renderIcon(value: String, unit: String): Icon {
        val density = resources.displayMetrics.density
        val w = (48f * density).toInt()
        val bitmap = Bitmap.createBitmap(w, w, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(bitmap)

        val textSize = 28f * density
        val paint = Paint()
        paint.textSize = textSize
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER

        canvas.drawText(value, w / 2f, w / 2f, paint)
        canvas.drawText(unit, w / 2f, w.toFloat(), paint)

        return Icon.createWithBitmap(bitmap)
    }

    private fun plugName(plug: PlugType): String {
        return getString(when (plug) {
            PlugType.Ac -> R.string.plugAc
            PlugType.Dock -> R.string.plugDock
            PlugType.Unknown -> R.string.plugUnknown
            PlugType.Usb -> R.string.plugUsb
            PlugType.Wireless -> R.string.plugWireless
        })
    }

    private fun updateData() {
        val indeterminate = getString(R.string.indeterminate)

        val status = when {
            snapshot.secondsUntilCharged == 0.0 -> getString(R.string.fullyCharged)
            !snapshot.charging -> getString(R.string.notCharging)
            else -> when (val plug = snapshot.plugType) {
                null -> getString(R.string.charging)
                else -> getString(R.string.chargingVia, plugName(plug))
            }
        }

        val chargingSince = when (val at = pluggedInAt) {
            null -> indeterminate
            else -> {
                val elapsed = Duration.between(at, ZonedDateTime.now()).seconds.toDouble()
                "${at.format(timeFmt)} · ${fmtDuration(elapsed)}"
            }
        }

        val timeToFull = when (val seconds = snapshot.secondsUntilCharged) {
            null -> indeterminate
            0.0 -> getString(R.string.fullyCharged)
            else -> {
                val eta = ZonedDateTime.now().plusSeconds(seconds.toLong())
                "${eta.format(timeFmt)} · ${fmtDuration(seconds)}"
            }
        }

        val temperature = when (val c = snapshot.celsius) {
            null -> indeterminate
            else ->
                if (tempFahrenheit) fmtUnit(c * 1.8 + 32.0, "°F")
                else fmtUnit(c, "°C")
        }

        val energy = when {
            snapshot.energyAmpHours == null -> indeterminate
            snapshot.energyWattHours == null -> fmtMilliAmpHours(snapshot.energyAmpHours)
            else ->
                "${fmt(snapshot.energyWattHours)} Wh (${fmtMilliAmpHours(snapshot.energyAmpHours)})"
        }

        val intent = Intent()
            .setPackage(packageName)
            .setAction(batteryDataResp)
            .putExtra("charging", status)
            .putExtra("isCharging", snapshot.charging)
            .putExtra("isFull", snapshot.secondsUntilCharged == 0.0)
            .putExtra("plugType", snapshot.plugType?.name)
            .putExtra("chargeLevel", snapshot.levelPercent?.let { "${fmt(it)}%" } ?: indeterminate)
            .putExtra("levelPct", snapshot.levelPercent?.roundToInt() ?: 0)
            .putExtra("chargingSince", chargingSince)
            .putExtra("current", fmtAmps(snapshot.amps))
            .putExtra("energy", energy)
            .putExtra("power", snapshot.watts?.let { "${fmt(it.absoluteValue)} W" } ?: indeterminate)
            .putExtra("powerDetail", fmtUnit(snapshot.watts, "W"))
            .putExtra("temperature", temperature)
            .putExtra("tempC", snapshot.celsius ?: Double.NaN)
            .putExtra("timeToFullCharge", timeToFull)
            .putExtra("voltage", fmtUnit(snapshot.volts, "V"))
            .putExtra("autoDetect", battery.autoDetect)
            .putExtra("detectedScalar", battery.detectedScalar)
            .putExtra("detectedInvert", battery.detectedInvert)

        applicationContext.sendBroadcast(intent)
    }

    private fun update() {
        debug("update()")

        snapshot = battery.snapshot()

        val txtLabel = when (indicatorUnits) {
            "A" -> getString(R.string.current)
            "Ah" -> getString(R.string.energy)
            "C" -> getString(R.string.temperature)
            "V" -> getString(R.string.voltage)
            "Wh" -> getString(R.string.energy)
            "%" -> getString(R.string.chargeLevel)
            else -> getString(R.string.power)
        }
        val txtValue = fmt( when (indicatorUnits) {
            "A" -> snapshot.amps
            "Ah" -> snapshot.energyAmpHours
            "C" ->
                if (tempFahrenheit) snapshot.celsius?.let { it * 1.8 + 32.0 }
                else snapshot.celsius
            "V" -> snapshot.volts
            "Wh" -> snapshot.energyWattHours
            "%" -> snapshot.levelPercent
            else -> snapshot.watts
        })
        val txtUnits = when (indicatorUnits) {
            "C" -> if (tempFahrenheit) "°F" else "°C"
            else -> indicatorUnits ?: "W"
        }

        noteBuilder
            .setContentTitle("${getString(R.string.battery)} ${txtLabel}: ${txtValue}${txtUnits}")
            .setSmallIcon(renderIcon(txtValue, txtUnits))

        noteBuilder.setContentText(
            when(val seconds = snapshot.secondsUntilCharged) {
                null -> ""
                0.0 -> getString(R.string.fullyCharged)
                else -> "${fmtDuration(seconds)} until full charge"
            }
        )

        noteMgr.notify(noteId, noteBuilder.build())

        updateData()
    }
}
