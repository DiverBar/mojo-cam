// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.Context

object Settings {
    private fun p(c: Context) = c.getSharedPreferences("camremote", Context.MODE_PRIVATE)

    /**
     * Camera phone: the one key all viewers shared before 1.0, or null on a camera set up with 1.0. Read once, when
     * the viewer list is first made (it becomes "Phones from before 1.0"); never made any more.
     */
    fun oldSharedKey(c: Context): String? = p(c).getString("camera_key", null)

    /** Camera phone: the key of its own viewer ("This camera phone" on the viewer list; never shown or shared). */
    fun cameraOwnKey(c: Context): String {
        p(c).getString("camera_own_key", null)?.let { return it }
        val k = newCameraKey()
        p(c).edit().putString("camera_own_key", k).commit()
        return k
    }

    /** Camera phone: the viewer list ([ViewerList.encode]); commit, so a removal is saved before it's reported. */
    fun viewerList(c: Context): String? = p(c).getString("viewers", null)
    fun setViewerList(c: Context, text: String) { p(c).edit().putString("viewers", text).commit() }

    /** Camera phone: fingerprint of its certificate (see CameraIdentity); null until first made. */
    fun certFingerprint(c: Context): String? = p(c).getString("cert_fp", null)
    fun setCertFingerprint(c: Context, fp: String) = p(c).edit().putString("cert_fp", fp).apply()

    /** Camera phone: size (0.4..1 of the screen width) and place (0..1 each way) of the "Connect a viewer"
     *  code, so it can sit clear of a cracked part of the screen. Remembered for next time. */
    fun qrPlace(c: Context) = Triple(
        p(c).getFloat("qr_scale", 1f).coerceIn(0.4f, 1f), p(c).getFloat("qr_x", 0.5f).coerceIn(0f, 1f), p(c).getFloat("qr_y", 0f).coerceIn(0f, 1f)
    )
    fun setQrPlace(c: Context, scale: Float, x: Float, y: Float) =
        p(c).edit().putFloat("qr_scale", scale).putFloat("qr_x", x).putFloat("qr_y", y).apply()

    /** Forgets the PINs of v0.5 and older (camera's own and a viewer's saved one). */
    fun dropOldSecrets(c: Context) {
        if (p(c).contains("pin") || p(c).contains("remote_pin")) p(c).edit().remove("pin").remove("remote_pin").apply()
    }

    fun useSd(c: Context) = p(c).getBoolean("use_sd", false)
    fun setUseSd(c: Context, v: Boolean) = p(c).edit().putBoolean("use_sd", v).apply()

    /** Viewer: is the Listen switch on? (off until the user turns it on) */
    fun listen(c: Context) = p(c).getBoolean("listen", false)
    fun setListen(c: Context, v: Boolean) = p(c).edit().putBoolean("listen", v).apply()

    /** Camera phone: what to come back to after a restart (see AutoStart.kt). */
    fun resumeState(c: Context) = ResumeState.parse(p(c).getString("resume", null))
    fun record(c: Context, event: AutoEvent) {
        val next = nextResumeState(resumeState(c), event)
        p(c).edit().putString("resume", next.name.lowercase()).commit()   // commit: saved before a sudden power cut
    }

    /** Camera phone: what the camera does when nobody is watching (see CameraModes.kt). Off at first. */
    fun idle(c: Context) = IdleSetting.parse(p(c).getString("idle", null))
    fun setIdle(c: Context, v: IdleSetting) {
        p(c).edit().putString("idle", v.name.lowercase()).commit()   // commit: saved before a sudden power cut
    }

    /** Camera phone: how big a change counts as motion. Medium at first. */
    fun sensitivity(c: Context) = Sensitivity.parse(p(c).getString("sensitivity", null)) ?: Sensitivity.MEDIUM
    fun setSensitivity(c: Context, v: Sensitivity) {
        p(c).edit().putString("sensitivity", v.name.lowercase()).commit()
    }

    /** Camera phone: the marked areas to watch (none = the whole picture). */
    fun areas(c: Context) = parseAreas(p(c).getString("areas", null)) ?: emptyList()
    fun setAreas(c: Context, a: List<MotionArea>) {
        p(c).edit().putString("areas", formatAreas(a)).commit()
    }

    /** Camera phone: extra quarter turns clockwise for a phone mounted on its side (0..3). */
    fun rotate(c: Context) = p(c).getInt("rotate", 0).coerceIn(0, 3)
    fun setRotate(c: Context, turns: Int) {
        p(c).edit().putInt("rotate", turns.coerceIn(0, 3)).commit()
    }

