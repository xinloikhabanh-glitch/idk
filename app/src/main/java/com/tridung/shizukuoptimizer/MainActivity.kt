package com.tridung.shizukuoptimizer

import android.app.ActivityManager
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.StatFs
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.tridung.shizukuoptimizer.databinding.ActivityMainBinding
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private val worker = Executors.newSingleThreadExecutor()
    private val permissionCode = 1001
    private val prefs by lazy { getSharedPreferences("original_settings", MODE_PRIVATE) }
    private var busy = false

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == permissionCode) runOnUiThread {
            updateStatus()
            log(if (result == PackageManager.PERMISSION_GRANTED) "Đã cấp quyền Shizuku." else "Chưa được cấp quyền.")
        }
    }
    private val binderReceived = Shizuku.OnBinderReceivedListener { runOnUiThread { updateStatus() } }
    private val binderDead = Shizuku.OnBinderDeadListener { runOnUiThread { updateStatus() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        b.seekPointerSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { b.tvPointerLabel.text = "Pointer speed (chuột ngoài): ${p - 7}" }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        b.seekAnimScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { b.tvAnimLabel.text = "Animation scale: ${scale()}x" }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        b.btnRequestShizuku.setOnClickListener {
            if (!Shizuku.pingBinder()) log("Hãy khởi động dịch vụ trong ứng dụng Shizuku.")
            else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) updateStatus()
            else Shizuku.requestPermission(permissionCode)
        }
        b.btnRefreshInfo.setOnClickListener { refreshInfo() }
        b.btnGaming.setOnClickListener { b.seekPointerSpeed.progress = 7; b.seekAnimScale.progress = 0; b.etDpi.setText(""); log("Gaming: giảm hiệu ứng chuyển cảnh; không làm tăng FPS/GPU.") }
        b.btnBalanced.setOnClickListener { b.seekPointerSpeed.progress = 7; b.seekAnimScale.progress = 10; b.etDpi.setText(""); log("Balanced: animation 1.0x.") }
        b.btnBattery.setOnClickListener { b.seekPointerSpeed.progress = 7; b.seekAnimScale.progress = 5; b.etDpi.setText(""); log("Battery: animation 0.5x; không ép xung hay giới hạn CPU.") }
        b.btnApply.setOnClickListener { applySettings() }
        b.btnRestore.setOnClickListener { restoreSettings() }
        b.btnGenerateBrevent.setOnClickListener { generateModule() }
        updateStatus()
        refreshInfo()
    }

    private fun refreshInfo() {
        try {
            val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val fs = StatFs(filesDir.absolutePath)
            val battery = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            val ramTotal = mi.totalMem / 1048576
            val ramFree = mi.availMem / 1048576
            val storageTotal = fs.totalBytes / 1073741824
            val storageFree = fs.availableBytes / 1073741824
            b.tvDeviceInfo.text = listOf(
                "Thiết bị: ${Build.MANUFACTURER} ${Build.MODEL}",
                "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                "RAM: $ramFree / $ramTotal MB trống",
                "Bộ nhớ trong: $storageFree / $storageTotal GB trống",
                "Pin: ${if (level >= 0) "$level%" else "N/A"}   Nhiệt độ pin: ${if (temp >= 0) String.format(Locale.US, "%.1f°C", temp / 10f) else "N/A"}",
                "CPU ABI: ${Build.SUPPORTED_ABIS.joinToString()}"
            ).joinToString("\n")
        } catch (e: Exception) { b.tvDeviceInfo.text = "Không đọc được: ${e.message}" }
    }

    private fun scale() = String.format(Locale.US, "%.1f", b.seekAnimScale.progress / 10f)

    private fun applySettings() {
        if (!ready()) return
        val pointer = b.seekPointerSpeed.progress - 7
        val anim = scale()
        val dpiText = b.etDpi.text.toString().trim()
        val dpi = if (dpiText.isEmpty()) null else dpiText.toIntOrNull()
        if (dpiText.isNotEmpty() && (dpi == null || dpi !in 240..640)) { log("DPI chỉ nhận 240–640; để trống để giữ nguyên."); return }
        setBusy(true)
        worker.execute {
            if (!prefs.getBoolean("saved", false)) {
                val original = capture()
                if (original != null) prefs.edit().putBoolean("saved", true).putString("values", original).apply()
            }
            val out = mutableListOf<String>()
            out += shell("settings put system pointer_speed $pointer")
            out += shell("settings put global window_animation_scale $anim")
            out += shell("settings put global transition_animation_scale $anim")
            out += shell("settings put global animator_duration_scale $anim")
            if (dpi != null) out += shell("wm density $dpi")
            runOnUiThread { setBusy(false); log(out.joinToString("\n") + "\nCấu hình gốc đã được lưu (nếu đọc được)."); Toast.makeText(this, "Đã áp dụng", Toast.LENGTH_SHORT).show() }
        }
    }

    // Save the exact current values as a compact, newline-separated snapshot.
    private fun capture(): String? {
        val p = raw("settings get system pointer_speed").out.toIntOrNull() ?: return null
        val w = raw("settings get global window_animation_scale").out.ifBlank { "1.0" }
        val t = raw("settings get global transition_animation_scale").out.ifBlank { "1.0" }
        val a = raw("settings get global animator_duration_scale").out.ifBlank { "1.0" }
        val d = Regex("Override density: (\\d+)").find(raw("wm density").out)?.groupValues?.get(1) ?: "0"
        return listOf(p.toString(), w, t, a, d).joinToString("\n")
    }

    private fun restoreSettings() {
        if (!ready()) return
        val saved = prefs.getString("values", null)
        if (!prefs.getBoolean("saved", false) || saved == null) { log("Chưa có cấu hình gốc. Hãy áp dụng một lần để lưu trước."); return }
        val v = saved.lines()
        if (v.size < 5) { log("Bản sao lưu không hợp lệ."); return }
        setBusy(true)
        worker.execute {
            val out = mutableListOf<String>()
            out += shell("settings put system pointer_speed ${v[0].toIntOrNull() ?: 0}")
            out += shell("settings put global window_animation_scale ${safeScale(v[1])}")
            out += shell("settings put global transition_animation_scale ${safeScale(v[2])}")
            out += shell("settings put global animator_duration_scale ${safeScale(v[3])}")
            val density = v[4].toIntOrNull() ?: 0
            out += shell(if (density > 0) "wm density $density" else "wm density reset")
            runOnUiThread { setBusy(false); log("Đã khôi phục cấu hình gốc:\n" + out.joinToString("\n")) }
        }
    }

    private fun safeScale(s: String) = String.format(Locale.US, "%.1f", (s.toFloatOrNull() ?: 1f).coerceIn(0f, 10f))

    private fun generateModule() {
        val p = b.seekPointerSpeed.progress - 7
        val a = scale()
        val dText = b.etDpi.text.toString().trim()
        val d = if (dText.isEmpty()) null else dText.toIntOrNull()
        if (dText.isNotEmpty() && (d == null || d !in 240..640)) { log("DPI chỉ nhận 240–640."); return }
        val dpiCmd = if (d == null) "# Keep current density" else "wm density $d"
        val script = """#!/system/bin/sh
# TriDung TouchBoost 3.0 - non-root safe system settings
settings put system pointer_speed $p
settings put global window_animation_scale $a
settings put global transition_animation_scale $a
settings put global animator_duration_scale $a
$dpiCmd
echo "TouchBoost 3.0 applied"
""".trimIndent() + "\n"
        try {
            val dir = File(getExternalFilesDir(null), "brevent_modules").apply { mkdirs() }
            val file = File(dir, "TriDung_TouchBoost_v3.sh")
            file.writeText(script)
            b.tvBreventPath.text = file.absolutePath
            log("Đã xuất script Brevent. Chỉ thay đổi pointer/animation/DPI, không can thiệp dữ liệu game.")
        } catch (e: Exception) { log("Xuất module lỗi: ${e.message}") }
    }

    private fun ready(): Boolean {
        if (!Shizuku.pingBinder()) { log("Shizuku chưa chạy."); return false }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) { Shizuku.requestPermission(permissionCode); log("Đang yêu cầu quyền Shizuku."); return false }
        return true
    }

    private fun updateStatus() {
        val active = Shizuku.pingBinder()
        val granted = active && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        b.tvShizukuStatus.text = when { !active -> "Shizuku: CHƯA CHẠY"; !granted -> "Shizuku: CHƯA CẤP QUYỀN"; else -> "Shizuku: SẴN SÀNG" }
        if (!busy) { b.btnApply.isEnabled = granted; b.btnRestore.isEnabled = granted }
    }

    private fun setBusy(v: Boolean) {
        busy = v
        val enabled = !v && Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        b.btnApply.isEnabled = enabled
        b.btnRestore.isEnabled = enabled
        b.btnRequestShizuku.isEnabled = !v
        b.btnGenerateBrevent.isEnabled = !v
    }

    private data class Result(val code: Int, val out: String, val err: String)
    private fun raw(command: String): Result = try {
        val method = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java).apply { isAccessible = true }
        val process = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
        val out = BufferedReader(InputStreamReader(process.inputStream)).readText().trim()
        val err = BufferedReader(InputStreamReader(process.errorStream)).readText().trim()
        Result(process.waitFor(), out, err)
    } catch (e: Exception) { Result(-1, "", e.message ?: "Unknown error") }

    private fun shell(command: String): String {
        val r = raw(command)
        return if (r.code == 0) "[OK] $command" else "[ERR ${r.code}] $command: ${r.err.ifBlank { r.out }}"
    }
    private fun log(s: String) { b.tvLog.text = s }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        Shizuku.removeBinderReceivedListener(binderReceived)
        Shizuku.removeBinderDeadListener(binderDead)
        worker.shutdown()
        super.onDestroy()
    }
}
