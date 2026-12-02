package com.voicebubble.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.IOException

/** 설정 화면: API 키, 용어 목록, 저장, 권한 켜기, 버블 켜기/끄기 */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var root: View
    private lateinit var apiKey: EditText
    private lateinit var terms: EditText
    private lateinit var sttModel: EditText
    private lateinit var llmModel: EditText
    private lateinit var saveStatus: TextView
    private lateinit var permMic: Button
    private lateinit var permNotif: Button
    private lateinit var permOverlay: Button
    private lateinit var permAccess: Button
    private lateinit var permBattery: Button
    private lateinit var bubbleButton: Button
    private val scope = MainScope()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        root = findViewById(R.id.root)
        applySystemBarPadding()

        apiKey = findViewById(R.id.apiKey)
        terms = findViewById(R.id.terms)
        sttModel = findViewById(R.id.sttModel)
        llmModel = findViewById(R.id.llmModel)
        saveStatus = findViewById(R.id.saveStatus)
        permMic = findViewById(R.id.permMic)
        permNotif = findViewById(R.id.permNotif)
        permOverlay = findViewById(R.id.permOverlay)
        permAccess = findViewById(R.id.permAccess)
        permBattery = findViewById(R.id.permBattery)
        bubbleButton = findViewById(R.id.bubble)

        apiKey.setText(prefs.apiKey)
        terms.setText(prefs.terms)
        sttModel.setText(prefs.sttModel)
        llmModel.setText(prefs.llmModel)

        findViewById<CheckBox>(R.id.showKey).setOnCheckedChangeListener { _, show ->
            val variation =
                if (show) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
            apiKey.inputType = InputType.TYPE_CLASS_TEXT or variation
            apiKey.setSelection(apiKey.text.length)
        }

        findViewById<Button>(R.id.save).setOnClickListener {
            if (saveFields()) {
                toast("저장했어요")
                verifyKey()
            }
        }
        permMic.setOnClickListener { askRuntime(Manifest.permission.RECORD_AUDIO, REQ_MIC) }
        permNotif.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 33) askRuntime(Manifest.permission.POST_NOTIFICATIONS, REQ_NOTIF)
        }
        permOverlay.setOnClickListener { openOverlaySettings() }
        permAccess.setOnClickListener { openAccessibilitySettings() }
        findViewById<Button>(R.id.appInfo).setOnClickListener { openAppInfo() }
        permBattery.setOnClickListener { askBatteryExemption() }
        bubbleButton.setOnClickListener { toggleBubble() }

        if (Build.VERSION.SDK_INT < 33) permNotif.visibility = View.GONE
    }

    override fun onResume() {
        super.onResume()
        refresh()
        // 폰을 다시 켠 뒤처럼, 켜 두었던 버블이 꺼져 있으면 다시 켠다
        if (prefs.bubbleWanted && !BubbleService.running && missingForBubble() == null) {
            startBubble()
            root.postDelayed({ refresh() }, 500)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    // ───────────── 저장 ─────────────

    /** 입력한 값을 저장한다. 키에 이상한 글자가 있으면 저장하지 않고 false. */
    private fun saveFields(): Boolean {
        val key = apiKey.text.toString().filterNot { it.isWhitespace() }
        if (key.any { it.code !in 33..126 }) {
            toast("API 키에 쓸 수 없는 글자가 섞여 있어요. 다시 복사해서 붙여 넣어 주세요.")
            return false
        }
        prefs.apiKey = key
        prefs.terms = terms.text.toString()
        prefs.sttModel = sttModel.text.toString()
        prefs.llmModel = llmModel.text.toString()
        apiKey.setText(key)
        sttModel.setText(prefs.sttModel)
        llmModel.setText(prefs.llmModel)
        return true
    }

    /** 저장한 키로 Groq에 접속해 키와 모델 이름이 맞는지 확인한다 */
    private fun verifyKey() {
        val key = prefs.apiKey
        if (key.isBlank()) {
            saveStatus.text = "API 키가 비어 있어요. 키를 넣어야 받아쓰기를 할 수 있어요."
            return
        }
        val stt = prefs.sttModel
        val llm = prefs.llmModel
        saveStatus.text = "키 확인 중…"
        scope.launch {
            saveStatus.text = try {
                val ids = GroqClient(key).listModels()
                val missing = listOf(stt, llm).filter { it !in ids }
                if (missing.isEmpty()) "✓ 키 확인 완료. 바로 쓸 수 있어요."
                else "키는 맞지만 이 모델을 찾을 수 없어요: ${missing.joinToString()} (고급 설정 확인)"
            } catch (e: GroqException) {
                e.userMessage
            } catch (e: IOException) {
                "인터넷에 연결되지 않아 키를 확인하지 못했어요. (저장은 됐어요)"
            } catch (e: Exception) {
                "키를 확인하지 못했어요: ${e.message}"
            }
        }
    }

    // ───────────── 권한 ─────────────

    private fun refresh() {
        permMic.text = if (granted(Manifest.permission.RECORD_AUDIO)) "✓ 마이크 켜짐" else "마이크 권한 켜기"
        if (Build.VERSION.SDK_INT >= 33) {
            permNotif.text = if (granted(Manifest.permission.POST_NOTIFICATIONS)) "✓ 알림 켜짐" else "알림 권한 켜기"
        }
        permOverlay.text =
            if (Settings.canDrawOverlays(this)) "✓ 다른 앱 위에 표시 켜짐" else "다른 앱 위에 표시 켜기"
        permAccess.text =
            if (InsertService.isEnabled(this)) "✓ 접근성 켜짐 (입력칸에 바로 넣기)" else "접근성 켜기 (입력칸에 바로 넣기)"
        val pm = getSystemService(PowerManager::class.java)
        permBattery.text =
            if (pm.isIgnoringBatteryOptimizations(packageName)) "✓ 배터리 최적화 제외됨" else "배터리 최적화에서 빼기 (권장)"
        bubbleButton.text = if (BubbleService.running) "버블 끄기" else "버블 켜기"
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun askRuntime(permission: String, requestCode: Int) {
        if (granted(permission)) {
            toast("이미 켜져 있어요")
            return
        }
        if (prefs.wasAsked(permission) && !shouldShowRequestPermissionRationale(permission)) {
            // 두 번 거절하면 시스템 창이 다시 뜨지 않아서 앱 정보에서 직접 켜야 한다
            toast("앱 정보 → 권한에서 직접 허용해 주세요")
            openAppInfo()
            return
        }
        prefs.markAsked(permission)
        requestPermissions(arrayOf(permission), requestCode)
    }

    private fun openOverlaySettings() {
        launchSettings(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        )
    }

    private fun openAccessibilitySettings() {
        toast("‘설치된 앱’에서 ‘받아쓰기 버블’을 찾아 켜 주세요", long = true)
        val component = ComponentName(this, InsertService::class.java).flattenToString()
        launchSettings(
            Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, component),
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        )
    }

    private fun openAppInfo() {
        launchSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    @SuppressLint("BatteryLife")
    private fun askBatteryExemption() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            toast("이미 제외돼 있어요")
            return
        }
        launchSettings(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        )
    }

    private fun launchSettings(intent: Intent, fallback: Intent? = null) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            try {
                if (fallback != null) startActivity(fallback) else toast("설정 화면을 열지 못했어요")
            } catch (e2: Exception) {
                toast("설정 화면을 열지 못했어요")
            }
        }
    }

    // ───────────── 버블 ─────────────

    private fun toggleBubble() {
        if (BubbleService.running) {
            prefs.bubbleWanted = false
            stopService(Intent(this, BubbleService::class.java))
        } else {
            if (!saveFields()) return
            val missing = missingForBubble()
            if (missing != null) {
                toast(missing)
                return
            }
            prefs.bubbleWanted = true
            startBubble()
        }
        root.postDelayed({ refresh() }, 400)
    }

    /** 버블을 켜는 데 빠진 것. 다 갖췄으면 null. */
    private fun missingForBubble(): String? = when {
        prefs.apiKey.isBlank() -> "먼저 API 키를 넣고 저장해 주세요"
        !granted(Manifest.permission.RECORD_AUDIO) -> "마이크 권한을 먼저 켜 주세요"
        !Settings.canDrawOverlays(this) -> "‘다른 앱 위에 표시’를 먼저 켜 주세요"
        else -> null
    }

    private fun startBubble() {
        try {
            startForegroundService(Intent(this, BubbleService::class.java))
        } catch (e: Exception) {
            toast("버블을 켜지 못했어요: ${e.message}")
        }
    }

    // ───────────── 화면 ─────────────

    /** Android 11 이상에서 상태 표시줄·내비게이션 바·키보드에 내용이 가리지 않게 여백을 준다 */
    @Suppress("DEPRECATION")
    private fun applySystemBarPadding() {
        if (Build.VERSION.SDK_INT < 30) return
        window.setDecorFitsSystemWindows(false)
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsets.CONSUMED
        }
    }

    private fun toast(message: String, long: Boolean = false) {
        Toast.makeText(this, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val REQ_MIC = 1
        private const val REQ_NOTIF = 2
    }
}
