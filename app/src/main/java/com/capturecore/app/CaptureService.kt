package com.capturecore.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.SharedMemory
import android.os.SystemClock
import android.system.OsConstants
import android.util.DisplayMetrics
import android.view.WindowManager

/**
 * Holds the one screen-capture permission and hands screenshots to Snap Note and Float AI.
 *
 * Android allows only one app to capture the screen at a time: when a second app starts, the
 * first one's capture is stopped and it has to ask "Start now?" again. With this app holding the
 * capture for both, you're asked once, and it stays on while this app runs.
 *
 * A mirror of the screen is kept (only its newest frame, in memory). Apps ask for a screenshot
 * through [Messenger] messages; the picture is passed back in shared memory, never saved.
 *
 * Protocol (kept in step with CoreClient in Snap Note and Float AI):
 * - [MSG_CAPTURE] (arg1 = request id, data: "delay" ms to wait first, "since" = uptime: only a frame
 *   newer than this, waiting up to 2 s for it) → [MSG_RESULT] (arg1 = id, data: "ok", and "w", "h",
 *   "mem" = RGBA pixels; or "error": "consent" (capture is off: open [ConsentActivity]), "noframe", "denied").
 * - [MSG_WAIT_READY] (arg1 = id) → [MSG_READY] (data "ok") once capture is on, or ok=false if you said no.
 */
