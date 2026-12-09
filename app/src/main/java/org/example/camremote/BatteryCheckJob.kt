// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject

/**
 * Viewer side: about every 15 minutes Android runs this job, which asks the saved camera for its
 * status once (directly, or through the away tunnel when that's set up) and shows a notification when the camera's battery is low.
 * Problems are silent and retried next time, except a camera that has been silent for 30 minutes (0.9.3, CameraSilence.kt).
 */
class BatteryCheckJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            try { check() } catch (e: Exception) { /* silent: next run tries again */ }
            finally { jobFinished(params, false) }
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    /** The camera's status body, or null when it didn't answer with 200. */
    private fun status(pair: PairInfo): String? = try {
        val c = CameraLink(pair) { reachesCameraAway(this) }.open("status")   // away: longer timeouts
        try { if (c.responseCode != 200) null else c.inputStream.bufferedReader().use { it.readText() } }
        finally { c.disconnect() }
    } catch (e: Exception) { null }

    /** What asking through home found: the camera's reply (or null), and whether the home computer answered at all. */
    private class ThroughHome(val body: String?, val homeAnswered: Boolean)

    /**
     * Away from home (0.9): briefly opens the private connection home, asks once, closes it again — only when
     * away access is set up and Android's permission was already given (a background job never asks).
     */
    private fun statusThroughHome(pair: PairInfo): ThroughHome {
        val none = ThroughHome(null, false)
        val code = Settings.awayCode(this) ?: return none
        val tunnel = AwayTunnel.get(this)
        val route = awayRoute(wifiNets(this), pair.host, true, otherVpnOn(vpnOn(this) && !tunnel.deskUp, tunnel.isUp), directFailed = true)
        if (!batteryJobStartsTunnel(route, android.net.VpnService.prepare(this) == null, tunnel.isUp)) return none
        tunnel.up(code).exceptionOrNull()?.let {   // 0.9.3: logged (the code itself never is), still no pop-up
            android.util.Log.w("CamRemote", "battery check: ${it.message}"); return none
        }
        return try {
            val body = status(pair)
            ThroughHome(body, body != null || homeAnsweredRecently(tunnel.latestHandshakeMs(), System.currentTimeMillis()))
        } finally { tunnel.down() }
    }

    private fun check() {
        val pair = Settings.pairing(this) ?: return
        if (!backgroundChecksWanted(Settings.guestAccess(this))) return
        val direct = status(pair)
        val home = if (direct == null) statusThroughHome(pair) else null
        // At home and the camera answered directly: maybe check in with the home computer (at most hourly, silent)
        if (direct != null && onCameraNetwork(wifiNets(this), pair.host)) HomeCheckIn.runNow(this)
        val body = direct ?: home?.body
        // 0.9.3: "the camera hasn't answered for 30 minutes" (CameraSilence.kt)
        val verdict = checkVerdict(body != null, onCameraNetwork(wifiNets(this), pair.host), home?.homeAnswered == true)
        val (silence, silenceState) = decideSilence(Settings.silenceState(this), verdict, System.currentTimeMillis())
        Settings.setSilenceState(this, silenceState)
        when (silence) {
            SilenceAction.WARN -> notify(CAMERA_SILENT_TEXT, ID_SILENT)
            SilenceAction.CLEAR -> NotificationManagerCompat.from(this).cancel(ID_SILENT)
            SilenceAction.NONE -> {}
        }
        if (body == null) return
        val b = JSONObject(body).optJSONObject("battery") ?: return   // older camera: nothing to check
        val level = b.optInt("level", -1)
        val (warning, state) = decideBatteryWarning(level, b.optBoolean("charging"), Settings.batteryWarnState(this))
        Settings.setBatteryWarnState(this, state)
        if (warning != BatteryWarning.NONE) notify(batteryWarningText(warning, level), JOB_ID)

        // Unplugged / hot (0.8.3): the camera already sends "charging" (= plugged in) and "tempC".
        val plugged = if (b.has("charging")) b.optBoolean("charging") else null
        val tempC = if (b.has("tempC")) b.optDouble("tempC", 0.0) else null
        val (power, powerState) = decidePowerWarnings(plugged, tempC, Settings.powerWarnState(this))
        Settings.setPowerWarnState(this, powerState)
        for (w in power) {
            notify(powerWarningText(w, level, tempC), if (w == PowerWarning.UNPLUGGED) ID_UNPLUGGED else ID_HOT)
        }
    }

    private fun notify(text: String, id: Int) {
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel(CHANNEL, "Camera battery", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).putExtra(EXTRA_OPEN, OPEN_REMOTE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("Mojo Cam")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(this).notify(id, n) } catch (e: SecurityException) { }   // same id: "very low" replaces "low"
    }

    companion object {
        const val JOB_ID = 4201
        const val ID_UNPLUGGED = 4202   // own ids: an "unplugged" doesn't replace a "low battery"
        const val ID_HOT = 4203
        const val ID_SILENT = 4204   // "the camera hasn't answered for 30 minutes" (0.9.3)
        const val CHANNEL = "camera_battery"
        const val EXTRA_OPEN = "open"
        const val OPEN_REMOTE = "remote"

        /** Stops the 15-minute check (the camera was forgotten). */
        fun cancel(c: Context) = (c.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).cancel(JOB_ID)

        /** Starts the 15-minute check once a camera is saved; leaves an already scheduled check alone. */
        fun schedule(c: Context) {
            if (Settings.pairing(c) == null) return
            if (!backgroundChecksWanted(Settings.guestAccess(c))) return   // a guest's phone gets no background checks
            val js = c.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (js.getPendingJob(JOB_ID) != null) return
            js.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(c, BatteryCheckJob::class.java))
                    .setPeriodic(15 * 60 * 1000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build()
            )
        }
    }
}