    /** Viewer: the camera this phone scanned (address, key, fingerprint); null until it has scanned one. */
    fun pairing(c: Context): PairInfo? {
        val h = p(c).getString("remote_host", null)?.takeIf { it.isNotBlank() } ?: return null
        val k = p(c).getString("remote_key", null) ?: return null
        val f = p(c).getString("remote_fp", null) ?: return null
        return PairInfo(h, k, f)
    }
    fun savePairing(c: Context, pi: PairInfo) =
        p(c).edit().putString("remote_host", pi.host).putString("remote_key", pi.key).putString("remote_fp", pi.fingerprint).commit()
    /** Away-access code (WireGuard settings, holds this phone's private key): private storage only, never shown. */
    fun awayCode(c: Context): String? = p(c).getString("away_code", null)
    fun saveAwayCode(c: Context, text: String) = p(c).edit().putString("away_code", text).apply()
    fun clearAwayCode(c: Context) = p(c).edit().remove("away_code").remove("last_check_in").apply()

    /** Viewer: when this phone last checked in with the home computer (epoch ms; 0 = never). */
    fun lastCheckInMs(c: Context): Long = p(c).getLong("last_check_in", 0L)
    fun setLastCheckInMs(c: Context, ms: Long) = p(c).edit().putLong("last_check_in", ms).apply()

    /** "Forget this camera": the camera, and with it any guest access, are forgotten. */
    fun clearPairing(c: Context) = p(c).edit().remove("remote_host").remove("remote_key").remove("remote_fp")
        .remove("guest_ends").remove("guest_listen").apply()

    /** Viewer: set when this phone joined its camera with a guest invite; null on an owner's phone. */
    fun guestAccess(c: Context): GuestAccess? {
        val ends = p(c).getLong("guest_ends", -1L).takeIf { it >= 0 } ?: return null
        return GuestAccess(ends, p(c).getBoolean("guest_listen", false))
    }
    fun saveGuestAccess(c: Context, g: GuestAccess?) {
        val e = p(c).edit()
        if (g == null) e.remove("guest_ends").remove("guest_listen") else e.putLong("guest_ends", g.endsMs).putBoolean("guest_listen", g.listen)
        e.commit()
    }

    /** Viewer: which camera-battery warnings were already shown in this discharge. */
    fun batteryWarnState(c: Context) =
        BatteryWarnState(p(c).getBoolean("bat_warned_low", false), p(c).getBoolean("bat_warned_very_low", false))
    fun setBatteryWarnState(c: Context, s: BatteryWarnState) =
        p(c).edit().putBoolean("bat_warned_low", s.warnedLow).putBoolean("bat_warned_very_low", s.warnedVeryLow).apply()

    /** Viewer: was the camera plugged in at the last check (-1 = not known), and was "hot" already shown. */
    fun powerWarnState(c: Context) = PowerWarnState(
        when (p(c).getInt("pw_last_plugged", -1)) { 1 -> true; 0 -> false; else -> null },
        p(c).getBoolean("pw_warned_hot", false)
    )
    fun setPowerWarnState(c: Context, s: PowerWarnState) = p(c).edit()
        .putInt("pw_last_plugged", when (s.lastPlugged) { true -> 1; false -> 0; null -> -1 })
        .putBoolean("pw_warned_hot", s.warnedHot).apply()

    /** Viewer: since when the camera has been silent, and whether "hasn't answered for 30 minutes" was shown (0.9.3). */
    fun silenceState(c: Context) = SilenceState(p(c).getLong("silent_since", 0L), p(c).getBoolean("silent_warned", false))
    fun setSilenceState(c: Context, s: SilenceState) =
        p(c).edit().putLong("silent_since", s.silentSinceMs).putBoolean("silent_warned", s.warned).apply()

    /** Viewer: the "allow notifications?" question was already asked once. */
    fun notifAsked(c: Context) = p(c).getBoolean("notif_asked", false)
    fun setNotifAsked(c: Context) = p(c).edit().putBoolean("notif_asked", true).apply()
}

/** Shared in-process state read by the UI. */
object CameraState {
    @Volatile var running = false
    @Volatile var recording = false
    @Volatile var startedAt = 0L
    @Volatile var error: String? = null
    @Volatile var liveAvailable = false   // true when the camera could add live-view frames alongside recording
    @Volatile var listeners = 0           // viewers listening to the microphone right now
    @Volatile var sound: String? = null    // an attention sound playing right now (not someone talking)
    @Volatile var talking = false         // the viewer's voice is playing on the speaker (walkie-talkie)
    @Volatile var mode = CameraMode.OFF   // what the camera is doing now (see CameraModes.kt)
    @Volatile var watchFps = 0            // steady frame rate the camera opens at; 0 = the phone's default
    @Volatile var motionNow = false       // movement seen in the last 2 s (only while watching for motion)
    @Volatile var tooDark = false         // the picture is too dark to watch for motion
    @Volatile var motionRecording = false // the current recording was started by motion (not by a person)
}