class CaptureService : Service() {
    companion object {
        const val ACTION_START = "com.capturecore.START"
        const val ACTION_DENIED = "com.capturecore.DENIED"
        const val ACTION_STOP = "com.capturecore.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"

        const val MSG_CAPTURE = 1
        const val MSG_RESULT = 2
        const val MSG_WAIT_READY = 3
        const val MSG_READY = 4

        /** Apps allowed to get screenshots. */
        val CLIENTS = setOf("com.snapnote.boox", "com.floatai.app")

        private const val CHANNEL = "capture"
        private const val NOTIF_ID = 1

        @Volatile var instance: CaptureService? = null
            private set

        /** For the status screen. */
        var onChange: (() -> Unit)? = null

        fun isOn(): Boolean = instance?.mirror != null
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var capThread: HandlerThread
    private lateinit var cap: Handler
    private lateinit var wm: WindowManager

    @Volatile private var projection: MediaProjection? = null
    @Volatile private var mirror: VirtualDisplay? = null
    @Volatile private var reader: ImageReader? = null

    private val lock = Any()
    private var latest: Image? = null
    @Volatile private var latestAt = 0L

    /** Apps waiting for "Start now?" to be answered. */
    private val waiters = ArrayList<Pair<Messenger, Int>>()
    private val expireWaiters = Runnable { answerWaiters(false) }

    private val messenger = Messenger(Handler(Looper.getMainLooper(), Handler.Callback { handle(it); true }))

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        capThread = HandlerThread("capture").also { it.start() }
        cap = Handler(capThread.looper)
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (mirror != null) return START_NOT_STICKY
                val ok = try {
                    goForeground()
                    val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
                    @Suppress("DEPRECATION")
                    val data: Intent? = intent.getParcelableExtra(EXTRA_DATA)
                    start(code, data)
                } catch (_: Throwable) {
                    false
                }
                answerWaiters(ok)
                if (!ok) stopCapture()
            }
            ACTION_DENIED -> {
                answerWaiters(false)
                if (mirror == null) stopSelf()
            }
            ACTION_STOP -> stopCapture()
            else -> if (mirror == null) stopSelf()
        }
        changed()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        instance = null
        endCapture()
        answerWaiters(false)
        capThread.quitSafely()
        changed()
        super.onDestroy()
    }

    // ---------- requests from the apps ----------

    private fun handle(msg: Message) {
        val reply = msg.replyTo ?: return
        val id = msg.arg1
        if (!allowed(msg.sendingUid)) {
            send(reply, MSG_RESULT, id, Bundle().apply { putBoolean("ok", false); putString("error", "denied") })
            return
        }
        when (msg.what) {
            MSG_CAPTURE -> {
                val d = msg.data
                capture(reply, id, d.getLong("delay", 0L), d.getLong("since", 0L))
            }
            MSG_WAIT_READY -> {
                if (mirror != null) send(reply, MSG_READY, id, Bundle().apply { putBoolean("ok", true) })
                else {
                    if (waiters.isEmpty()) main.postDelayed(expireWaiters, 120_000)
                    waiters += reply to id
                }
            }
        }
    }

    private fun allowed(uid: Int): Boolean {
        if (uid < 0) return false
        if (uid == Process.myUid()) return true
        val pkgs = try { packageManager.getPackagesForUid(uid) } catch (_: Throwable) { null } ?: return false
        return pkgs.any { it in CLIENTS }
    }

    private fun send(to: Messenger, what: Int, id: Int, data: Bundle) {
        try {
            to.send(Message.obtain(null, what, id, 0).apply { this.data = data })
        } catch (_: Throwable) {
        }
    }

    private fun answerWaiters(ok: Boolean) {
        main.removeCallbacks(expireWaiters)
        val list = ArrayList(waiters)
        waiters.clear()
        for ((m, id) in list) send(m, MSG_READY, id, Bundle().apply { putBoolean("ok", ok) })
    }

    private fun capture(reply: Messenger, id: Int, delay: Long, since: Long) {
        val session = projection
        if (session == null || mirror == null) {
            send(reply, MSG_RESULT, id, Bundle().apply { putBoolean("ok", false); putString("error", "consent") })
            return
        }
        cap.postDelayed({ grab(reply, id, session, since, 0) }, delay.coerceIn(0L, 5000L))
    }

    /** Never return an earlier screen, even if BOOX takes a long time to redraw or capture restarts. */
    private fun grab(reply: Messenger, id: Int, session: MediaProjection, since: Long, attempt: Int) {
        val active = projection === session && mirror != null
        if (active && (latestAt == 0L || latestAt <= since) && attempt < 8) {
            cap.postDelayed({ grab(reply, id, session, since, attempt + 1) }, 250)
            return
        }
        var w = 0
        var h = 0
        val mem = synchronized(lock) {
            val img = latest
            if (projection !== session || img == null || latestAt <= since) null else try {
                w = img.width
                h = img.height
                pixels(img)
            } catch (_: Throwable) {
                null
            }
        }
        if (mem == null) {
            send(reply, MSG_RESULT, id, Bundle().apply {
                putBoolean("ok", false)
                putString("error", if (mirror == null) "consent" else "noframe")
            })
            return
        }
        send(reply, MSG_RESULT, id, Bundle().apply {
            putBoolean("ok", true)
            putInt("w", w)
            putInt("h", h)
            putParcelable("mem", mem)
        })
        // The receiving app got its own handle to the memory; ours can go.
        try { mem.close() } catch (_: Throwable) {}
    }

    /** The frame's pixels, row by row without padding (RGBA, w × h × 4 bytes), in shared memory. */
    private fun pixels(img: Image): SharedMemory {
        val w = img.width
        val h = img.height
        val plane = img.planes[0]
        require(plane.pixelStride == 4)
        val bytes = w.toLong() * h * 4
        require(bytes in 1L..Int.MAX_VALUE.toLong())
        val mem = SharedMemory.create("screen", bytes.toInt())
        try {
            val dst = mem.mapReadWrite()
            try {
                copyRows(plane.buffer, dst, w * 4, h, plane.rowStride)
            } finally {
                SharedMemory.unmap(dst)
            }
            check(mem.setProtect(OsConstants.PROT_READ))
            return mem
        } catch (t: Throwable) {
            mem.close()
            throw t
        }
    }

    // ---------- screen capture ----------

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(NotificationChannel(CHANNEL, "Screen capture", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CaptureService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Screen capture is on")
            .setContentText("Snap Note and Float AI take screenshots without asking.")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun start(code: Int, data: Intent?): Boolean {
        if (mirror != null) return true
        if (code != Activity.RESULT_OK || data == null) return false
        val p = try {
            getSystemService(MediaProjectionManager::class.java)?.getMediaProjection(code, data)
        } catch (_: Throwable) {
            null
        } ?: return false
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onCapturedContentResize(width: Int, height: Int) {
                if (projection === p) resize(width, height, screen().third)
            }

            override fun onStop() {
                // Stopped by Android (or another app started capturing): next screenshot asks again.
                main.post { if (projection === p) stopCapture() }
            }
        }, main)
        val (w, h, dpi) = screen()
        val r = newReader(w, h)
        reader = r
        mirror = p.createVirtualDisplay(
            "capturecore", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, cap,
        )
        return mirror != null
    }

    private fun screen(): Triple<Int, Int, Int> {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return Triple(dm.widthPixels, dm.heightPixels, dm.densityDpi)
    }

    /** Keeps only the newest frame. */
    private fun newReader(w: Int, h: Int): ImageReader =
        ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3).apply {
            setOnImageAvailableListener({ r ->
                val img = try { r.acquireLatestImage() } catch (_: Throwable) { null } ?: return@setOnImageAvailableListener
                synchronized(lock) {
                    if (r !== reader) {
                        img.close()
                    } else {
                        latest?.close()
                        latest = img
                        latestAt = SystemClock.uptimeMillis()
                    }
                }
            }, cap)
        }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val (w, h, dpi) = screen()
        resize(w, h, dpi)
    }

    private fun resize(w: Int, h: Int, dpi: Int) {
        val d = mirror ?: return
        val old = reader ?: return
        if (w <= 0 || h <= 0 || (w == old.width && h == old.height)) return
        try {
            val r = newReader(w, h)
            synchronized(lock) {
                reader = r
                latest?.close()
                latest = null
                latestAt = 0L
            }
            d.resize(w, h, dpi)
            d.surface = r.surface
        } catch (_: Throwable) {
            stopCapture()
        } finally {
            try { old.close() } catch (_: Throwable) {}
        }
    }

    private fun endCapture() {
        val p = projection
        projection = null
        try { mirror?.release() } catch (_: Throwable) {}
        mirror = null
        synchronized(lock) {
            try { latest?.close() } catch (_: Throwable) {}
            latest = null
            latestAt = 0L
            try { reader?.close() } catch (_: Throwable) {}
            reader = null
        }
        try { p?.stop() } catch (_: Throwable) {}
    }

    /** Capture off (asked, refused, or stopped by Android). Keeps running only while apps are connected. */
    private fun stopCapture() {
        endCapture()
        @Suppress("DEPRECATION")
        try { stopForeground(true) } catch (_: Throwable) {}
        stopSelf()
        changed()
    }

    private fun changed() {
        main.post { onChange?.invoke() }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiped away from recent apps: keep capturing (the notification's "Turn off" stops it).
        super.onTaskRemoved(rootIntent)
    }
}

/** Starts / stops the capture service from the status screen. */
fun Context.stopCapture() {
    try { startService(Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_STOP)) } catch (_: Throwable) {}
}
