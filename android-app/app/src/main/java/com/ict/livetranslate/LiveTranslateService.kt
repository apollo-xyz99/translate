package com.ict.livetranslate

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.core.app.NotificationCompat
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

class LiveTranslateService : Service(), DebugStore.Listener {

    companion object {
        const val ACTION_START = "com.ict.livetranslate.START"
        const val ACTION_STOP = "com.ict.livetranslate.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_API_KEY = "api_key"
        const val EXTRA_PROMPT = "prompt"

        const val MODEL = "models/gemini-3.5-live-translate-preview"
        private const val CHANNEL_ID = "nexsus_live_dub_channel"
        private const val NOTIF_ID = 1001
        private const val INPUT_RATE = 16000
        private const val OUTPUT_RATE = 24000
        // Proactively hand off before Gemini Live's 10-minute hard session cap
        private const val SESSION_REFRESH_MS = 8 * 60 * 1000L + 45_000L
        private const val MAX_WS_QUEUE_BYTES = 262_144L
    }

    private val running = AtomicBoolean(false)
    private val isWsReady = AtomicBoolean(false)
    private val handoffInProgress = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lastTxMillis = AtomicLong(0L)

    private var savedApiKey: String = ""
    private var savedPrompt: String = ""
    private var savedTryPrompt: Boolean = true
    private var savedTryTranscription: Boolean = true
    private var reconnectAttempts = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private var mediaProjection: MediaProjection? = null
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            DebugStore.log("MediaProjection.Callback.onStop() fired by system")
            if (running.get()) {
                DebugStore.setStatus("ระบบหยุดการแชร์เสียงหน้าจอแล้ว", false)
                stopEverything()
                stopSelf()
            }
        }
    }

    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var pendingWebSocket: WebSocket? = null
    private var captureThread: Thread? = null

    private var windowManager: WindowManager? = null
    private var floatingView: View? = null
    private var tvBubbleLatency: TextView? = null
    private var tvFloatLatency: TextView? = null
    private var tvFloatStatus: TextView? = null
    private var tvFloatTranscript: TextView? = null
    private var btnFloatMute: Button? = null

    // Prefer IPv4 first so OkHttp doesn't stall on broken ISP IPv6 routes during reconnect
    private val ipv4FirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            return Dns.SYSTEM.lookup(hostname).sortedBy { if (it is Inet4Address) 0 else 1 }
        }
    }

    private val httpClient = OkHttpClient.Builder()
        .dns(ipv4FirstDns)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val reconnectRunnable = Runnable {
        if (!running.get()) return@Runnable
        openWebSocket(isHandoff = false, isReconnect = true)
    }

    private val proactiveRefreshRunnable = Runnable {
        if (!running.get()) return@Runnable
        DebugStore.log("Proactive 8m45s refresh triggered — starting seamless handoff")
        startSeamlessHandoff()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DebugStore.addListener(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            DebugStore.log("Received ACTION_STOP")
            stopEverything()
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_START) {
            DebugStore.clearTranscriptAndLogs()
            DebugStore.setMuted(false)
            DebugStore.log("Nexsus ACTION_START received ($MODEL)")
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            @Suppress("DEPRECATION")
            val resultData: Intent? = intent.getParcelableExtra(EXTRA_RESULT_DATA)
            val apiKey = intent.getStringExtra(EXTRA_API_KEY).orEmpty().trim()
            val prompt = intent.getStringExtra(EXTRA_PROMPT).orEmpty().trim()

            if (resultCode != Activity.RESULT_OK || resultData == null || apiKey.isEmpty()) {
                DebugStore.setStatus("ข้อมูลไม่ครบ (ตรวจสอบสิทธิ์แชร์จอหรือ API Key)", false)
                stopSelf()
                return START_NOT_STICKY
            }

            try {
                savedApiKey = apiKey
                savedPrompt = prompt
                savedTryPrompt = prompt.isNotEmpty()
                savedTryTranscription = true
                reconnectAttempts = 0

                startInForeground()
                showFloatingBubbleIfAllowed()
                startLiveSession(resultCode = resultCode, resultData = resultData)
            } catch (e: Exception) {
                DebugStore.log("FATAL start error: ${e.javaClass.simpleName}: ${e.message}")
                DebugStore.setStatus("เริ่มทำงานไม่สำเร็จ: ${e.message}", false)
                stopEverything()
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Nexsus::LiveTranslateWakeLock").apply {
                    setReferenceCounted(false)
                    acquire(24 * 60 * 60 * 1000L)
                }
                DebugStore.log("WakeLock acquired")
            } catch (e: Exception) {
                DebugStore.log("WakeLock acquire error: ${e.message}")
            }
        }
        if (wifiLock == null) {
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "Nexsus::LiveTranslateWifiLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                DebugStore.log("WifiLock acquired")
            } catch (e: Exception) {
                DebugStore.log("WifiLock acquire error: ${e.message}")
            }
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
                DebugStore.log("WakeLock released")
            }
        } catch (_: Exception) {}
        wakeLock = null
        try {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
                DebugStore.log("WifiLock released")
            }
        } catch (_: Exception) {}
        wifiLock = null
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Nexsus Live Dubbing",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }

        val stopIntent = Intent(this, LiveTranslateService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 1, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Nexsus กำลังพากย์ไทยสด")
            .setContentText("Gemini 3.5 Live Translate • ต่อเนื่องอัตโนมัติ")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "หยุด", stopPending)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showFloatingBubbleIfAllowed() {
        if (!Settings.canDrawOverlays(this) || floatingView != null) return

        try {
            windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
            val view = LayoutInflater.from(this).inflate(R.layout.floating_bubble, null)
            val screenWidth = resources.displayMetrics.widthPixels

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 28
                y = 240
            }

            val bubbleHead = view.findViewById<View>(R.id.bubbleHead)
            val bubblePanel = view.findViewById<View>(R.id.bubblePanel)
            val tvBubbleIcon = view.findViewById<TextView>(R.id.tvBubbleIcon)
            val tvFloatTitle = view.findViewById<TextView>(R.id.tvFloatTitle)
            val btnFloatOpen = view.findViewById<Button>(R.id.btnFloatOpen)
            val btnFloatStop = view.findViewById<Button>(R.id.btnFloatStop)
            tvBubbleLatency = view.findViewById(R.id.tvBubbleLatency)
            tvFloatLatency = view.findViewById(R.id.tvFloatLatency)
            tvFloatStatus = view.findViewById(R.id.tvFloatStatus)
            tvFloatTranscript = view.findViewById(R.id.tvFloatTranscript)
            btnFloatMute = view.findViewById(R.id.btnFloatMute)

            // Match the floating bubble with the user's active 60-30-10 theme
            val prefs = getSharedPreferences("nexsus_prefs_v2", Context.MODE_PRIVATE)
            val t = ThemeManager.byId(prefs.getString("theme_id", "obsidian_gold"))
            val d = resources.displayMetrics.density
            bubbleHead.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(t.accent)
                setStroke((2f * d).toInt().coerceAtLeast(2), t.card)
            }
            tvBubbleIcon.setTextColor(t.onAccent)
            tvBubbleLatency?.setTextColor(t.onAccent)
            bubblePanel.background = ThemeManager.roundedBox(t.card, t.cardBorder, 18f, d)
            tvFloatTitle.setTextColor(t.accent)
            tvFloatLatency?.background = ThemeManager.roundedBox(t.accentSoft, t.cardBorder, 999f, d)
            tvFloatLatency?.setTextColor(t.statusGood)
            tvFloatStatus?.setTextColor(t.textSecondary)
            tvFloatTranscript?.background = ThemeManager.roundedBox(t.inputBg, t.cardBorder, 12f, d)
            tvFloatTranscript?.setTextColor(t.textPrimary)
            btnFloatMute?.backgroundTintList = ColorStateList.valueOf(t.accentSoft)
            btnFloatMute?.setTextColor(t.textPrimary)
            btnFloatOpen.backgroundTintList = ColorStateList.valueOf(t.accent)
            btnFloatOpen.setTextColor(t.onAccent)
            btnFloatStop.backgroundTintList = ColorStateList.valueOf(t.danger)
            btnFloatStop.setTextColor(Color.WHITE)

            btnFloatMute?.setOnClickListener { DebugStore.toggleMute() }
            btnFloatOpen.setOnClickListener {
                startActivity(Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                })
            }
            btnFloatStop.setOnClickListener {
                stopEverything()
                stopSelf()
            }

            bubbleHead.setOnTouchListener(object : View.OnTouchListener {
                private var initX = 0
                private var initY = 0
                private var touchX = 0f
                private var touchY = 0f
                private var moved = false

                override fun onTouch(v: View, event: MotionEvent): Boolean {
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            initX = params.x
                            initY = params.y
                            touchX = event.rawX
                            touchY = event.rawY
                            moved = false
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (event.rawX - touchX).toInt()
                            val dy = (event.rawY - touchY).toInt()
                            if (abs(dx) > 8 || abs(dy) > 8) moved = true
                            params.x = initX + dx
                            params.y = initY + dy
                            windowManager?.updateViewLayout(view, params)
                            return true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!moved) {
                                bubblePanel.visibility =
                                    if (bubblePanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                            } else if (bubblePanel.visibility != View.VISIBLE) {
                                val mid = screenWidth / 2
                                params.x = if (params.x + 80 < mid) 24 else (screenWidth - 190).coerceAtLeast(24)
                                windowManager?.updateViewLayout(view, params)
                            }
                            return true
                        }
                    }
                    return false
                }
            })

            windowManager?.addView(view, params)
            floatingView = view
        } catch (e: Exception) {
            DebugStore.log("Floating bubble error: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLiveSession(resultCode: Int, resultData: Intent) {
        try {
            if (mediaProjection == null) {
                val mpm = getSystemService(MediaProjectionManager::class.java)
                mediaProjection = mpm.getMediaProjection(resultCode, resultData)?.also {
                    it.registerCallback(projectionCallback, mainHandler)
                }
                DebugStore.log("MediaProjection ready")
            }
            val projection = mediaProjection ?: run {
                DebugStore.setStatus("ไม่สามารถเริ่ม MediaProjection ได้", false)
                stopSelf()
                return
            }

            running.set(true)
            acquireWakeLock()
            DebugStore.setStatus("กำลังเชื่อมต่อ Gemini 3.5 Live Translate...", true)

            if (audioTrack == null) {
                val outBufSize = AudioTrack.getMinBufferSize(
                    OUTPUT_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                val trackBuilder = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(OUTPUT_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(outBufSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                }
                audioTrack = trackBuilder.build()
                audioTrack?.play()
                DebugStore.log("AudioTrack low-latency ready (24kHz, buf=$outBufSize)")
            }

            if (audioRecord == null) {
                val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()

                val inBufSize = AudioRecord.getMinBufferSize(
                    INPUT_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(2048)

                audioRecord = AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(captureConfig)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(INPUT_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(inBufSize)
                    .build()
                DebugStore.log("AudioRecord ready (rate=$INPUT_RATE, state=${audioRecord?.state}, buf=$inBufSize)")
            }

            startAudioCaptureLoop()
            openWebSocket(isHandoff = false, isReconnect = false)
        } catch (e: Exception) {
            DebugStore.log("startLiveSession exception: ${e.message}")
            DebugStore.setStatus("เกิดข้อผิดพลาด: ${e.message}", false)
            stopEverything()
            stopSelf()
        }
    }

    private fun scheduleReconnect(delayMs: Long) {
        if (!running.get()) return
        isWsReady.set(false)
        handoffInProgress.set(false)
        mainHandler.removeCallbacks(proactiveRefreshRunnable)
        mainHandler.removeCallbacks(reconnectRunnable)
        mainHandler.postDelayed(reconnectRunnable, delayMs)
    }

    private fun scheduleProactiveRefresh() {
        mainHandler.removeCallbacks(proactiveRefreshRunnable)
        if (running.get()) {
            mainHandler.postDelayed(proactiveRefreshRunnable, SESSION_REFRESH_MS)
        }
    }

    /**
     * Make-before-break handoff: opens a new Gemini Live socket while the current one
     * keeps translating, then swaps seamlessly once the new socket sends setupComplete.
     */
    private fun startSeamlessHandoff() {
        if (!running.get()) return
        if (!handoffInProgress.compareAndSet(false, true)) return
        openWebSocket(isHandoff = true, isReconnect = true)
    }

    private fun isFatalBillingOrAuthError(code: Int, reason: String): Boolean {
        val r = reason.lowercase()
        // GoAway / session-duration aborts arrive as code 1008 — always recoverable!
        if (r.contains("goaway") || r.contains("session") || r.contains("duration") || r.contains("aborted")) {
            return false
        }
        return r.contains("free tier") ||
            r.contains("billing") ||
            r.contains("quota") ||
            r.contains("api key") ||
            r.contains("permission") ||
            (code == 1008 && r.isNotEmpty())
    }

    private fun openWebSocket(isHandoff: Boolean, isReconnect: Boolean) {
        if (!running.get()) return

        val apiKey = savedApiKey
        val prompt = savedPrompt
        val tryPrompt = savedTryPrompt
        val tryTranscription = savedTryTranscription

        val wsUrl =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        val connectStartMs = System.currentTimeMillis()
        val request = Request.Builder().url(wsUrl).build()

        if (isHandoff) {
            DebugStore.log("Starting seamless handoff to fresh Gemini 3.5 Live session...")
            try { pendingWebSocket?.cancel() } catch (_: Exception) {}
            pendingWebSocket = null
        } else {
            isWsReady.set(false)
            if (isReconnect) {
                DebugStore.setStatus("กำลังเชื่อมต่อใหม่อัตโนมัติ...", true)
                DebugStore.log("Auto-reconnecting WebSocket (attempt $reconnectAttempts)...")
            }
            val prevWs = webSocket
            webSocket = null
            try { prevWs?.cancel() } catch (_: Exception) {}
        }

        val listener = object : WebSocketListener() {
            private var setupDone = false
            private var rxAudioCount = 0

            private fun isCurrentOrPending(ws: WebSocket): Boolean =
                ws === webSocket || ws === pendingWebSocket

            override fun onOpen(ws: WebSocket, response: Response) {
                if (!isCurrentOrPending(ws) || !running.get()) {
                    ws.close(1000, "Stopped")
                    return
                }
                val handshakeMs = System.currentTimeMillis() - connectStartMs
                DebugStore.setLatency(handshakeMs)
                DebugStore.log("WS connected (${handshakeMs}ms, handoff=$isHandoff), sending setup")
                reconnectAttempts = 0

                lastTxMillis.set(System.currentTimeMillis())
                val genConfig = JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put("translationConfig", JSONObject().put("targetLanguageCode", "th"))

                val setupObj = JSONObject().apply {
                    put("model", MODEL)
                    put("generationConfig", genConfig)
                    if (tryTranscription) {
                        put("outputAudioTranscription", JSONObject())
                        put("inputAudioTranscription", JSONObject())
                    }
                    if (tryPrompt && prompt.isNotEmpty()) {
                        put(
                            "systemInstruction",
                            JSONObject().put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", prompt))
                            )
                        )
                    }
                }
                ws.send(JSONObject().put("setup", setupObj).toString())
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (!isCurrentOrPending(ws)) return
                handleServerJson(text, ws)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                if (!isCurrentOrPending(ws)) return
                handleServerJson(bytes.utf8(), ws)
            }

            private fun handleServerJson(raw: String, ws: WebSocket) {
                try {
                    val json = JSONObject(raw)

                    if (json.has("error")) {
                        val errObj = json.optJSONObject("error")
                        val msg = errObj?.optString("message") ?: raw.take(200)
                        DebugStore.log("Server JSON error: $msg")
                        if (msg.contains("API key", ignoreCase = true) || msg.contains("quota", ignoreCase = true)) {
                            DebugStore.setStatus("Gemini Error: $msg", false)
                            stopEverything()
                            stopSelf()
                        } else if (ws === pendingWebSocket) {
                            pendingWebSocket = null
                            handoffInProgress.set(false)
                            ws.cancel()
                        } else {
                            scheduleReconnect(1000L)
                        }
                        return
                    }

                    if (json.has("setupComplete") && !setupDone) {
                        setupDone = true
                        val rtt = System.currentTimeMillis() - lastTxMillis.get()
                        DebugStore.setLatency(rtt)

                        if (ws === pendingWebSocket) {
                            val oldWs = webSocket
                            webSocket = ws
                            pendingWebSocket = null
                            handoffInProgress.set(false)
                            isWsReady.set(true)
                            scheduleProactiveRefresh()
                            try { oldWs?.close(1000, "Seamless handoff") } catch (_: Exception) {}
                            DebugStore.log("Seamless handoff complete (${rtt}ms) — continuous translation active!")
                            DebugStore.setStatus("กำลังพากย์ไทยสดต่อเนื่อง! (ต่ออายุเซสชันแล้ว)", true)
                        } else if (ws === webSocket) {
                            isWsReady.set(true)
                            scheduleProactiveRefresh()
                            DebugStore.log("setupComplete (${rtt}ms)! Capturing & translating audio...")
                            DebugStore.setStatus("กำลังพากย์ไทยสด! เปิด YouTube / IG ฟังได้เลย", true)
                        }
                        return
                    }

                    if (json.has("goAway") && ws === webSocket) {
                        val timeLeft = json.optJSONObject("goAway")?.optString("timeLeft").orEmpty()
                        DebugStore.log("Server sent goAway (timeLeft=$timeLeft) — starting seamless handoff now")
                        startSeamlessHandoff()
                        return
                    }

                    // Only play audio/transcript from the currently active socket
                    if (ws !== webSocket) return
                    val serverContent = json.optJSONObject("serverContent") ?: return

                    val txTs = lastTxMillis.get()
                    if (txTs > 0) {
                        val delay = (System.currentTimeMillis() - txTs).coerceIn(1L, 9999L)
                        DebugStore.setLatency(delay)
                    }

                    val outTx = serverContent.optJSONObject("outputTranscription")
                    if (outTx != null) {
                        val t = outTx.optString("text")
                        if (t.isNotEmpty()) DebugStore.appendTranscript(t)
                    }

                    val modelTurn = serverContent.optJSONObject("modelTurn")
                    val parts = modelTurn?.optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val part = parts.getJSONObject(i)
                            val inlineData = part.optJSONObject("inlineData")
                            if (inlineData != null) {
                                val b64 = inlineData.optString("data")
                                if (b64.isNotEmpty()) {
                                    val pcm = Base64.decode(b64, Base64.DEFAULT)
                                    if (!DebugStore.isMuted) {
                                        audioTrack?.write(pcm, 0, pcm.size)
                                    }
                                    rxAudioCount++
                                    if (rxAudioCount == 1 || rxAudioCount % 80 == 0) {
                                        DebugStore.log("RX Thai audio chunks: $rxAudioCount")
                                    }
                                }
                            }
                            val txt = part.optString("text")
                            if (txt.isNotEmpty()) DebugStore.appendTranscript(txt)
                        }
                    }
                } catch (e: Exception) {
                    DebugStore.log("JSON parse err: ${e.message}")
                }
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                if (ws === pendingWebSocket) {
                    DebugStore.log("Pending handoff WS closing ($code: $reason)")
                    pendingWebSocket = null
                    handoffInProgress.set(false)
                    return
                }
                if (ws !== webSocket) return
                DebugStore.log("WebSocket onClosing: code=$code reason=$reason")
                if (!running.get()) return
                isWsReady.set(false)

                if (isFatalBillingOrAuthError(code, reason)) {
                    val alert = if (reason.contains("free tier", ignoreCase = true) || reason.contains("billing", ignoreCase = true)) {
                        "โหมดฟรีหมดโควต้า: ต้องเปิด Billing ใน Google AI Studio จึงจะใช้ Live แปลสดได้"
                    } else {
                        "โควต้าหรือสิทธิ์ API มีปัญหา ($code: $reason)"
                    }
                    DebugStore.log("FATAL billing/auth error: $alert")
                    DebugStore.setStatus(alert, false)
                    stopEverything()
                    stopSelf()
                    return
                }

                if (code == 1007) {
                    if (savedTryTranscription && reason.contains("Transcription", ignoreCase = true)) {
                        DebugStore.log("Retrying without audioTranscription due to 1007...")
                        savedTryTranscription = false
                        scheduleReconnect(200L)
                        return
                    }
                    if (savedTryPrompt) {
                        DebugStore.log("Retrying without systemInstruction due to 1007...")
                        savedTryPrompt = false
                        scheduleReconnect(200L)
                        return
                    }
                }

                // If a handoff socket is already warming up, let it promote; otherwise reconnect
                if (pendingWebSocket == null) {
                    DebugStore.log("Session ended ($code: $reason). Reconnecting smoothly...")
                    scheduleReconnect(300L)
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (ws === pendingWebSocket) {
                    pendingWebSocket = null
                    handoffInProgress.set(false)
                    return
                }
                if (ws !== webSocket) return
                DebugStore.log("WebSocket onClosed: code=$code reason=$reason")
                if (!running.get()) return
                isWsReady.set(false)

                if (isFatalBillingOrAuthError(code, reason)) {
                    stopEverything()
                    stopSelf()
                    return
                }
                if (pendingWebSocket == null) {
                    scheduleReconnect(300L)
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                val codeInfo = response?.let { "HTTP ${it.code} ${it.message}" } ?: "no-http"
                if (ws === pendingWebSocket) {
                    DebugStore.log("Handoff WS failed ($codeInfo): ${t.message}")
                    pendingWebSocket = null
                    handoffInProgress.set(false)
                    return
                }
                if (ws !== webSocket) return
                DebugStore.log("WebSocket onFailure ($codeInfo): ${t.message}")
                if (running.get()) {
                    isWsReady.set(false)
                    if (response?.code == 400 || response?.code == 401 || response?.code == 403) {
                        DebugStore.setStatus("API Key ไม่ถูกต้องหรือไม่มีสิทธิ์ ($codeInfo)", false)
                        stopEverything()
                        stopSelf()
                        return
                    }
                    try { httpClient.connectionPool.evictAll() } catch (_: Exception) {}
                    reconnectAttempts++
                    val delay = (reconnectAttempts * 1000L).coerceAtMost(5000L)
                    DebugStore.setStatus("กำลังเชื่อมต่อใหม่ (รอบที่ $reconnectAttempts ใน ${delay}ms)...", true)
                    scheduleReconnect(delay)
                }
            }
        }

        val newSocket = httpClient.newWebSocket(request, listener)
        if (isHandoff) {
            pendingWebSocket = newSocket
        } else {
            webSocket = newSocket
        }
    }

    private fun startAudioCaptureLoop() {
        if (captureThread != null) return
        val rec = audioRecord ?: return
        try {
            rec.startRecording()
        } catch (e: Exception) {
            DebugStore.log("startRecording error: ${e.message}")
            return
        }

        captureThread = Thread {
            val buffer = ByteArray(1024) // 32ms at 16kHz mono PCM16
            var consecutiveErrors = 0
            while (running.get()) {
                val read = rec.read(buffer, 0, buffer.size)
                if (read > 0) {
                    consecutiveErrors = 0
                    val ws = webSocket
                    if (ws != null && isWsReady.get() && ws.queueSize() <= MAX_WS_QUEUE_BYTES) {
                        val b64 = Base64.encodeToString(buffer, 0, read, Base64.NO_WRAP)
                        lastTxMillis.set(System.currentTimeMillis())
                        val chunk = JSONObject()
                            .put("mimeType", "audio/pcm;rate=16000")
                            .put("data", b64)
                        val payload = JSONObject().put(
                            "realtimeInput",
                            JSONObject().put("mediaChunks", JSONArray().put(chunk))
                        )
                        ws.send(payload.toString())
                    }
                } else if (read < 0) {
                    consecutiveErrors++
                    DebugStore.log("AudioRecord.read error: $read (count=$consecutiveErrors)")
                    if (consecutiveErrors >= 5) break
                    try { Thread.sleep(50) } catch (_: InterruptedException) { break }
                }
            }
        }.apply {
            name = "Nexsus-AudioCapture"
            start()
        }
    }

    private fun removeFloatingBubble() {
        mainHandler.post {
            floatingView?.let {
                try { windowManager?.removeView(it) } catch (_: Exception) {}
            }
            floatingView = null
        }
    }

    private fun stopEverything() {
        val wasActive = running.getAndSet(false) || webSocket != null || pendingWebSocket != null || audioRecord != null
        isWsReady.set(false)
        handoffInProgress.set(false)
        mainHandler.removeCallbacks(reconnectRunnable)
        mainHandler.removeCallbacks(proactiveRefreshRunnable)
        releaseWakeLock()
        removeFloatingBubble()

        try { captureThread?.interrupt() } catch (_: Exception) {}
        captureThread = null

        try { pendingWebSocket?.close(1000, "User stopped") } catch (_: Exception) {}
        pendingWebSocket = null

        try { webSocket?.close(1000, "User stopped") } catch (_: Exception) {}
        webSocket = null

        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null

        try {
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        audioTrack = null

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {}
        mediaProjection = null

        if (wasActive) {
            DebugStore.setStatus("หยุดการทำงานแล้ว", false)
        }
    }

    override fun onStateChanged() {
        tvFloatStatus?.text = DebugStore.status
        val ms = DebugStore.latencyMs
        val msText = if (ms >= 0) "$ms ms" else "-- ms"
        tvBubbleLatency?.text = msText
        tvFloatLatency?.text = "Delay: $msText"
        btnFloatMute?.text = if (DebugStore.isMuted) "เปิดเสียง" else "ปิดเสียง"

        val t = DebugStore.getTranscript()
        if (t.isNotEmpty()) {
            tvFloatTranscript?.text = t.takeLast(220)
        }
    }

    override fun onDestroy() {
        DebugStore.removeListener(this)
        stopEverything()
        super.onDestroy()
    }
}
