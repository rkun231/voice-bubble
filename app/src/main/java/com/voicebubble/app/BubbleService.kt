package com.voicebubble.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.hypot
import kotlin.math.max

/**
 * 다른 앱 위에 떠 있는 버블.
 * 누르면 녹음 → 다시 누르면 받아쓰기·다듬기 → 지금 입력칸에 넣기 (안 되면 클립보드).
 * 처리 중(노란색)에 누르면 취소한다.
 *
 * 앱 화면에서 '버블 켜기'를 눌렀을 때 마이크용 포그라운드 서비스로 시작해야
 * 다른 앱을 쓰는 동안에도 마이크를 쓸 수 있다.
 */
class BubbleService : Service() {

    private enum class State { IDLE, RECORDING, PROCESSING }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var wm: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private var bubble: BubbleView? = null

    private var state = State.IDLE
    private var recorder: Recorder? = null
    private var peak = 0
    private var meterJob: Job? = null
    private var limitJob: Job? = null
    private var workJob: Job? = null
    private var resetJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        // 앱이 비정상 종료돼 남은 녹음 파일이 있으면 지운다
        cacheDir.listFiles { f -> f.name.startsWith("rec_") }?.forEach { it.delete() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs(this).bubbleWanted = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RESIZE) {
            // 설정에서 버블 크기를 바꿨을 때. 버블이 없으면(꺼져 있으면) 아무것도 하지 않고 끝낸다.
            if (bubble != null) resize() else if (!running) stopSelf()
            return START_NOT_STICKY
        }
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (bubble == null) {
            if (!Settings.canDrawOverlays(this)) {
                toast("‘다른 앱 위에 표시’ 권한을 먼저 켜 주세요")
                stopSelf()
                return START_NOT_STICKY
            }
            showBubble()
        }
        running = true
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        recorder?.let {
            it.stop()
            it.discard()
        }
        recorder = null
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 화면을 돌렸을 때 버블이 화면 밖으로 나가지 않게
        val view = bubble ?: return
        clampPosition()
        runCatching { wm.updateViewLayout(view, params) }
    }

    // ───────────── 알림·포그라운드 ─────────────

    private fun goForeground(): Boolean = try {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (e: Exception) {
        toast("버블을 켜지 못했어요. 마이크 권한을 확인해 주세요.")
        false
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "버블 실행 알림", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "버블이 켜져 있는 동안 표시됩니다"
                    setShowBadge(false)
                }
            )
        }
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BubbleService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("받아쓰기 버블 켜짐")
            .setContentText("버블을 누르면 녹음, 다시 누르면 받아쓰기")
            .setOngoing(true)
            .setContentIntent(openApp)
            .addAction(
                Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_mic), "버블 끄기", stop).build()
            )
            .build()
    }

    // ───────────── 버블 창 ─────────────

    private fun showBubble() {
        val size = dp(Prefs(this).bubbleDp)
        params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // 버블을 눌러도 지금 쓰던 입력칸의 포커스(키보드)를 빼앗지 않게 한다
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val prefs = Prefs(this@BubbleService)
            val (w, h) = screenSize()
            x = if (prefs.bubbleX >= 0) prefs.bubbleX else w - size
            y = if (prefs.bubbleY >= 0) prefs.bubbleY else h / 3
        }
        clampPosition()
        val view = BubbleView(this)
        view.setOnTouchListener(TouchHandler())
        wm.addView(view, params)
        bubble = view
    }

    /** 가운데 자리는 그대로 두고 크기만 바꾼다 */
    private fun resize() {
        val view = bubble ?: return
        val size = dp(Prefs(this).bubbleDp)
        if (size == params.width) return
        params.x += (params.width - size) / 2
        params.y += (params.height - size) / 2
        params.width = size
        params.height = size
        clampPosition()
        runCatching { wm.updateViewLayout(view, params) }
        savePosition()
    }

    private fun screenSize(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = resources.displayMetrics
            m.widthPixels to m.heightPixels
        }

    private fun clampPosition() {
        val (w, h) = screenSize()
        params.x = params.x.coerceIn(0, max(0, w - params.width))
        params.y = params.y.coerceIn(0, max(0, h - params.height))
    }

    private fun savePosition() {
        val prefs = Prefs(this)
        prefs.bubbleX = params.x
        prefs.bubbleY = params.y
    }

    /** 살짝 누르면 탭, 끌면 이동 */
    @SuppressLint("ClickableViewAccessibility")
    private inner class TouchHandler : View.OnTouchListener {
        private val slop = ViewConfiguration.get(this@BubbleService).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && hypot(dx, dy) > slop) dragging = true
                    if (dragging) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        clampPosition()
                        runCatching { wm.updateViewLayout(v, params) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    if (dragging) {
                        savePosition()
                    } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onTap()
                    }
                }
            }
            return true
        }
    }

    // ───────────── 녹음 → 처리 → 입력 ─────────────

    private fun onTap() {
        when (state) {
            State.IDLE -> startRecording()
            State.RECORDING -> finishRecording()
            State.PROCESSING -> cancelProcessing()
        }
    }

    private fun startRecording() {
        if (Prefs(this).apiKey.isBlank()) {
            toast("설정 화면에서 Groq API 키를 먼저 저장해 주세요")
            openSettings()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("마이크 권한을 켜 주세요")
            openSettings()
            return
        }
        val rec = Recorder(this)
        try {
            rec.start()
        } catch (e: Exception) {
            toast("녹음을 시작하지 못했어요. 통화 중이거나 다른 앱이 마이크를 쓰고 있는지 확인해 주세요.")
            return
        }
        recorder = rec
        peak = 0
        setState(State.RECORDING)
        meterJob = scope.launch {
            while (isActive) {
                val a = rec.amplitude()
                if (a > peak) peak = a
                bubble?.setLevel(a / 12_000f)
                delay(70)
            }
        }
        limitJob = scope.launch {
            delay(MAX_RECORD_MS)
            toast("최대 녹음 시간(15분)이 지나 자동으로 멈췄어요")
            finishRecording()
        }
    }

    private fun finishRecording() {
        val rec = recorder ?: return
        recorder = null
        meterJob?.cancel()
        limitJob?.cancel()
        val duration = rec.stop()
        val file = rec.file
        if (file == null || duration < MIN_RECORD_MS) {
            rec.discard()
            toast("너무 짧아요. 버블을 누르고 말씀하신 뒤 다시 눌러 주세요.")
            setState(State.IDLE)
            return
        }
        if (peak in 1 until SILENCE_PEAK) {
            rec.discard()
            toast("소리가 거의 들리지 않았어요. 마이크를 확인해 주세요.")
            setState(State.IDLE)
            return
        }

        setState(State.PROCESSING)
        workJob = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { Pipeline(applicationContext).run(file) }
                if (result.text.isBlank()) {
                    toast("알아들은 말이 없어요. 다시 말씀해 주세요.")
                    setState(State.IDLE)
                } else {
                    deliver(result)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: GroqException) {
                toast(e.userMessage, long = true)
                setState(State.IDLE)
            } catch (e: IOException) {
                toast("인터넷 연결을 확인해 주세요.")
                setState(State.IDLE)
            } catch (e: Exception) {
                toast("처리 중 오류가 났어요: ${e.message ?: e.javaClass.simpleName}", long = true)
                setState(State.IDLE)
            } finally {
                file.delete()
            }
        }
    }

    private fun cancelProcessing() {
        workJob?.cancel()
        workJob = null
        setState(State.IDLE)
        toast("취소했어요")
    }

    private fun deliver(result: Pipeline.Result) {
        val service = InsertService.instance
        val inserted = service != null && runCatching { service.insert(result.text) }.getOrDefault(false)
        if (!inserted) copyToClipboard(result.text)

        val message = when {
            inserted -> result.warning
            service == null -> "클립보드에 복사했어요. 입력칸을 길게 눌러 붙여넣기 하세요. (접근성을 켜면 바로 입력돼요)"
            else -> "입력칸을 찾지 못해 클립보드에 복사했어요. 길게 눌러 붙여넣기 하세요."
        }
        if (message != null) {
            toast(if (!inserted && result.warning != null) "$message\n${result.warning}" else message, long = true)
        }
        flash(if (inserted) BubbleView.Mode.DONE else BubbleView.Mode.COPIED)
    }

    // ───────────── 상태 표시 ─────────────

    private fun setState(s: State) {
        state = s
        resetJob?.cancel()
        bubble?.mode = when (s) {
            State.IDLE -> BubbleView.Mode.IDLE
            State.RECORDING -> BubbleView.Mode.RECORDING
            State.PROCESSING -> BubbleView.Mode.PROCESSING
        }
    }

    /** 잠깐 초록(입력 완료)이나 주황(클립보드)으로 보였다가 대기로 돌아간다 */
    private fun flash(mode: BubbleView.Mode) {
        state = State.IDLE
        bubble?.mode = mode
        resetJob?.cancel()
        resetJob = scope.launch {
            delay(900)
            if (state == State.IDLE) bubble?.mode = BubbleView.Mode.IDLE
        }
    }

    // ───────────── 도우미 ─────────────

    private fun copyToClipboard(text: String) {
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("받아쓰기", text))
    }

    private fun openSettings() {
        runCatching {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun toast(message: String, long: Boolean = false) {
        Toast.makeText(applicationContext, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val ACTION_STOP = "com.voicebubble.app.STOP"
        const val ACTION_RESIZE = "com.voicebubble.app.RESIZE"
        private const val CHANNEL_ID = "bubble"
        private const val NOTIFICATION_ID = 1
        private const val MIN_RECORD_MS = 500L
        private const val MAX_RECORD_MS = 15 * 60 * 1000L
        private const val SILENCE_PEAK = 150

        @Volatile
        var running = false
            private set
    }
}
