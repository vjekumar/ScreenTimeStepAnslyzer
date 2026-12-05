package com.example.screentimeapp

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var statusText: TextView
    private lateinit var summaryText: TextView
    private lateinit var feedbackText: TextView
    private lateinit var watchedContainer: LinearLayout
    private lateinit var allAppsText: TextView
    private lateinit var permissionBtn: Button

    private var sensorManager: SensorManager? = null
    private var stepSensor: Sensor? = null
    private var todaySteps: Int = 0

    private val prefs by lazy { getSharedPreferences("screen_time_prefs", Context.MODE_PRIVATE) }

    private val defaultWatched = linkedSetOf("WhatsApp", "Instagram", "Facebook", "YouTube", "Phone")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        stepSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F4F6F9"))
            setPadding(32, 32, 32, 48)
        }

        val statusCard = createCard()
        statusText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#1E40AF"))
        }
        permissionBtn = Button(this).apply {
            text = "Grant Usage Access"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
        }
        val refreshBtn = Button(this).apply {
            text = "Refresh Report"
            setOnClickListener { refreshAll() }
        }
        statusCard.addView(statusText)
        statusCard.addView(permissionBtn)
        statusCard.addView(refreshBtn)
        root.addView(statusCard)

        val reportCard = createCard()
        reportCard.addView(createHeading("Today's Report"))
        summaryText = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 8, 0, 12)
        }
        feedbackText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#065F46"))
            setBackgroundColor(Color.parseColor("#ECFDF5"))
            setPadding(24, 20, 24, 20)
        }
        reportCard.addView(summaryText)
        reportCard.addView(feedbackText)
        root.addView(reportCard)

        val watchedCard = createCard()
        watchedCard.addView(createHeading("Watched Apps (Tap × to Remove)"))

        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 16)
        }
        val addInput = EditText(this).apply {
            hint = "Add app name (e.g. Chrome)"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val addBtn = Button(this).apply {
            text = "+ Add"
            setOnClickListener {
                val name = addInput.text.toString().trim()
                if (name.isNotEmpty()) {
                    val list = getWatchedApps()
                    if (list.none { it.equals(name, ignoreCase = true) }) {
                        list.add(name)
                        saveWatchedApps(list)
                    }
                    addInput.setText("")
                    refreshAll()
                }
            }
        }
        addRow.addView(addInput)
        addRow.addView(addBtn)
        watchedCard.addView(addRow)

        watchedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        watchedCard.addView(watchedContainer)
        root.addView(watchedCard)

        val allCard = createCard()
        allCard.addView(createHeading("All Detected Apps Today"))
        allAppsText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#374151"))
            setPadding(0, 8, 0, 0)
        }
        allCard.addView(allAppsText)
        root.addView(allCard)

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)

        requestStepPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        stepSensor?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        refreshAll()
    }

    override fun onPause() {
        super.onPause()
        sensorManager?.unregisterListener(this)
    }

    private fun requestStepPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACTIVITY_RECOGNITION
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.ACTIVITY_RECOGNITION),
                    100
                )
            }
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_STEP_COUNTER) {
            val totalSinceBoot = event.values[0].toInt()
            val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
            val savedDay = prefs.getString("step_day", "")
            var baseline = prefs.getInt("step_baseline", -1)

            if (savedDay != todayKey || baseline < 0 || totalSinceBoot < baseline) {
                baseline = totalSinceBoot
                prefs.edit()
                    .putString("step_day", todayKey)
                    .putInt("step_baseline", baseline)
                    .apply()
            }
            todaySteps = (totalSinceBoot - baseline).coerceAtLeast(0)
            prefs.edit().putInt("today_steps", todaySteps).apply()
            refreshAll()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun hasUsagePermission(): Boolean {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun getWatchedApps(): MutableList<String> {
        val saved = prefs.getString("watched_apps", null)
        return if (saved == null) {
            defaultWatched.toMutableList()
        } else {
            saved.split("|").filter { it.isNotBlank() }.toMutableList()
        }
    }

    private fun saveWatchedApps(list: List<String>) {
        prefs.edit().putString("watched_apps", list.joinToString("|")).apply()
    }

    private fun getAppLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    private fun formatMinutes(mins: Long): String {
        val h = mins / 60
        val m = mins % 60
        return "${h}h ${m}m"
    }

    private fun refreshAll() {
        todaySteps = prefs.getInt("today_steps", todaySteps)
        val hasPerm = hasUsagePermission()
        permissionBtn.visibility = if (hasPerm) Button.GONE else Button.VISIBLE
        statusText.text = if (hasPerm) {
            "Usage tracking active. Tap Refresh anytime to update."
        } else {
            "Usage Access is required so this app can automatically read your phone's app usage."
        }

        val appMinutes = linkedMapOf<String, Long>()
        if (hasPerm) {
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val stats = usm.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                cal.timeInMillis,
                System.currentTimeMillis()
            )
            for (item in stats) {
                val mins = item.totalTimeInForeground / 60_000L
                if (mins > 0) {
                    val label = getAppLabel(item.packageName)
                    appMinutes[label] = (appMinutes[label] ?: 0L) + mins
                }
            }
        }

        val sortedApps = appMinutes.entries.sortedByDescending { it.value }
        val totalScreenMins = sortedApps.sumOf { it.value }
        val idleMins = (1440L - totalScreenMins).coerceAtLeast(0L)

        summaryText.text = "Screen Time: ${formatMinutes(totalScreenMins)}\n" +
            "Phone-Free / Idle Time: ${formatMinutes(idleMins)}\n" +
            "Today's Steps: $todaySteps"

        val topApp = sortedApps.firstOrNull()
        val msg = StringBuilder()
        if (!hasPerm) {
            msg.append("Grant Usage Access above to start automatic tracking.")
        } else if (totalScreenMins == 0L) {
            msg.append("Very little screen time recorded so far today—great job staying unplugged!")
        } else {
            when {
                totalScreenMins <= 120 -> msg.append("Great balance! Screen time is under 2 hours.")
                totalScreenMins <= 240 -> msg.append("Moderate usage today. Watch out for quick mindless check-ins.")
                else -> msg.append("High screen time today. Try scheduling a 1-hour phone-free break.")
            }
            if (topApp != null) {
                msg.append(" Top app: ${topApp.key} (${formatMinutes(topApp.value)}).")
            }
        }
        if (todaySteps >= 8000) {
            msg.append(" Daily 8,000-step goal reached!")
        } else if (todaySteps > 0) {
            msg.append(" ${8000 - todaySteps} steps left to reach 8,000.")
        }
        feedbackText.text = msg.toString()

        watchedContainer.removeAllViews()
        val watched = getWatchedApps()
        for (appName in watched) {
            val matchedMins = sortedApps.firstOrNull {
                it.key.contains(appName, ignoreCase = true)
            }?.value ?: 0L

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 8, 0, 8)
            }
            val label = TextView(this).apply {
                text = "$appName: ${formatMinutes(matchedMins)}"
                textSize = 15f
                setTextColor(Color.parseColor("#111827"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val removeBtn = Button(this).apply {
                text = "×"
                setOnClickListener {
                    val updated = getWatchedApps()
                    updated.removeAll { it.equals(appName, ignoreCase = true) }
                    saveWatchedApps(updated)
                    refreshAll()
                }
            }
            row.addView(label)
            row.addView(removeBtn)
            watchedContainer.addView(row)
        }

        allAppsText.text = if (!hasPerm) {
            "Waiting for Usage Access permission..."
        } else if (sortedApps.isEmpty()) {
            "No apps over 1 minute recorded yet today."
        } else {
            sortedApps.joinToString("\n") { "${it.key}: ${formatMinutes(it.value)}" }
        }
    }

    private fun createCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 32, 36, 32)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = 28f
                setStroke(2, Color.parseColor("#E5E7EB"))
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            params.setMargins(0, 0, 0, 28)
            layoutParams = params
        }
    }

    private fun createHeading(title: String): TextView {
        return TextView(this).apply {
            text = title
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, 8)
        }
    }
}
