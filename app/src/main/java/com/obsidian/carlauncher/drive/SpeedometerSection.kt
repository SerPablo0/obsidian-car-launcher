package com.obsidian.carlauncher.drive

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.obsidian.carlauncher.R
import com.obsidian.carlauncher.system.RootShell

/** The Speedometer card on the settings page. */
class SpeedometerSection(private val activity: Activity, root: View) {

    private val permission: TextView = root.findViewById(R.id.speedometer_permission)
    private val diagnostics: TextView = root.findViewById(R.id.speedometer_diagnostics)
    private var lastRootOutput: String = ""
    private val limitValue: TextView = root.findViewById(R.id.speed_limit_value)
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            renderDiagnostics()
            handler.postDelayed(this, DIAG_REFRESH_MS)
        }
    }

    init {
        root.findViewById<Switch>(R.id.speedometer_enabled).apply {
            isChecked = TripComputer.isEnabled(activity)
            setOnCheckedChangeListener { _, checked ->
                TripComputer.setEnabled(activity, checked)
                if (checked && !TripComputer.hasPermission(activity)) TripComputer.requestPermission(activity)
                render()
            }
        }
        permission.setOnClickListener { TripComputer.requestPermission(activity) }
        root.findViewById<View>(R.id.speed_limit_row).setOnClickListener { askLimit() }
        root.findViewById<Switch>(R.id.speed_limit_beep).apply {
            isChecked = TripComputer.isBeepEnabled(activity)
            setOnCheckedChangeListener { _, checked -> TripComputer.setBeepEnabled(activity, checked) }
        }
        root.findViewById<Switch>(R.id.drive_auto).apply {
            isChecked = TripComputer.isAutoDriveEnabled(activity)
            setOnCheckedChangeListener { _, checked -> TripComputer.setAutoDriveEnabled(activity, checked) }
        }
        root.findViewById<TextView>(R.id.drive_auto_desc).text =
            activity.getString(R.string.settings_drive_auto_desc, TripComputer.AUTO_DRIVE_KMH)
        render()
        root.findViewById<View>(R.id.speedometer_test_serial).setOnClickListener {
            (it as? android.widget.Button)?.isEnabled = false
            diagnostics.text = "Testing GPS serial /dev/ttyS4..."
            val cmds = listOf(
                "echo '=== service status ==='",
                "getprop init.svc.gps-daemon",
                "getprop init.svc.gps-daemon31",
                "echo '=== find singleton msg ==='",
                "grep -rl 'GPS Daemon Process is already running' / 2>/dev/null | head",
                "echo '=== gps data dir ==='",
                "ls -la /data/system/gps/ 2>&1",
                "echo '=== sockets ==='",
                "ls -la /dev/socket/gps* /dev/socket/rilgps* 2>&1",
                "echo '=== ps gps ==='",
                "ps -A 2>/dev/null | grep -iE 'gps|glgps|gnss'",
            )
            RootShell.runAsync(activity, cmds) { result ->
                activity.runOnUiThread {
                    (root.findViewById<View>(R.id.speedometer_test_serial) as? android.widget.Button)?.isEnabled = true
                    lastRootOutput = (result?.output ?: "no root access") + "\n(exit=${result?.exitCode})"
                    renderDiagnostics()
                }
            }
        }
        root.findViewById<View>(R.id.speedometer_copy_diag).setOnClickListener {
            val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("ObsidianDiagnostics", diagnostics.text))
            android.widget.Toast.makeText(activity, "Copied to clipboard", android.widget.Toast.LENGTH_SHORT).show()
        }
        root.findViewById<View>(R.id.speedometer_fix_gps).setOnClickListener {
            (it as? android.widget.Button)?.isEnabled = false
            diagnostics.text = "Restarting GPS service..."
            val cmds = listOf(
                "echo '=== hw/product ==='",
                "echo \"hw_ver=$(cat /sys/devices/platform/sw-board-ctrl/hw_ver 2>/dev/null)\"",
                "echo \"product_type=$(getprop ro.product.type)\"",
                "echo '=== gps binaries ==='",
                "ls -l /system/bin/glgps* /system/bin/check_and_start_gps.sh /system/etc/gpsconfig*.xml 2>&1",
                "echo '=== gpsconfig.xml ==='",
                "cat /system/etc/gpsconfig.xml 2>/dev/null",
                "echo '=== serial/tty devices ==='",
                "ls -l /dev/ttyS* /dev/ttyMT* /dev/gnss* 2>&1",
                "echo '=== glgps_31 link check ==='",
                "LD_LIBRARY_PATH=/system/lib:/vendor/lib /system/bin/glgps_31 --help 2>&1 | head -5",
                "echo '=== try start gps-daemon ==='",
                "setprop ctl.start gps-daemon",
                "sleep 3",
                "ps -A 2>/dev/null | grep -iE 'glgps|gnss' || echo 'no gps process'",
                "getprop init.svc.gps-daemon",
                "echo '=== selinux ==='",
                "getenforce 2>&1",
                "echo '=== recent gps logs ==='",
                "logcat -d 2>/dev/null | grep -iE 'glgps|gps-daemon|gnss|gps' | tail -25",
            )
            RootShell.runAsync(activity, cmds) { result ->
                activity.runOnUiThread {
                    (root.findViewById<View>(R.id.speedometer_fix_gps) as? android.widget.Button)?.isEnabled = true
                    lastRootOutput = (result?.output ?: "no root access") + "\n(exit=${result?.exitCode})"
                    renderDiagnostics()
                    TripComputer.refresh()
                }
            }
        }
        handler.post(ticker)
    }

    /** Also called when the settings page returns and after a permission answer. */
    fun render() {
        val missing = TripComputer.isEnabled(activity) && !TripComputer.hasPermission(activity)
        permission.visibility = if (missing) View.VISIBLE else View.GONE
        val limit = TripComputer.speedLimit(activity)
        limitValue.text = if (limit > 0) {
            activity.getString(R.string.settings_speed_limit_value, limit)
        } else {
            activity.getString(R.string.settings_speed_limit_off)
        }
        renderDiagnostics()
    }

    private fun renderDiagnostics() {
        val gps = TripComputer.gpsDiagnostics(activity)
        diagnostics.text = if (lastRootOutput.isEmpty()) gps else gps + "\n\n--- root output ---\n" + lastRootOutput
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
    }

    private fun askLimit() {
        val limit = TripComputer.speedLimit(activity)
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 22f
            hint = activity.getString(R.string.settings_speed_limit_hint)
            if (limit > 0) setText(limit.toString())
        }
        val pad = (24 * activity.resources.displayMetrics.density).toInt()
        val padded = LinearLayout(activity).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.settings_speed_limit_title)
            .setView(padded)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val kmh = input.text.toString().toIntOrNull() ?: 0
                TripComputer.setSpeedLimit(activity, kmh.coerceIn(0, MAX_LIMIT_KMH))
                render()
            }
            .setNeutralButton(R.string.settings_speed_limit_turn_off) { _, _ ->
                TripComputer.setSpeedLimit(activity, 0)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private companion object {
        const val MAX_LIMIT_KMH = 240
        const val DIAG_REFRESH_MS = 2_000L
    }
}
