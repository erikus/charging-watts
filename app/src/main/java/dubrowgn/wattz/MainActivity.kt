package dubrowgn.wattz

import android.Manifest.permission
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView

const val namespace = "dubrowgn.wattz"
const val batteryDataReq = "$namespace.battery-data-req"
const val batteryDataResp = "$namespace.battery-data-resp"
const val intervalMs = 1_250L
const val noteChannelId = "$namespace.status"
const val noteId = 1

class MainActivity : Activity() {
    private val batteryReceiver = BatteryDataReceiver()

    private lateinit var boltIcon: ImageView
    private lateinit var chargeLevel: TextView
    private lateinit var chargingSince: TextView
    private lateinit var current: TextView
    private lateinit var energy: TextView
    private lateinit var levelBar: ProgressBar
    private lateinit var plugIcon: ImageView
    private lateinit var power: TextView
    private lateinit var rowTemperature: View
    private lateinit var status: TextView
    private lateinit var statusRow: View
    private lateinit var temperature: TextView
    private lateinit var timeToFullCharge: TextView
    private lateinit var voltage: TextView

    private fun debug(msg: String) {
        Log.d(this::class.java.name, msg)
    }

    enum class Perm { Granted, Denied, NotAsked }

    private fun getPerm(name: String) : Perm {
        val settings = getSharedPreferences(settingsName, MODE_PRIVATE)
        val perm =
            if (checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED)
                Perm.Granted
            else if (settings.getBoolean("${name}_ASKED", false))
                Perm.Denied
            else
                Perm.NotAsked

        debug("getPerm($name) = $perm")

        return perm
    }

    private fun requestPerm(name: String) {
        debug("requestPerm($name)")
        getSharedPreferences(settingsName, MODE_PRIVATE)
            .edit()
            .putBoolean("${name}_ASKED", true)
            .apply()
        requestPermissions(arrayOf(name), 0)
    }

    inner class BatteryDataReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            debug("BatteryDataReceiver.onReceive()")

            if (intent == null)
                return

            val ind = getString(R.string.indeterminate)

            chargeLevel.text = intent.getStringExtra("chargeLevel") ?: ind
            chargingSince.text = intent.getStringExtra("chargingSince") ?: ind
            current.text = intent.getStringExtra("current") ?: ind
            energy.text = intent.getStringExtra("energy") ?: ind
            levelBar.progress = intent.getIntExtra("levelPct", 0)
            power.text = intent.getStringExtra("power") ?: ind
            temperature.text = intent.getStringExtra("temperature") ?: ind
            timeToFullCharge.text = intent.getStringExtra("timeToFullCharge") ?: ind
            voltage.text = intent.getStringExtra("voltage") ?: ind

            // charging state: icons while charging, text otherwise
            val statusTxt = intent.getStringExtra("charging") ?: ind
            val showIcons = intent.getBooleanExtra("isCharging", false)
                && !intent.getBooleanExtra("isFull", false)
            val plug = intent.getStringExtra("plugType")
            boltIcon.visibility = if (showIcons) View.VISIBLE else View.GONE
            plugIcon.visibility = if (showIcons && plug != null) View.VISIBLE else View.GONE
            if (plug != null) {
                plugIcon.setImageResource(when (plug) {
                    "Dock" -> R.drawable.ico_dock
                    "Usb" -> R.drawable.ico_usb
                    "Wireless" -> R.drawable.ico_wireless
                    else -> R.drawable.ico_ac
                })
            }
            status.visibility = if (showIcons) View.GONE else View.VISIBLE
            status.text = statusTxt
            statusRow.contentDescription = statusTxt

            val tempC = intent.getDoubleExtra("tempC", Double.NaN)
            temperature.setTextColor(getColor(when {
                tempC.isNaN() -> R.color.foreground_strong
                tempC >= 40.0 -> R.color.temp_hot
                tempC >= 35.0 -> R.color.temp_warm
                else -> R.color.foreground_strong
            }))
        }
    }

    private fun serviceRunning(): Boolean {
        val serviceName = StatusService::class.java.name
        val activityManager = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        for (info in activityManager.getRunningServices(Int.MAX_VALUE)) {
            if (info.service.className == serviceName) {
                return true
            }
        }

        return false
    }

    @SuppressLint("ApplySharedPref")
    private fun initUi() {
        setContentView(R.layout.activity_main)

        boltIcon = findViewById(R.id.boltIcon)
        chargeLevel = findViewById(R.id.chargeLevel)
        chargingSince = findViewById(R.id.chargingSince)
        current = findViewById(R.id.current)
        energy = findViewById(R.id.energy)
        levelBar = findViewById(R.id.levelBar)
        plugIcon = findViewById(R.id.plugIcon)
        power = findViewById(R.id.power)
        rowTemperature = findViewById(R.id.rowTemperature)
        status = findViewById(R.id.status)
        statusRow = findViewById(R.id.statusRow)
        temperature = findViewById(R.id.temperature)
        timeToFullCharge = findViewById(R.id.timeToFullCharge)
        voltage = findViewById(R.id.voltage)

        rowTemperature.setOnClickListener {
            val settings = getSharedPreferences(settingsName, MODE_PRIVATE)
            settings
                .edit()
                .putBoolean("tempFahrenheit", !settings.getBoolean("tempFahrenheit", false))
                .commit()
            sendBroadcast(Intent().setPackage(packageName).setAction(settingsUpdateInd))
        }
    }


    private fun init() {
        if (getPerm(permission.POST_NOTIFICATIONS) == Perm.NotAsked)
            requestPerm(permission.POST_NOTIFICATIONS)

        if (!serviceRunning())
            startForegroundService(Intent(this, StatusService::class.java))

        initUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        debug("onCreate()")

        super.onCreate(savedInstanceState)

        init()
    }

    override fun onDestroy() {
        debug("onDestroy()")

        super.onDestroy()
    }

    override fun onPause() {
        debug("onPause()")

        unregisterReceiver(batteryReceiver)

        super.onPause()
    }

    override fun onResume() {
        debug("onResume()")

        super.onResume()

        registerReceiver(batteryReceiver, IntentFilter(batteryDataResp), RECEIVER_NOT_EXPORTED)
        sendBroadcast(Intent().setPackage(packageName).setAction(batteryDataReq))
    }

    fun onSettings(view: View) {
        startActivity(Intent(this, SettingsActivity::class.java))
    }
}
