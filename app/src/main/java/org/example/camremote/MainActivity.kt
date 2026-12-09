// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.net.VpnService
import android.text.format.DateUtils
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.view.PreviewView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import org.json.JSONObject
import java.net.URLEncoder
import java.time.ZoneId
import java.util.concurrent.Executors

private const val HEADING_SP = 20f

class MainActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var refresh: (() -> Unit)? = null          // once a second while a screen is open
    private var statusRefresh: (() -> Unit)? = null    // every tick (Remote: asks for status when its Pacer says so)
    private val everySecond = Pacer(1_000)
    private var discovery: NsdDiscovery? = null
    private var finder: CameraFinder? = null   // looks for the paired camera at a new address
    // 0.9.12: on the tunnel at home after a camera hiccup, listen for the camera's own Wi-Fi announcement and go
    // back to the direct way when it's heard (BackToDirect; docs/superpowers/specs/2026-12-01-back-to-direct-design.md)
    private val backToDirect = BackToDirect()
    private var homeListener: NsdDiscovery? = null
    private val homeListenerPacer = Pacer(30_000)   // listening starts again every 30 s, in case an announcement was missed
    private fun stopHomeListener() { homeListener?.stop(); homeListener = null }
    private var live: LiveViewer? = null   // remote screen's live picture stream
        set(v) { field = v; mediaChanged() }

    private val ticker = object : Runnable {
        override fun run() {
            if (everySecond.due(now())) { refresh?.invoke(); away.downIfIdle(now()) }
            statusRefresh?.invoke()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private var onMicAnswer: ((Boolean) -> Unit)? = null
    private val micLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> onMicAnswer?.invoke(ok) }

    private val notifLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }   // battery warnings work either way

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (granted(Manifest.permission.CAMERA)) launchService()
            else Toast.makeText(this, "Camera permission is required", Toast.LENGTH_LONG).show()
        }

    private val scanPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) showScan(scanAway) else Toast.makeText(this, "Camera permission is needed to scan.", Toast.LENGTH_LONG).show()
        }

    // ---- away access (0.9): the private connection home, only for CamRemote and only to the camera
    private val away by lazy { AwayTunnel.get(this) }
    private var scanAway = false   // the scan screen is reading the laptop's away code, not the camera's
    private val vpnLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            if (r.resultCode == RESULT_OK) scanCamera(away = true)
            else Toast.makeText(this, problemText(ConnectProblem.VPN_REFUSED), Toast.LENGTH_LONG).show()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Settings.dropOldSecrets(this)
        showHome()
        BatteryCheckJob.schedule(this)
        if (opensRemote(intent)) showRemote()
        if (intent.hasCategory(Intent.CATEGORY_HOME)) onHomeLaunch()
    }

    /** Tapping a camera-battery notification opens the Remote screen. */
    private fun opensRemote(i: Intent?) = i?.getStringExtra(BatteryCheckJob.EXTRA_OPEN) == BatteryCheckJob.OPEN_REMOTE

    // Pressing Home while CamRemote is the home screen (singleTask) arrives here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (opensRemote(intent)) showRemote()
        if (intent.hasCategory(Intent.CATEGORY_HOME)) onHomeLaunch()
    }

    override fun onResume() {
        super.onResume(); watchIdle.touched(now())
        // back in the app on the Remote screen: a due check-in goes first (live view and listening were stopped in
        // onPause and wait for it); HomeCheckIn itself checks home Wi-Fi, the hourly limit and the rest
        if (remoteScreen != null && screen === remoteScreen) HomeCheckIn.maybe(this)
        handler.post(ticker); resumePlayer?.invoke()
    }

    // Live view and listening pause after 30 minutes with no touches (see WatchIdle); any touch counts.
    private val watchIdle = WatchIdle()
    private fun now() = android.os.SystemClock.elapsedRealtime()
    override fun onUserInteraction() { super.onUserInteraction(); watchIdle.touched(now()) }
    override fun onPause() {   // refresh / resumePlayer start things again on resume
        handler.removeCallbacks(ticker); stopLive(); stopTalk(); stopListen(); pausePlayer?.invoke()
        away.down()   // leaving CamRemote: the connection home closes (other apps never used it anyway)
        stopHomeListener()
        HomeCheckIn.mediaBusy = false   // all stopped above; also set by mediaChanged

        super.onPause()
    }
    override fun onDestroy() { discovery?.stop(); finder?.stop(); stopHomeListener(); stopLive(); stopPlayer(); io.shutdown(); super.onDestroy() }

    // ---- small UI helpers --------------------------------------------------------------------

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(20), dp(20), dp(20))
    }
    private fun label(s: String, size: Float = 16f) = TextView(this).apply {
        text = s; textSize = size; setPadding(0, dp(8), 0, dp(8))
    }
    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; setOnClickListener { onClick() }
    }
    /** Views side by side in equal shares of the width, all as tall as the tallest (a label that wraps to two lines). */
    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)) }
    }
    /** Remote mode, Listen, Motion and Sensitivity: one heading size and the highlight colour (user's choice). */
    private fun TextView.asHeading(): TextView = apply { textSize = HEADING_SP; setTextColor(accentColor()) }
    /** The Listen switch reads "Listening" in red while switched on, "Listen" as a heading when off (user's choice). */
    private fun showListenState(sw: TextView, on: Boolean) {
        sw.text = if (on) "Listening" else "Listen"
        sw.setTextColor(if (on) 0xFFD32F2F.toInt() else accentColor())
    }
    /** The theme's highlight colour (the one a ticked Sensitivity choice uses), for section headers. */
    private fun accentColor(): Int = android.util.TypedValue().also {
        theme.resolveAttribute(androidx.appcompat.R.attr.colorAccent, it, true)
    }.data
    /** The "RECORDING h:mm:ss" line of the status in red, so it stands out; other text unchanged. */
    private fun withRedRecordingLine(text: String): CharSequence {
        val end = recordingLineEnd(text) ?: return text
        return android.text.SpannableString(text).apply {
            setSpan(android.text.style.ForegroundColorSpan(0xFFD32F2F.toInt()), 0, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    private fun show(root: View) = setContentView(ScrollView(this).apply { addView(root) })

    private fun leaveScreen() {
        refresh = null
        statusRefresh = null
        handler.removeCallbacks(closeConnect)
        closeInvite?.let { handler.removeCallbacks(it) }; closeInvite = null
        connectEntry?.let { CameraViewers.get(this).removeIfUnused(it) }   // a "Connect a viewer" code nobody used
        connectEntry = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        discovery?.stop(); discovery = null
        finder?.stop(); finder = null
        stopHomeListener()
        stopLive()
        stopPlayer()
        stopTalk()
        stopListen()
        scanner?.stop(); scanner = null
        screen = Any()   // answers that arrive for the old screen are ignored
    }

    private var screen: Any = Any()
    private var justScanned = false   // a code was just scanned: say "Connected" when the camera first answers
    private var scanner: QrScanner? = null
    private var player: ExoPlayer? = null
    private var pausePlayer: (() -> Unit)? = null
    private var resumePlayer: (() -> Unit)? = null

    private fun stopPlayer() {
        player?.release(); player = null
        pausePlayer = null; resumePlayer = null
    }

    private fun stopLive() { live?.stop(); live = null }

    private var talker: TalkSender? = null
        set(v) { field = v; mediaChanged() }
    private var afterTalk: (() -> Unit)? = null   // puts the talk button back to "Hold to talk"
    private fun stopTalk() { talker?.stop(); talker = null; afterTalk?.invoke() }

    private var listener: ListenPlayer? = null   // viewer playing the camera's microphone
        set(v) { field = v; mediaChanged() }

    /** No check-in with the home computer while live view, talk or listen runs (its short VPN could cut them). */
    private fun mediaChanged() { HomeCheckIn.mediaBusy = live != null || talker != null || listener != null }
    private fun stopListen() { listener?.stop(); listener = null }

    // ---- home --------------------------------------------------------------------------------

    private fun showHome() {
        leaveScreen()
        val root = column()
        root.addView(label("Mojo Cam", 28f))
        root.addView(label("Use this phone as:"))
        root.addView(button("Camera (records video)") { showCamera() })
        root.addView(button("Remote (controls a camera)") { showRemote() })
        show(root)
    }

    // ---- camera mode -------------------------------------------------------------------------

    private fun showCamera() {
        leaveScreen()
        val root = column()
        val info = label("")
        val status = label("")
        val toggle = button("") { }

        root.addView(label("Camera mode", 24f))
        root.addView(info)

        val rg = RadioGroup(this)
        val rbInternal = RadioButton(this).apply { text = "Internal storage"; id = View.generateViewId() }
        val hasSd = Storage.hasSd(this)
        val rbSd = RadioButton(this).apply {
            text = if (hasSd) "SD card" else "SD card (not found)"; id = View.generateViewId(); isEnabled = hasSd
        }
        rg.addView(rbInternal); rg.addView(rbSd)
        rg.check(if (Settings.useSd(this) && hasSd) rbSd.id else rbInternal.id)
        rg.setOnCheckedChangeListener { _, id -> Settings.setUseSd(this, id == rbSd.id) }
        root.addView(label("Save videos to:"))
        root.addView(rg)

        toggle.setOnClickListener {
            if (CameraState.running) {
                Settings.record(this, AutoEvent.CAMERA_STOPPED)   // stays off after a restart
                stopService(Intent(this, CameraService::class.java))
            } else {
                Settings.record(this, AutoEvent.CAMERA_STARTED)
                ensurePermsThenStart()
            }
        }
        root.addView(toggle)
        root.addView(button("Connect a viewer") { showConnectViewer() })
        root.addView(button("Viewers") { showCameraViewers() })   // 1.0: replaces "Disconnect all viewers"
        root.addView(Switch(this).apply {
            text = "Watch for motion when nobody is watching"
            textSize = 16f
            isChecked = Settings.idle(this@MainActivity) == IdleSetting.WATCH
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, on -> Settings.setIdle(this@MainActivity, if (on) IdleSetting.WATCH else IdleSetting.OFF) }
        })
        root.addView(label("Uses more battery.", 13f))
        root.addView(Switch(this).apply {
            text = "Start by itself after a restart"
            textSize = 16f
            isChecked = homeAliasOn()
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, on -> setHomeAlias(on) }
        })
        root.addView(label("Makes Mojo Cam this phone's home screen. Pick Mojo Cam on the next page.", 13f))
        root.addView(status)
        root.addView(label("Tip: keep the phone plugged in and exclude this app from battery optimization.", 13f))
        root.addView(button("Back") { showHome() }, 0)   // top of the screen: always in the same place, no scrolling

        refresh = {
            info.text = "Address: ${Storage.localIp() ?: "no network"}:${CameraService.PORT}"
            toggle.text = if (CameraState.running) "Stop camera service" else "Start camera service"
            val err = CameraState.error?.let { "\nProblem: $it" } ?: ""
            status.text = when {
                !CameraState.running -> "Service stopped$err"   // e.g. an auto-start problem
                CameraState.recording ->
                    "RECORDING ${fmt((android.os.SystemClock.elapsedRealtime() - CameraState.startedAt) / 1000)}$err"
                else -> "Ready, waiting for remote (${cameraModeText(CameraState.mode)})$err"
            } + (if (CameraState.motionNow) "\nMotion!" else "") +
                (if (CameraState.tooDark) "\nToo dark to watch for motion" else "") +
                (if (CameraState.talking) "\nTalking…" else "") +
                (CameraState.sound?.let { "\nPlaying $it…" } ?: "") +
                (if (CameraState.listeners > 0) "\nSomeone is listening" else "")
        }
        show(root)
    }

    private val closeConnect = Runnable { showCamera() }

    /** The viewer entry made for the "Connect a viewer" code on screen (removed when the code closes unused). */
    private var connectEntry: String? = null

    /** The QR code a viewer scans to connect. Closes itself after 2 minutes; kept out of screenshots. */
    private fun showConnectViewer() {
        leaveScreen()
        val root = column()
        root.addView(button("Done") { showCamera() })
        root.addView(label("Connect a viewer", 24f))
        val ip = Storage.localIp()
        if (ip == null) {
            root.addView(label("Connect this phone to Wi-Fi first."))
        } else {
            // no screenshots, blank in the recent-apps list; screen stays on until the code closes itself
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.attributes = window.attributes.apply { screenBrightness = 1f }   // full brightness: easier to scan
            root.addView(label("Open Mojo Cam on the other phone, tap Remote → Scan camera, and point it here."))
            // Every code is a new viewer entry with its own key; the phone that scans it names itself.
            val (entry, key) = CameraViewers.get(this).addOwner(NEW_PHONE_NAME)
            connectEntry = entry.id
            val text = pairUri(PairInfo("$ip:${CameraService.PORT}", key, CameraIdentity.fingerprint(this)))
            addMovableQr(root, text)
            handler.postDelayed(closeConnect, 2 * 60_000L)
        }
        show(root)
    }

    /** Camera phone: everyone who may watch, with Remove on each, and Remove everyone. */
    private fun showCameraViewers() {
        leaveScreen()
        val root = column()
        root.addView(button("Back") { showCamera() })
        root.addView(label("Viewers", 24f).apply { setTextColor(accentColor()) })   // blue like the headings (user)
        root.addView(label("Phones that can watch this camera. Removing one stops it at once; the others keep watching.", 13f))
        val store = CameraViewers.get(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        var shown: List<Viewer>? = null
        fun fill() {
            val now = System.currentTimeMillis()
            val items = store.tidy().items   // invites nobody used in time don't show
            shown = items.map { it.copy(lastSeenMs = it.lastSeenMs / 60_000) }   // redraw at most once a minute while watching
            list.removeAllViews()
            for (v in items) {
                val action: View = if (!v.removable) label("This phone", 14f) else button("Remove") {
                    AlertDialog.Builder(this)
                        .setMessage("Remove ${v.name}? It stops watching at once and would need a new code to come back.")
                        .setPositiveButton("Remove") { _, _ -> store.update { it.remove(v.id) }; fill() }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                list.addView(viewerRow(v.name, viewerKindText(v.role, v.endsMs, now, ZoneId.systemDefault(), v.claimed) + " · " +
                    lastWatchedText(v.lastSeenMs, now, ZoneId.systemDefault()), action))
            }
        }
        fill()
        root.addView(button("Remove all guests") {
            AlertDialog.Builder(this)
                .setMessage(REMOVE_GUESTS_QUESTION)
                .setPositiveButton("Remove all guests") { _, _ ->
                    store.update { it.removeAllGuests() }
                    tell("All guests removed.")
                    fill()
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
        root.addView(button("Remove everyone") {
            AlertDialog.Builder(this)
                .setMessage("Every phone stops watching at once and will need a new code to come back. Continue?")
                .setPositiveButton("Remove everyone") { _, _ ->
                    store.update { it.removeEveryone() }
                    tell("Everyone removed.")
                    fill()
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
        refresh = { if (store.list.items.map { it.copy(lastSeenMs = it.lastSeenMs / 60_000) } != shown) fill() }
        show(root)
    }

    /** An important result in a box with OK that stays until tapped (Android can cut a toast off before it's read). */
    private fun tell(message: String) {
        AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK", null).show()
    }

    /** One viewer on a Viewers screen: name, a line about it, and Remove (or a note such as "This phone"). */
    private fun viewerRow(name: String, detail: String, action: View): View {
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(name, 17f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, dp(8), 0, 0) })
            addView(label(detail, 13f).apply { setPadding(0, 0, 0, dp(8)) })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(words, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(action)
        }
    }

    /**
     * The code in an area it can be dragged around in, with Smaller / Bigger buttons, so it can be kept
     * clear of a cracked part of the screen. Size and place are remembered (Settings.qrPlace).
     */
    @SuppressLint("ClickableViewAccessibility")   // dragging needs the raw touches
    private fun addMovableQr(root: LinearLayout, text: String) {
        val areaW = resources.displayMetrics.widthPixels - dp(40)
        val areaH = maxOf(areaW, resources.displayMetrics.heightPixels - dp(330))   // room left under the words and buttons
        var (scale, fx, fy) = Settings.qrPlace(this)
        val image = ImageView(this)
        val area = android.widget.FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(areaW, areaH)
            addView(image)
        }
        fun side() = (areaW * scale).toInt()
        fun place() {   // fx, fy: 0 = left/top edge, 1 = right/bottom edge
            image.translationX = fx * (areaW - side())
            image.translationY = fy * (areaH - side())
        }
        fun redraw() {
            image.layoutParams = android.widget.FrameLayout.LayoutParams(side(), side())
            image.setImageBitmap(qrBitmap(text, side()))   // drawn at its real size, so the squares stay sharp
            place()
            Settings.setQrPlace(this, scale, fx, fy)
        }
        var lastX = 0f; var lastY = 0f
        image.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { v.parent.requestDisallowInterceptTouchEvent(true); lastX = ev.rawX; lastY = ev.rawY }
                MotionEvent.ACTION_MOVE -> {
                    val roomX = (areaW - side()).toFloat(); val roomY = (areaH - side()).toFloat()
                    if (roomX > 0) fx = (fx + (ev.rawX - lastX) / roomX).coerceIn(0f, 1f)
                    if (roomY > 0) fy = (fy + (ev.rawY - lastY) / roomY).coerceIn(0f, 1f)
                    lastX = ev.rawX; lastY = ev.rawY
                    place()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> Settings.setQrPlace(this, scale, fx, fy)
            }
            true
        }
        val sizes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sizes.addView(button("Smaller") { scale = (scale - 0.15f).coerceAtLeast(0.4f); redraw() }
            .apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) })
        sizes.addView(button("Bigger") { scale = (scale + 0.15f).coerceAtMost(1f); redraw() }
            .apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) })
        root.addView(label("Cracked screen? Make the code smaller and drag it to a clear spot.", 13f))
        root.addView(sizes)
        root.addView(area)
        redraw()
    }

    private fun qrBitmap(text: String, side: Int): Bitmap {
        val m = qrMatrix(text, side)
        val px = IntArray(side * side) { i -> if (m[i % side, i / side]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, side, side, Bitmap.Config.RGB_565)
    }

    private fun ensurePermsThenStart() {
        val need = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT <= 28) need += Manifest.permission.WRITE_EXTERNAL_STORAGE   // Movies/CamRemote on Android 7–9
        if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.POST_NOTIFICATIONS
        val missing = need.filter { !granted(it) }
        if (missing.isEmpty()) launchService() else permLauncher.launch(missing.toTypedArray())
    }

    // Must be started while this activity is visible (Android 11+ camera restriction).
    private fun launchService(resumeRecording: Boolean = false) {
        ContextCompat.startForegroundService(
            this,
            Intent(this, CameraService::class.java).putExtra(CameraService.EXTRA_RESUME_RECORDING, resumeRecording)
        )
    }

    // ---- auto-start after a restart (CamRemote as the home screen) ---------------------------

    private val homeAlias get() = ComponentName(this, "org.example.camremote.HomeAlias")

    private fun homeAliasOn() =
        packageManager.getComponentEnabledSetting(homeAlias) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    private fun setHomeAlias(on: Boolean) {
        val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        packageManager.setComponentEnabledSetting(homeAlias, state, PackageManager.DONT_KILL_APP)
        if (!on) return
        try {
            startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS))   // pick CamRemote as the home app
        } catch (_: Exception) {
            try { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } catch (_: Exception) {}
        }
    }

    /** Opened as the home screen (e.g. after a restart): bring the camera back to what it was doing. */
    private fun onHomeLaunch() {
        try {
            showCamera()
            val action = homeAction(Settings.resumeState(this), CameraState.running)
            if (action == HomeAction.NOTHING) return
            if (!granted(Manifest.permission.CAMERA)) {   // nobody may be there to answer a permission question
                CameraState.error = "auto-start: camera permission missing"
                return
            }
            launchService(resumeRecording = action == HomeAction.START_RECORDING)
        } catch (e: Exception) {
            CameraState.error = "auto-start: ${e.message}"   // shown on the Camera screen; never crash the home screen
        }
    }

    // ---- remote mode -------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")   // hold-to-talk needs press and release, not a click
    private fun showRemote() {
        leaveScreen()
        watchIdle.touched(now())   // a fresh 30 minutes each time the Remote screen opens
        val root = column()
        root.addView(button("Back") { showHome() })   // top of the screen: always in the same place, no scrolling
        val header = LinearLayout(this).apply {   // title, then the camera's address beside it once paired
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(label("Remote mode").asHeading())
        }
        root.addView(header)

        // A phone that is its own camera knows its own key and fingerprint: no scan needed. Refreshed every
        // time, since "Disconnect all viewers" changes the key and a phone can't scan its own screen.
        val own = Settings.certFingerprint(this)
        val saved = Settings.pairing(this)
        if (own != null && isOwnCamera(saved, own)) {   // matched by fingerprint, so a saved Wi-Fi address counts too
            CameraViewers.get(this)   // makes sure "This camera phone" is on the list
            Settings.savePairing(this, PairInfo(LOOPBACK_HOST, Settings.cameraOwnKey(this), own))
        }
        val pair = Settings.pairing(this)
        if (pair == null) {
            root.addView(label("This phone needs to scan the camera's code once. On the camera phone tap Camera → Connect a viewer."))
            root.addView(button("Scan camera") { scanCamera() })
            show(root)
            return
        }
        val link = CameraLink(pair) { reachesCameraAway(this) }   // away: longer timeouts
        // Joined with a guest invite: watch only (the camera refuses the rest anyway; this just hides it).
        val guest = Settings.guestAccess(this)
        if (guest != null) header.removeAllViews().also { header.addView(label("Watching as a guest").asHeading()) }
        fun say(p: ConnectProblem) = if (guest != null) guestProblemText(p) else problemText(p)
        BatteryCheckJob.schedule(this)   // cheap: does nothing once scheduled (or for a guest)
        HomeCheckIn.maybe(this)          // at home, at most hourly: has the home's public address changed? (background)
        val out = label("Connecting…")
        var statusBusy = false           // one status call at a time, so a slow camera doesn't pile them up
        var oldChecked = false           // the "is this an old camera?" check runs once per screen
        val me = screen
        remoteScreen = me

        // Camera not answering: maybe the router gave it a new address. Look for it on the Wi-Fi; only a
        // camera that answers with the saved fingerprint and key counts. Then redraw with the new address.
        fun findMoved() {
            if (finder != null || screen !== me || pair.host == LOOPBACK_HOST) return
            finder = CameraFinder(this, pair) { moved ->
                runOnUiThread {
                    if (screen !== me) return@runOnUiThread
                    Settings.savePairing(this, moved)
                    showRemote()   // status, live view and everything else use the new address
                }
            }.also { it.start() }
        }

        fun send(cmd: String) {
            if (cmd == "status") { if (statusBusy) return; statusBusy = true }
            // Taken now, before the direct attempt: if the screen is left (onPause -> away.down()) while it runs,
            // tryAway's later start is cancelled instead of bringing the tunnel up in the background.
            val awayTicket = away.ticket()
            io.execute {
                val startedAt = now()   // a request begun before a switch back to direct can't blame the direct way
                var answered = false   // the camera replied to this request (0.9.3: only then "Watching from away")
                val text = try {
                    val c = link.open(cmd)
                    val code = c.responseCode
                    answered = code < 400
                    // Read to the end and close the stream, but don't disconnect(): Android then keeps this one
                    // encrypted connection and reuses it for the next status (0.9.6; see STATUS_EVERY_MS).
                    val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                    if (code == 200 && cmd == "status" && justScanned) runOnUiThread {
                        if (justScanned && screen === me) { justScanned = false; Toast.makeText(this, "Connected to the camera.", Toast.LENGTH_LONG).show() }
                    }
                    problemOf(code, null)?.let { say(it) } ?: if (guest != null) guestDescribe(guest, body) else describe(body)
                } catch (e: Exception) {
                    val p = problemOf(null, e) ?: ConnectProblem.UNREACHABLE
                    if (p == ConnectProblem.UNREACHABLE && cmd == "status") backToDirect.directFailed(startedAt, now())
                    val awayAnswer = if (p == ConnectProblem.UNREACHABLE && cmd == "status") tryAway(link, pair, awayTicket) else null
                    if (awayAnswer != null) return@execute runOnUiThread {
                        out.text = withRedRecordingLine(withAwayLine(awayAnswer.text, awayLineShown(away.isUp, awayAnswer.cameraAnswered)))
                    }
                    if (p == ConnectProblem.UNREACHABLE && cmd == "status") runOnUiThread { findMoved() }
                    // No answer: say whether this phone is off Wi-Fi, on another Wi-Fi, its VPN home doesn't get through, or the camera isn't answering
                    val reach = { problemText(unreachableReason(wifiNets(this), pair.host, vpnOn(this))) }
                    if (p == ConnectProblem.UNREACHABLE && !oldChecked) {
                        oldChecked = true
                        if (link.looksLikeOldCamera()) problemText(ConnectProblem.OLD_CAMERA) else reach()
                    } else if (p == ConnectProblem.UNREACHABLE) reach() else say(p)
                } finally {
                    if (cmd == "status") statusBusy = false
                }
                runOnUiThread { out.text = withRedRecordingLine(withAwayLine(text, awayLineShown(away.isUp, answered))) }
            }
        }

        header.addView(label("Camera: ${pair.host.removeSuffix(":${CameraService.PORT}")}", 14f).apply {
            setPadding(dp(16), 0, 0, 0)
        })
        // One row, so the live picture is in view as soon as the screen opens. (No Refocus button any more:
        // the camera focuses by itself; its "focus" command stays for older viewers.)
        if (guest == null) root.addView(row(button("Record") { send("start") }, button("Stop") { send("stop") }, button("Playback") { showRecordings(link) }))
        root.addView(out)   // status above the picture, so it's visible without scrolling

        // ---- live view: one /live connection streams ~10 pictures a second while this screen is open
        val liveImage = ImageView(this).apply {
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val liveLabel = label("Live view: waiting for picture…", 13f)
        // pinch to zoom, drag to look around, double-tap for the whole picture (0.9.1); new zoom per Remote screen
        val zoomLabel = TextView(this).apply { textSize = 13f; visibility = View.GONE }
        val liveZoom = ZoomableImage(liveImage, zoomLabel)
        root.addView(ZoomableImage.frame(liveImage, zoomLabel))
        root.addView(liveLabel)

        // ---- walkie-talkie: hold to speak through the camera phone's speaker
        val talkNote = label("", 13f)   // own line: the live-view line is cleared by every new picture
        val talkButton = button("Hold to talk") {}
        afterTalk = { talkButton.text = "Hold to talk" }
        talkButton.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    stopListen()   // no echo of your own voice; the next refresh tick starts it again after you let go
                    when {
                        !granted(Manifest.permission.RECORD_AUDIO) -> {
                            onMicAnswer = { ok -> if (!ok) talkNote.text = "Microphone permission is needed to talk" }
                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                        else -> {
                            talkNote.text = ""
                            talker = TalkSender({ link.open("talk", method = "POST") }, { link.open("status") }) { msg ->
                                runOnUiThread { talkNote.text = msg }
                            }.also { it.start() }
                            talkButton.text = "Talking… (release to stop)"
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { stopTalk(); true }
                else -> true
            }
        }
        if (guest == null) root.addView(talkButton)

        // ---- attention sounds: one tap plays a short sound on the camera phone
        val sounds = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (name in AttentionSounds.NAMES) {
            sounds.addView(button(name.replaceFirstChar { it.uppercase() }) {
                playSound(link, name, talkNote)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) })
        }
        if (guest == null) root.addView(sounds)

        // ---- listen: hear the camera's microphone (off until switched on; remembered)
        val listenSwitch = Switch(this).apply {
            text = "Listen"
            asHeading()
            isChecked = Settings.listen(this@MainActivity)
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, on ->
                Settings.setListen(this@MainActivity, on)
                showListenState(this, on)
                if (!on) stopListen()
            }
        }
        if (guest != null && !guest.listen) listenSwitch.isChecked = false   // not allowed: never switched on
        showListenState(listenSwitch, listenSwitch.isChecked)
        if (guest == null || guest.listen) root.addView(listenSwitch)
        root.addView(talkNote)

        // Called every second: starts listening if switched on, not talking, and not already playing.
        fun ensureListen() {
            if (watchIdle.idle(now())) { stopListen(); return }   // paused with live view; a touch resumes it
            if (!listenSwitch.isChecked || talker != null) return
            if (listener?.running == true) return
            if (HomeCheckIn.isRunning) return   // a check-in's short VPN would cut it: start right after
            listener = ListenPlayer({ link.open("listen") }) { msg ->
                runOnUiThread { talkNote.text = msg }
            }.also { it.start() }
        }

        // Called every second: starts a viewer if none is playing (so a dropped stream reconnects by itself).
        // Away from home it asks for 3 pictures a second; leaving or reaching home restarts it at the new rate.
        fun ensureLive() {
            if (watchIdle.idle(now())) {   // nobody has touched the screen for 30 minutes: rest the camera
                stopLive()
                liveImage.alpha = 0.4f     // dimmed: the last picture is not live any more
                liveLabel.text = WATCH_PAUSED_TEXT
                return
            }
            val away = link.away
            val tag = link.tag + if (away) "|away" else ""
            val current = live
            if (current != null && current.running && current.tag == tag) return
            if (HomeCheckIn.isRunning) return   // a check-in's short VPN would cut it: start right after
            current?.stop()
            lateinit var viewer: LiveViewer
            viewer = LiveViewer(
                tag, { link.open("live", if (away) "fps=3" else "") },
                onFrame = { bmp -> runOnUiThread { if (live === viewer) { liveImage.setImageBitmap(bmp); liveZoom.show(); liveImage.alpha = 1f; liveLabel.text = "" } } },
                onProblem = { msg -> runOnUiThread { if (live === viewer) liveLabel.text = "Live view: $msg" } }
            )
            live = viewer
            viewer.start()
        }
        val scanButton = button("Scan camera") { scanCamera() }   // to connect to another camera, or after "Disconnect all"
        val forgetButton = button("Forget this camera") {
            AlertDialog.Builder(this)
                .setMessage("This phone will stop checking the camera and will need to scan its code again. " +
                    "Away access is removed too (ask your helper for a new code from the home computer to set it up again). Continue?")
                .setPositiveButton("Forget") { _, _ ->
                    // its away code reached only this camera: remove it with the camera (0.9.2), and from the home computer
                    forgetAway {
                        Settings.clearAwayCode(this)
                        Settings.clearPairing(this)
                        BatteryCheckJob.cancel(this)   // nothing runs in the background any more
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        root.addView(if (canForget(pair)) row(scanButton, forgetButton) else scanButton)   // own camera: nothing to forget
        if (guest == null) addViewersButtons(root, link, pair)
        if (canForget(pair) && guest == null) {   // the camera phone's own viewer never needs away access
            val setUp = button("Set up\naway access") { setUpAway() }   // two lines (user's choice)
            val forgetAway = button("Forget\naway access") {
                AlertDialog.Builder(this)
                    .setMessage("This phone will stop reaching the camera from away. Continue?")
                    .setPositiveButton("Forget") { _, _ -> forgetAway { Settings.clearAwayCode(this) } }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            root.addView(if (Settings.awayCode(this) != null) row(setUp, forgetAway) else setUp)
            // 0.9.3: without Unrestricted battery Android blocks the away connection from the background battery check
            val batteryNote = label(BATTERY_NOTE, 14f).apply { setTextColor(0xFFD32F2F.toInt()) }
            val batteryButton = button(ALLOW_BACKGROUND_BUTTON) { askUnrestricted() }
            val showNote = { batteryNoteShown(Settings.awayCode(this) != null, unrestricted()) }
            batteryNote.visibility = if (showNote()) View.VISIBLE else View.GONE
            batteryButton.visibility = batteryNote.visibility
            root.addView(batteryNote); root.addView(batteryButton)
            updateBatteryNote = {   // back from Android's settings: hide the note once it's set
                batteryNote.visibility = if (showNote()) View.VISIBLE else View.GONE
                batteryButton.visibility = batteryNote.visibility
            }
        } else updateBatteryNote = {}
        if (guest == null) addMotionSection(root, link)   // at the bottom: status and live view stay near the top

        refresh = {
            // Back on the camera's Wi-Fi with the tunnel up (it came up while away): go direct again.
            if (away.isUp && !tunnelOnLookalike && onCameraNetwork(wifiNets(this), pair.host)) {
                away.down()
                // just got home: the picture restarts anyway, so a due check-in goes first (not while talking)
                if (pauseMediaForCheckIn(talking = talker != null, due = HomeCheckIn.dueNow(this))) {
                    stopLive(); stopListen(); HomeCheckIn.maybe(this, afterOwnTunnelDown = true)
                }
            }
            // On the tunnel at home after a camera hiccup: listen for the camera itself on the Wi-Fi (0.9.12).
            if (backToDirect.shouldListen(away.isUp, tunnelOnLookalike, now())) {
                val due = homeListenerPacer.due(now())
                if (homeListener == null || due) {
                    stopHomeListener()
                    homeListener = NsdDiscovery(this) { ip, port ->
                        runOnUiThread {
                            if (screen === me && backToDirect.heard("$ip:$port", pair.host, away.isUp, tunnelOnLookalike, now())) {
                                away.down(); tunnelOnLookalike = false; stopHomeListener()   // next tick goes direct
                            }
                        }
                    }.also { it.start() }
                }
            } else stopHomeListener()
            ensureLive(); ensureListen(); updateBatteryNote()
        }
        val statusPacer = Pacer(STATUS_EVERY_MS)
        statusRefresh = { if (statusPacer.due(now())) send("status") }
        show(root)
        if (guest == null) askForBatteryNotifications()   // a guest gets no camera alerts
    }

    /** A guest's status line: their access, and whether the camera has a picture (that's all a guest is told). */
    private fun guestDescribe(guest: GuestAccess, body: String): String {
        val j = try { JSONObject(body) } catch (e: Exception) { null }
        val you = j?.optJSONObject("you")
        val g = if (you != null) GuestAccess(you.optLong("ends", guest.endsMs), you.optBoolean("listen", guest.listen)) else guest
        if (g != guest) Settings.saveGuestAccess(this, g)
        val access = guestAccessText(g, System.currentTimeMillis(), ZoneId.systemDefault())
        return if (j != null && !j.optBoolean("live", true)) "$access\nThe camera isn't showing a picture right now." else access
    }

    /** Right after scanning a code: ask the camera's name for this phone once it answers (see [addViewersButtons]). */
    private var askNameAfterScan = false

    /**
     * Owner's phone, camera 1.0 or newer: Viewers, plus "Get my own key" while on the shared key of before 1.0 and
     * "Name this phone" while it's still "New phone". An older camera (or a guest) gets none of these.
     */
    private fun addViewersButtons(root: LinearLayout, link: CameraLink, pair: PairInfo) {
        val me = screen
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        root.addView(box)
        io.execute {
            val you = loadViewers(link)?.let { (youId, list) -> list.firstOrNull { it.id == youId } }
            runOnUiThread {
                if (screen !== me || you == null) return@runOnUiThread
                val buttons = mutableListOf<View>(button("Viewers") { showOwnerViewers(link) })
                if (canGetOwnKey(you.name)) buttons += button("Get my own key") { getOwnKey(link, pair) }
                if (needsName(you.name)) {
                    lateinit var nameButton: Button
                    nameButton = button("Name this phone") { nameThisPhone(link) { nameButton.visibility = View.GONE } }
                    buttons += nameButton
                    if (askNameAfterScan) { askNameAfterScan = false; nameThisPhone(link) { nameButton.visibility = View.GONE } }
                }
                askNameAfterScan = false
                box.addView(row(*buttons.toTypedArray()))
                box.visibility = View.VISIBLE
            }
        }
    }

    /** One entry of the camera's viewer list, as a phone reads it from `GET /viewers` (no keys). */
    private class ListedViewer(val id: String, val name: String, val role: ViewerRole, val endsMs: Long, val removable: Boolean,
                               val lastSeenMs: Long, val claimed: Boolean = true)

    /** (your id, the list), or null: not reachable, an older camera, or not allowed (a guest). Call on [io]. */
    private fun loadViewers(link: CameraLink): Pair<String, List<ListedViewer>>? {
        val (code, body) = httpGet(link, "viewers")
        if (code != 200) return null
        return try {
            val j = JSONObject(body)
            val arr = j.optJSONArray("viewers") ?: return null   // an older camera answers with its status instead
            j.getString("you") to (0 until arr.length()).map { i ->
                val v = arr.getJSONObject(i)
                ListedViewer(v.getString("id"), v.getString("name"),
                    ViewerRole.values().firstOrNull { it.name.equals(v.getString("role"), ignoreCase = true) } ?: ViewerRole.GUEST,
                    v.optLong("ends"), v.optBoolean("removable"), v.optLong("lastSeen"), v.optBoolean("claimed", true))
            }
        } catch (e: Exception) { null }
    }

    /** Asks for a phone name ("Mike's phone"); [onName] gets an acceptable one ([ownerName]). */
    private fun askPhoneName(message: String, onName: (String) -> Unit) {
        val input = android.widget.EditText(this).apply {
            hint = "For example: Mike's phone"
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(40))
        }
        val box = android.widget.FrameLayout(this).apply { setPadding(dp(20), 0, dp(20), 0); addView(input) }
        AlertDialog.Builder(this)
            .setMessage(message)
            .setView(box)
            .setPositiveButton("OK") { _, _ ->
                val name = ownerName(input.text.toString())
                if (name == null) tell("Please type a name for this phone.")
                else onName(name)
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun nameThisPhone(link: CameraLink, done: () -> Unit) {
        askPhoneName("What should the camera call this phone? It shows on the camera's list of viewers.") { name ->
            io.execute {
                val (code, body) = httpPost(link, "viewers/name", "name=" + URLEncoder.encode(name, "UTF-8"))
                runOnUiThread {
                    if (code == 200) { done(); tell("Saved. The camera now calls this phone \"$name\".") }
                    else tell(if (code == -1) body else "Couldn't save the name (error $code).")
                }
            }
        }
    }

    /**
     * Moves this phone from the shared key of before 1.0 to its own key, over the connection it already has
     * (no scanning). Afterwards it can be removed on its own.
     */
    private fun getOwnKey(link: CameraLink, pair: PairInfo) {
        askPhoneName("This phone gets its own key, so later it can be removed without anyone else scanning again. " +
            "What should the camera call this phone?") { name ->
            io.execute {
                val (code, body) = httpPost(link, "viewers/mykey", "name=" + URLEncoder.encode(name, "UTF-8"))
                val key = if (code == 200) Regex("\"key\":\"([A-Za-z0-9_-]{43})\"").find(body)?.groupValues?.get(1) else null
                runOnUiThread {
                    when {
                        key == null -> tell(if (code == -1) body else "Couldn't get a key (error $code).")
                        Settings.pairing(this) != pair -> tell("This phone was connected to another camera meanwhile.")
                        else -> {
                            Settings.savePairing(this, pair.copy(key = key))
                            showRemote()   // everything uses the new key from here on
                            tell("Done. This phone has its own key now.")
                        }
                    }
                }
            }
        }
    }

    /** Owner's phone: the camera's viewer list, with Remove on everyone but this phone and the camera phone. */
    private fun showOwnerViewers(link: CameraLink) {
        leaveScreen()
        val me = screen
        val root = column()
        root.addView(button("Back") { showRemote() })
        root.addView(label("Viewers", 24f).apply { setTextColor(accentColor()) })   // blue like the headings (user)
        root.addView(label("Phones that can watch the camera. Removing one stops it at once; the others keep watching.", 13f))
        val note = label("Loading…", 13f)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(note); root.addView(list)
        fun load() {
            io.execute {
                val got = loadViewers(link)
                runOnUiThread {
                    if (screen !== me) return@runOnUiThread
                    list.removeAllViews()
                    if (got == null) { note.text = "Couldn't read the list of viewers."; return@runOnUiThread }
                    note.text = ""
                    val (youId, items) = got
                    val now = System.currentTimeMillis()
                    for (v in items) {
                        val action: View = when {
                            v.id == youId -> label("This phone", 14f)
                            !v.removable -> label("Camera phone", 14f)
                            else -> button("Remove") {
                                AlertDialog.Builder(this)
                                    .setMessage("Remove ${v.name}? It stops watching at once and would need a new code to come back.")
                                    .setPositiveButton("Remove") { _, _ ->
                                        io.execute {
                                            val (code, body) = httpPost(link, "viewers/remove", "id=" + URLEncoder.encode(v.id, "UTF-8"))
                                            runOnUiThread {
                                                if (screen !== me) return@runOnUiThread
                                                if (code != 200) tell(if (code == -1) body else "Couldn't remove (error $code).")
                                                load()
                                            }
                                        }
                                    }
                                    .setNegativeButton("Cancel", null)
                                    .show()
                            }
                        }
                        list.addView(viewerRow(v.name, viewerKindText(v.role, v.endsMs, now, ZoneId.systemDefault(), v.claimed) + " · " +
                            lastWatchedText(v.lastSeenMs, now, ZoneId.systemDefault()), action))
                    }
                }
            }
        }
        load()
        val removeGuests = button("Remove all guests") {
            AlertDialog.Builder(this)
                .setMessage(REMOVE_GUESTS_QUESTION)
                .setPositiveButton("Remove all guests") { _, _ ->
                    io.execute {
                        val (code, body) = httpPost(link, "viewers/remove-guests")
                        runOnUiThread {
                            if (screen !== me) return@runOnUiThread
                            tell(when (code) { 200 -> "All guests removed."; -1 -> body; else -> "Couldn't remove the guests (error $code)." })
                            load()
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        // The guest scans the code on this phone, so it must name the camera's home address (not this phone's own).
        if (link.pair.host != LOOPBACK_HOST) root.addView(row(button("Invite a guest") { showInviteGuest(link) }, removeGuests))
        else root.addView(removeGuests)
        show(root)
    }

    /** Owner's phone: who the guest is, whether they may listen, and when their access ends; then the code. */
    private fun showInviteGuest(link: CameraLink) {
        leaveScreen()
        val me = screen
        val root = column()
        root.addView(button("Back") { showOwnerViewers(link) })
        root.addView(label("Invite a guest", 24f))
        root.addView(label("A guest can only watch the live picture. They can't see recordings, talk, or change anything.", 13f))
        val name = android.widget.EditText(this).apply {
            hint = "Guest's name"
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(40))
        }
        root.addView(name)
        val listen = android.widget.CheckBox(this).apply { text = "Can listen to sound"; textSize = 16f; isChecked = false }
        root.addView(listen)
        root.addView(label("Access ends after:", 16f))
        val group = RadioGroup(this)
        val choices = InviteEnd.values().map { e ->
            e to RadioButton(this).apply { text = e.label; id = View.generateViewId(); isChecked = e == InviteEnd.DEFAULT }
        }
        choices.forEach { group.addView(it.second) }
        root.addView(group)
        lateinit var make: Button
        make = button("Make invite code") {
            val n = ownerName(name.text.toString())
            if (n == null) { tell("Type the guest's name first (1 to 40 letters)."); return@button }
            val end = choices.firstOrNull { it.second.isChecked }?.first ?: InviteEnd.DEFAULT
            make.isEnabled = false
            val q = "name=" + URLEncoder.encode(n, "UTF-8") + "&days=${end.days}&listen=${if (listen.isChecked) 1 else 0}"
            io.execute {
                val (code, body) = httpPost(link, "viewers/invite", q)
                runOnUiThread {
                    if (screen !== me) return@runOnUiThread
                    make.isEnabled = true
                    when (val r = inviteReply(code, body)) {
                        is InviteReply.Made -> showInviteCode(link, n, r.code)
                        InviteReply.OldCamera -> tell("The camera needs updating first.")
                        is InviteReply.Problem -> tell(r.text)
                    }
                }
            }
        }
        root.addView(make)
        show(root)
    }

    /** Closes the invite code after 2 minutes (set while it's on screen). */
    private var closeInvite: Runnable? = null

    /** The guest's one-time code. Same protections as "Connect a viewer": no screenshots, closes after 2 minutes. */
    private fun showInviteCode(link: CameraLink, guestName: String, code: String) {
        leaveScreen()
        val root = column()
        root.addView(button("Done") { showOwnerViewers(link) })
        root.addView(label("Invite for $guestName", 24f))
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        root.addView(label("Your guest opens Mojo Cam, taps Remote → Scan camera, and points it here. " +
            "They must be on your home Wi-Fi for now."))
        root.addView(label("The code works once. It closes in 2 minutes.", 13f))
        addMovableQr(root, inviteUri(InviteInfo(link.pair.host, code, link.pair.fingerprint)))
        closeInvite = Runnable { showOwnerViewers(link) }.also { handler.postDelayed(it, 2 * 60_000L) }
        show(root)
    }

    /** Scan the camera's QR code: asks for the camera first, saying why. */
    private fun scanCamera(away: Boolean = false) {
        scanAway = away
        if (granted(Manifest.permission.CAMERA)) { showScan(away); return }
        AlertDialog.Builder(this)
            .setMessage(if (away) "Mojo Cam uses this phone's camera only to read the code on the home computer."
                        else "Mojo Cam uses this phone's camera only to read the code on the camera phone.")
            .setPositiveButton("OK") { _, _ -> scanPermLauncher.launch(Manifest.permission.CAMERA) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** A guest's phone scanned an invite: swap the one-time code for this phone's own key, then watch. */
    private fun claimInvite(inv: InviteInfo) {
        leaveScreen()
        val me = screen
        val root = column()
        root.addView(button("Back") { showRemote() })
        val note = label("Joining…")
        root.addView(note)
        show(root)
        io.execute {
            val reply = try {
                val c = CameraLink(PairInfo(inv.host, inv.code, inv.fingerprint)).open("viewers/claim", method = "POST")
                c.connectTimeout = JOIN_TIMEOUTS.connectMs; c.readTimeout = JOIN_TIMEOUTS.readMs   // joining may wait
                c.doOutput = true; c.setFixedLengthStreamingMode(0); c.outputStream.close()
                val code = c.responseCode
                val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                claimReply(code, body)
            } catch (e: Exception) {
                val p = problemOf(null, e) ?: ConnectProblem.UNREACHABLE
                ClaimReply.Problem(if (p == ConnectProblem.UNREACHABLE)
                    "Can't reach the camera. Be on the owner's home Wi-Fi, then scan again." else problemText(p))
            }
            runOnUiThread {
                if (reply is ClaimReply.Claimed) {   // saved even if Back was tapped meanwhile: the invite is used up now
                    away.down(); Settings.clearAwayCode(this)   // a guest watches at home only (stage 2)
                    Settings.savePairing(this, PairInfo(inv.host, reply.key, inv.fingerprint))
                    Settings.saveGuestAccess(this, GuestAccess(reply.endsMs, reply.listen))
                    BatteryCheckJob.cancel(this)   // no background checks or alerts on a guest's phone
                }
                if (screen !== me) return@runOnUiThread
                when (reply) {
                    is ClaimReply.Claimed -> {
                        justScanned = true
                        showRemote()
                    }
                    ClaimReply.Used -> {
                        note.text = "This invite was already used or has run out. Ask the owner for a new one."
                        root.addView(button("Scan again") { scanCamera() })
                    }
                    is ClaimReply.Problem -> {
                        note.text = reply.text
                        root.addView(button("Scan again") { scanCamera() })
                    }
                }
            }
        }
    }

    private fun showScan(away: Boolean = false) {
        leaveScreen()
        justScanned = false
        val root = column()
        root.addView(button("Back") { showRemote() })
        if (away) {
            root.addView(label("Point this phone at the code from the home computer (your helper can show it)."))
            root.addView(label("The code opens only your camera, only for Mojo Cam.", 14f))
        } else {
            root.addView(label("Point this phone at the code on the camera phone (Camera → Connect a viewer)."))
            root.addView(label("Hold the phones about a hand's width apart.", 14f))
        }
        val note = label("", 14f)
        root.addView(note)
        val preview = PreviewView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(preview)
        setContentView(root)   // not in a ScrollView: the picture fills the rest of the screen
        scanner = QrScanner(this, this, preview) { text ->
            when (val v = scanVerdict(text, away, Settings.pairing(this)?.host)) {
                is ScanVerdict.Note -> note.text = v.text   // keep scanning
                is ScanVerdict.SaveCamera -> {
                    Settings.savePairing(this, v.pair)
                    Settings.saveGuestAccess(this, null)   // an owner's code: this phone is an owner now
                    BatteryCheckJob.schedule(this)
                    justScanned = true   // "Connected" is said once the camera really answers (see showRemote's status)
                    askNameAfterScan = true   // 1.0: a new phone names itself on the camera's viewer list
                    showRemote()   // leaveScreen stops the scanner
                }
                is ScanVerdict.ClaimInvite -> {
                    val warning = joinAsGuestWarning(Settings.pairing(this), Settings.guestAccess(this))
                    if (warning == null) claimInvite(v.invite)   // leaveScreen stops the scanner
                    else {
                        scanner?.stop(); scanner = null   // one question, not one per frame the camera still sees
                        AlertDialog.Builder(this).setMessage(warning)
                            .setPositiveButton("Join as guest") { _, _ -> claimInvite(v.invite) }
                            .setNegativeButton("Cancel") { _, _ -> showRemote() }
                            .setCancelable(false)
                            .show()
                    }
                }
                is ScanVerdict.SaveAway -> {
                    Settings.saveAwayCode(this, v.text)
                    HomeCheckIn.maybe(this, force = true)   // right away: the code may already carry an old home address
                    Toast.makeText(this, "Away access is set up.", Toast.LENGTH_LONG).show()
                    showRemote()
                    askUnrestricted()   // 0.9.3: ask right away, so the away checks work without a trip to Settings
                }
            }
        }.also { it.start() }
    }

    private var updateBatteryNote: () -> Unit = {}

    /** True when Android doesn't limit CamRemote in the background (battery "Unrestricted"). */
    private fun unrestricted(): Boolean =
        (getSystemService(POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(packageName)

    /**
     * Android's own one-tap question "Let CamRemote always run in the background?" (same on every version from 6 up).
     * Does nothing if already allowed; if a phone doesn't offer the question, opens this app's settings page instead.
     */
    private fun askUnrestricted() {
        if (unrestricted()) return
        try {
            startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                android.net.Uri.fromParts("package", packageName, null)))
        } catch (_: Exception) { openAppSettings() }
    }

    /** Android's own page for this app (App battery usage is under it); needs no extra permission. */
    private fun openAppSettings() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", packageName, null)))
        } catch (_: Exception) { }
    }

    private var tunnelOnLookalike = false   // the tunnel came up on a Wi-Fi that looks like home (a café's 192.168.1.x)

    /**
     * Direct failed (on the io thread): decide on the tunnel home (see [awayRoute]). Returns the text to show,
     * or null when the old "why can't I reach it" logic should run (DIRECT, or the camera answered through home).
     */
    /** What [tryAway] found: the text to show, and whether the camera itself answered (through home). */
    private class AwayAnswer(val text: String, val cameraAnswered: Boolean = false)

    private fun tryAway(link: CameraLink, pair: PairInfo, ticket: Int): AwayAnswer? {
        val wifi = wifiNets(this)
        val code = Settings.awayCode(this)
        val route = awayRoute(wifi, pair.host, code != null, otherVpnOn(vpnOn(this) && !away.deskUp, away.isUp), directFailed = true)
        val looksLikeHome = onCameraNetwork(wifi, pair.host)
        return when (route) {
            AwayRoute.DIRECT -> null
            AwayRoute.NOT_SET_UP -> AwayAnswer(problemText(ConnectProblem.AWAY_NOT_SET_UP))
            AwayRoute.OTHER_VPN -> AwayAnswer(problemText(ConnectProblem.OTHER_VPN))
            AwayRoute.TUNNEL -> {
                if (away.isUp) return AwayAnswer(problemText(tunnelNoAnswer(looksLikeHome, homeAnswered())))
                if (VpnService.prepare(this) != null) return AwayAnswer(problemText(ConnectProblem.VPN_REFUSED))   // never prompts here
                if (away.up(code!!, ticket).isFailure) return AwayAnswer(problemText(ConnectProblem.HOME_NO_ANSWER))
                tunnelOnLookalike = looksLikeHome
                try {   // one retry through home; the next tick carries on as usual
                    val c = link.open("status")
                    val ok = c.responseCode
                    val body = (if (ok < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                    c.disconnect()
                    problemOf(ok, null)?.let { AwayAnswer(problemText(it)) } ?: AwayAnswer(describe(body), cameraAnswered = true)
                } catch (e: Exception) {
                    AwayAnswer(problemOf(null, e)?.takeIf { it != ConnectProblem.UNREACHABLE }?.let { problemText(it) }
                        ?: problemText(tunnelNoAnswer(looksLikeHome, homeAnswered())))
                }
            }
        }
    }

    private var remoteScreen: Any? = null   // the Remote screen now drawn with a camera (see [forgetAway])
    private var forgetBusy = false   // one "Forget" at a time while the home computer is asked

    /**
     * "Forget" (this camera, or away access), after the user confirmed: the main tunnel goes down, then the home
     * computer is asked to remove this phone (background thread). Reached: [clear] + "done". Not reached: the user
     * picks "Forget now" ([clear]) or "Wait" (nothing changes). A code without a home-computer section: [clear] at
     * once, no network. No code: [clear] as before. The key is never kept after [clear].
     */
    private fun forgetAway(clear: () -> Unit) {
        if (forgetBusy) return
        // Forget ends away access anyway: the main tunnel goes down (a start under way too) and stays down while the
        // home computer is asked, so the desk-only tunnel can run and no tunnel keeps a key that is being forgotten.
        away.hold()
        val code = Settings.awayCode(this)
        val again = { if (screen === remoteScreen) showRemote() }   // redraw only if a Remote screen is still showing
        if (code == null) { clear(); away.release(); again(); return }
        if (homeDeskOf(code) == null) {
            clear(); away.release()
            Toast.makeText(this, forgetMessage(reached = false, hasSection = false), Toast.LENGTH_LONG).show(); again(); return
        }
        forgetBusy = true
        val waitDialog = AlertDialog.Builder(this).setMessage(FORGET_WAIT).setCancelable(false).show()
        Thread {
            val reached = forgetMe(this)   // withDesk waits for any start under way, which then takes itself down
            runOnUiThread {
                forgetBusy = false
                if (!isFinishing && !isDestroyed) waitDialog.dismiss()
                if (reached) clear()   // the home computer no longer knows this key: never keep it
                away.release()         // after clear: nothing can start a tunnel with the forgotten code
                if (reached) {
                    Toast.makeText(this, forgetMessage(reached = true, hasSection = true), Toast.LENGTH_LONG).show()
                    again()
                } else if (!isFinishing && !isDestroyed) {
                    AlertDialog.Builder(this)
                        .setMessage(forgetMessage(reached = false, hasSection = true))
                        .setPositiveButton(FORGET_NOW_BUTTON) { _, _ -> away.hold(); clear(); away.release(); again() }
                        .setNegativeButton(FORGET_WAIT_BUTTON, null)   // nothing changes
                        .show()
                }
            }
        }.start()
    }

    /** True when the home computer answered our tunnel within the last 3 minutes (so a silent camera is the camera). */
    private fun homeAnswered(): Boolean = homeAnsweredRecently(away.latestHandshakeMs(), System.currentTimeMillis())

    /** Explains, then asks Android once for the VPN permission, then scans the laptop's code. */
    private fun setUpAway() {
        if (Settings.pairing(this) == null) { Toast.makeText(this, SCAN_CAMERA_FIRST, Toast.LENGTH_LONG).show(); return }
        AlertDialog.Builder(this)
            .setMessage("To reach your camera from away, Mojo Cam needs Android's permission to make a private connection home.")
            .setPositiveButton("OK") { _, _ ->
                val ask = VpnService.prepare(this)
                if (ask == null) scanCamera(away = true) else vpnLauncher.launch(ask)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Android 13+: asks once ever, with a plain reason, whether CamRemote may show battery warnings. */
    private fun askForBatteryNotifications() {
        if (Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS) || Settings.notifAsked(this)) return
        Settings.setNotifAsked(this)
        AlertDialog.Builder(this)
            .setTitle("Battery warnings")
            .setMessage("Mojo Cam can tell you when the camera's battery is low, even when this app is closed.")
            .setPositiveButton("OK") { _, _ -> notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            .setCancelable(false)
            .show()
    }

    /** Asks the camera to play an attention sound; problems show on [note]. */
    private fun playSound(link: CameraLink, name: String, note: TextView) {
        io.execute {
            val msg = try {
                val c = link.open("sound", "name=$name", "POST")
                c.readTimeout = maxOf(5000, c.readTimeout)
                c.doOutput = true; c.setFixedLengthStreamingMode(0)
                c.outputStream.close()
                val code = c.responseCode
                val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                c.disconnect()
                soundReplyProblem(code, body, name)
            } catch (e: Exception) {
                problemText(problemOf(null, e) ?: ConnectProblem.UNREACHABLE)
            }
            runOnUiThread {
                note.text = msg
                // a "Played …" confirmation only needs to show for a moment
                if (msg.startsWith("Played")) handler.postDelayed({ if (note.text == msg) note.text = "" }, 2_000)
            }
        }
    }

    // ---- recordings list (viewer) ---------------------------------------------------------------

    /** The camera's recordings. Fetched once on opening and on Refresh only, to keep data use low. */
    private fun showRecordings(link: CameraLink) {
        leaveScreen()
        val me = screen
        val root = column()
        val free = label("")
        val note = label("Loading…", 14f)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(label("Playback", 24f))
        root.addView(free)
        root.addView(button("Refresh") { loadRecordings(link, me, free, note, list) })
        root.addView(note)
        root.addView(list)
        root.addView(button("Back") { showRemote() }, 0)   // top: the list can be long
        show(root)
        loadRecordings(link, me, free, note, list)
    }

    private fun loadRecordings(link: CameraLink, me: Any, free: TextView, note: TextView, list: LinearLayout) {
        note.text = "Loading…"
        io.execute {
            val result: Result<JSONObject> = try {
                val c = link.open("recordings")
                c.readTimeout = maxOf(5000, c.readTimeout)
                val code = c.responseCode
                val body = (if (code < 400) c.inputStream else c.errorStream).bufferedReader().use { it.readText() }
                c.disconnect()
                when {
                    problemOf(code, null) != null -> Result.failure(Exception(problemText(problemOf(code, null)!!)))
                    code != 200 -> Result.failure(Exception("Error $code"))
                    else -> recordingsReplyProblem(body)?.let { Result.failure(Exception(it)) }
                        ?: Result.success(JSONObject(body))
                }
            } catch (e: Exception) {
                Result.failure(Exception(problemText(problemOf(null, e) ?: ConnectProblem.UNREACHABLE)))
            }
            runOnUiThread {
                if (screen !== me) return@runOnUiThread          // user already left this screen
                list.removeAllViews()
                result.onFailure { note.text = it.message }
                result.onSuccess { j -> fillRecordings(link, j, free, note, list) }
            }
        }
    }

    private fun fillRecordings(link: CameraLink, j: JSONObject, free: TextView, note: TextView, list: LinearLayout) {
        free.text = formatFree(j.getLong("freeMb"))
        if (j.getBoolean("recordingNow")) {
            list.addView(label("● Recording now… (${formatLength(j.getLong("recordingSeconds") * 1000)})"))
        }
        val items = j.getJSONArray("items")
        note.text = if (items.length() == 0) "No recordings yet" else ""
        for (i in 0 until items.length()) {
            val it = items.getJSONObject(i)
            val id = it.getLong("id")
            val whenText = DateUtils.formatDateTime(
                this, it.getLong("takenMs"),
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL
            )
            list.addView(label("$whenText    ${formatLength(it.getLong("durationMs"))}    ${formatSize(it.getLong("sizeBytes"))}").apply {
                setBackgroundResource(android.R.drawable.list_selector_background)
                setPadding(0, dp(14), 0, dp(14))
                setOnClickListener { showPlayer(link, id, whenText) }
            })
        }
    }

    // ---- player (viewer) -----------------------------------------------------------------------

    /** Plays one recording straight from the camera; only the parts being watched are fetched. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)   // ProgressiveMediaSource.Factory
    private fun showPlayer(
        link: CameraLink, id: Long, title: String, startSec: Int = 0,
        back: () -> Unit = { showRecordings(link) }
    ) {
        leaveScreen()
        val root = column()
        // The player only starts once its view has a size, and it doesn't know the video's size until it
        // starts — so give it a real height up front (4:3 upright, like the camera's 640x480 turned 90°).
        val width = resources.displayMetrics.widthPixels - dp(40)
        val video = PlayerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, width * 4 / 3)
        }
        root.addView(button("Back") { back() })   // above the video, so the player's controls can't cover it
        root.addView(label(title, 18f))
        root.addView(video)
        show(root)

        val item = MediaItem.fromUri("camremote://recording/$id")   // no key in here: CameraDataSource adds it
        var resumeAt = startSec * 1000L   // an event can start part-way in; past the end the player just starts at 0
        fun play() {
            player?.release()
            val p = ExoPlayer.Builder(this)
                .setMediaSourceFactory(ProgressiveMediaSource.Factory { CameraDataSource(link) })
                .build()
            player = p
            video.player = p
            p.setMediaItem(item, resumeAt)
            p.playWhenReady = true
            p.prepare()
        }
        pausePlayer = {   // app in background: stop fetching, remember where we were
            player?.let { resumeAt = it.currentPosition; it.release() }
            player = null; video.player = null
        }
        resumePlayer = { play() }   // back again: carry on where we were
        play()
    }

    private fun describe(body: String): String {
        val j = JSONObject(body)
        if (!j.has("recording")) return "Error: ${j.optString("error")}"
        val err = if (j.isNull("error")) "" else "\nProblem: ${j.getString("error")}"
        val motion = motionStatusLines(
            remoteWatching,
            if (j.has("motion")) j.getBoolean("motion") else null,
            if (j.has("tooDark")) j.getBoolean("tooDark") else null
        )
        val battery = j.optJSONObject("battery")?.let { b ->
            batteryStatusLine(b.optInt("level", -1), b.optBoolean("charging"))
        }
        return (if (j.getBoolean("recording")) "RECORDING ${fmt(j.getLong("seconds"))}" else "Idle") +
            (if (battery != null) "\n$battery" else "") +
            "\nFree space: ${j.getLong("freeMb")} MB\nStorage: ${j.getString("storage")}$err" +
            (if (j.has("live") && !j.getBoolean("live")) "\nLive view: not available on this phone" else "") +
            motion.joinToString("") { "\n$it" }
    }

    // ---- motion settings (viewer) ------------------------------------------------------------

    /** The camera's "watch for motion" setting as last read on the Remote screen; null = unknown / older camera. */
    private var remoteWatching: Boolean? = null

    /** GET on the camera; (HTTP code, body), or (-1, message) when it can't be reached. Call on [io]. */
    private fun httpGet(link: CameraLink, path: String, query: String = ""): Pair<Int, String> =
        httpCall("GET", link, path, query)

    /** POST (no body) on the camera; same answer as [httpGet]. Call on [io]. */
    private fun httpPost(link: CameraLink, path: String, query: String = ""): Pair<Int, String> =
        httpCall("POST", link, path, query)

    // A wrong key or a lockout also comes back as (-1, plain message), so every screen words it the same way.
    private fun httpCall(method: String, link: CameraLink, path: String, query: String): Pair<Int, String> = try {
        val c = link.open(path, query, method)
        c.readTimeout = maxOf(5000, c.readTimeout)
        if (method == "POST") { c.doOutput = true; c.setFixedLengthStreamingMode(0); c.outputStream.close() }
        val code = c.responseCode
        // Read to the end, no disconnect(): the connection goes back to Android's pool for reuse (0.9.6).
        val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        problemOf(code, null)?.let { -1 to problemText(it) } ?: (code to body)
    } catch (e: Exception) {
        -1 to problemText(problemOf(null, e) ?: ConnectProblem.UNREACHABLE)
    }

    /** Watch on/off, sensitivity, rotate, and the way to the areas and events screens. */
    private fun addMotionSection(root: LinearLayout, link: CameraLink) {
        val me = screen
        val note = label("Loading motion settings…", 13f).apply {   // takes no room when there's nothing to say
            doAfterTextChanged { visibility = if (it.isNullOrEmpty()) View.GONE else View.VISIBLE }
        }
        val controls = column().apply { setPadding(0, 0, 0, 0); visibility = View.GONE }
        val watch = Switch(this).apply { text = "Watch for motion when nobody is watching"; textSize = 16f; setPadding(0, dp(8), 0, dp(8)) }
        val group = RadioGroup(this)
        val choices = listOf(
            "low" to "Low — only big movement",
            "medium" to "Medium",
            "high" to "High — small movement, even someone standing still"
        ).map { (key, text) -> key to RadioButton(this).apply { this.text = text; id = View.generateViewId() } }
        choices.forEach { group.addView(it.second) }
        var areas = ""          // kept as the camera sent them; this section never changes them
        var turns = 0
        var loading = true      // ignore listener calls while filling in the camera's values

        fun save() {
            if (loading) return
            val idle = if (watch.isChecked) "watch" else "off"
            val sens = choices.firstOrNull { it.second.isChecked }?.first ?: "medium"
            val q = "idle=$idle&sensitivity=$sens&areas=${URLEncoder.encode(areas, "UTF-8")}"
            io.execute {
                val (code, body) = httpPost(link, "motion", q)
                runOnUiThread {
                    if (screen !== me) return@runOnUiThread
                    if (code == 200) { remoteWatching = watch.isChecked; note.text = "" }
                    else note.text = if (code == -1) body else "Couldn't save motion settings (error $code)"
                }
            }
        }
        watch.setOnCheckedChangeListener { _, _ -> save() }
        group.setOnCheckedChangeListener { _, _ -> save() }

        controls.addView(watch)
        controls.addView(label("Sensitivity:").asHeading())
        controls.addView(group)
        controls.addView(row(button("Motion areas") { showMotionAreas(link) }, button("Motion playback") { showEvents(link) }, button("Rotate picture") {
            val next = (turns + 1) % 4
            io.execute {
                val (code, body) = httpPost(link, "rotate", "turns=$next")
                runOnUiThread {
                    if (screen !== me) return@runOnUiThread
                    if (code == 200) {
                        turns = next
                        note.text = "Picture turned: $next quarter turn${if (next == 1) "" else "s"}"
                    } else note.text = if (code == -1) body else "Couldn't turn the picture (error $code)"
                }
            }
        }))
        root.addView(label("Motion").asHeading().apply {   // space above, close to its settings below: it heads this section
            setPadding(0, dp(28), 0, 0)
        })
        root.addView(note)
        root.addView(controls)

        io.execute {
            val (code, body) = httpGet(link, "motion")
            val rot = httpGet(link, "rotate")
            runOnUiThread {
                if (screen !== me) return@runOnUiThread
                when {
                    code == 404 -> { note.text = "Not available on this camera"; remoteWatching = null }
                    code != 200 -> note.text = if (code == -1) body else "Couldn't read motion settings (error $code)"
                    else -> try {
                        val j = JSONObject(body)
                        loading = true
                        watch.isChecked = j.getString("idle") == "watch"
                        val sens = j.getString("sensitivity")
                        choices.firstOrNull { it.first == sens }?.second?.isChecked = true
                        areas = j.getString("areas")
                        if (rot.first == 200) turns = JSONObject(rot.second).getInt("rotate")
                        remoteWatching = watch.isChecked
                        loading = false
                        note.text = ""
                        controls.visibility = View.VISIBLE
                    } catch (e: Exception) {
                        note.text = "Couldn't read motion settings"
                    }
                }
            }
        }
    }

    /** A still picture from the camera, turned upright; null when it can't be had. Call on [io]. */
    private fun fetchSnapshot(link: CameraLink): android.graphics.Bitmap? = try {
        val c = link.open("snapshot")
        c.readTimeout = maxOf(6000, c.readTimeout)
        val ok = c.responseCode == 200
        val rotation = c.getHeaderField("X-Rotation")?.toIntOrNull() ?: 0
        val bytes = if (ok) c.inputStream.use { it.readBytes() } else null
        c.disconnect()
        bytes?.let { decodeFrame(it, rotation) }
    } catch (_: Exception) { null }

    /** Draw up to 4 areas on a still picture; Save sends them to the camera. Back without Save changes nothing. */
    private fun showMotionAreas(link: CameraLink) {
        leaveScreen()
        val me = screen
        val root = column()
        val note = label("Getting a picture from the camera…", 14f)
        val view = AreaView(this)
        var idle = "off"; var sens = "medium"
        var loaded = false   // Save needs the camera's own watch/sensitivity values, or it would overwrite them
        root.addView(button("Back") { showRemote() })   // top: always in the same place
        root.addView(label("Motion areas", 24f))
        root.addView(label("Drag to mark an area · tap an area to remove it · no areas = the whole picture", 14f))
        root.addView(view)
        root.addView(note)
        root.addView(button("Save") {
            if (!loaded) { note.text = "Couldn't read the camera's motion settings — go Back and try again"; return@button }
            val q = "idle=$idle&sensitivity=$sens&areas=${URLEncoder.encode(formatAreas(view.areas), "UTF-8")}"
            note.text = "Saving…"
            io.execute {
                val (code, body) = httpPost(link, "motion", q)
                runOnUiThread {
                    if (screen !== me) return@runOnUiThread
                    note.text = when (code) { 200 -> "Saved"; -1 -> body; else -> "Couldn't save (error $code)" }
                }
            }
        })
        root.addView(button("Clear all") { view.areas = emptyList(); note.text = "No areas: the whole picture is watched (not saved yet)" })
        view.onChanged = { note.text = "${view.areas.size} of $MAX_AREAS areas (not saved yet)" }
        view.onFull = { note.text = "Too many areas ($MAX_AREAS at most) — tap one to remove it first" }
        show(root)

        io.execute {
            val (code, body) = httpGet(link, "motion")
            if (code == 200) try {
                val j = JSONObject(body)
                idle = j.getString("idle"); sens = j.getString("sensitivity")
                val saved = parseAreas(j.getString("areas")) ?: emptyList()
                runOnUiThread { if (screen === me) { view.areas = saved; loaded = true } }
            } catch (_: Exception) {}
            // The first picture wakes the camera; give it time to settle its exposure, then use a fresh one.
            fetchSnapshot(link)
            Thread.sleep(2_500)
            val pic = fetchSnapshot(link)
            runOnUiThread {
                if (screen !== me) return@runOnUiThread
                when {
                    code == 404 -> note.text = "Not available on this camera"
                    pic == null -> note.text = "Couldn't get a picture from the camera"
                    else -> { view.picture = pic; note.text = "${view.areas.size} of $MAX_AREAS areas" }
                }
            }
        }
    }

    /** Motion events, newest first; tap one to play it from its moment. Fetched on opening and on Refresh. */
    private fun showEvents(link: CameraLink) {
        leaveScreen()
        val me = screen
        val root = column()
        val note = label("Loading…", 14f)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun load() {
            note.text = "Loading…"
            io.execute {
                val (code, body) = httpGet(link, "events")
                val (rcode, rbody) = if (code == 200) httpGet(link, "recordings") else (0 to "")
                runOnUiThread {
                    if (screen !== me) return@runOnUiThread
                    list.removeAllViews()
                    when {
                        code == 404 -> { note.text = "Not available on this camera"; return@runOnUiThread }
                        code != 200 -> { note.text = if (code == -1) body else "Error $code"; return@runOnUiThread }
                        rcode != 200 -> { note.text = "Couldn't read the recordings list"; return@runOnUiThread }
                    }
                    try {
                        val items = JSONObject(rbody).getJSONArray("items")
                        val ids = HashMap<String, Long>()
                        for (i in 0 until items.length()) items.getJSONObject(i).let { ids[it.getString("name")] = it.getLong("id") }
                        val events = org.json.JSONArray(body)
                        var shown = 0
                        for (i in 0 until events.length()) {
                            val e = events.getJSONObject(i)
                            val id = ids[e.getString("recording")] ?: continue   // file gone or not listed: skip
                            val offset = e.getLong("offset")
                            val whenText = DateUtils.formatDateTime(
                                this, e.getLong("time"),
                                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL
                            )
                            val what = if (e.getBoolean("manual")) "marker at ${formatLength(offset * 1000)} in a recording"
                                       else "${e.getLong("seconds")} s clip"
                            list.addView(label("$whenText    $what").apply {
                                setBackgroundResource(android.R.drawable.list_selector_background)
                                setPadding(0, dp(14), 0, dp(14))
                                setOnClickListener { showPlayer(link, id, whenText, offset.toInt(), back = { showEvents(link) }) }
                            })
                            shown++
                        }
                        note.text = if (shown == 0) "No motion events yet" else ""
                    } catch (_: Exception) {
                        note.text = "Couldn't read the motion events"
                    }
                }
            }
        }
        root.addView(button("Back") { showRemote() })   // top: the list can be long
        root.addView(label("Motion playback", 24f))
        root.addView(button("Refresh") { load() })
        root.addView(note)
        root.addView(list)
        show(root)
        load()
    }

    private fun fmt(s: Long) = String.format("%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
}

private const val REMOVE_GUESTS_QUESTION =
    "Remove all guests? They stop watching at once and would need a new invite to come back."
