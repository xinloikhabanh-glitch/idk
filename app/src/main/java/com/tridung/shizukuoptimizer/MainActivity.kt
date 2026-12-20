package com.tridung.shizukuoptimizer

import android.app.ActivityManager
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.StatFs
import android.os.PowerManager
import android.widget.SeekBar
import android.view.View
import android.view.ViewGroup
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.animation.DecelerateInterpolator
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
    private val profilePrefs by lazy { getSharedPreferences("system_profile_backup_v4", MODE_PRIVATE) }
    private val gameProfilePrefs by lazy { getSharedPreferences("game_profiles_v10", MODE_PRIVATE) }
    private var selectedProfile = "balanced"
    private var busy = false
    private val hudHandler = Handler(Looper.getMainLooper())
    private var hudRunning = false
    private var touchEvents = 0
    private var touchMoves = 0
    private var touchMaxPointers = 0
    private var touchStartTime = 0L
    private var touchLastEventTime = 0L
    private val touchIntervals = mutableListOf<Long>()
    private val touchStepSizes = mutableListOf<Float>()
    private var touchLastX = 0f
    private var touchLastY = 0f
    private val hudTick = object : Runnable { override fun run() { if (!hudRunning || isFinishing) return; updateHud(); hudHandler.postDelayed(this, 2000L) } }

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
        applyLiquidGlassStyle()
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
        b.btnGaming.setOnClickListener { selectedProfile = "gaming"; b.seekPointerSpeed.progress = 7; b.seekAnimScale.progress = 5; b.etDpi.setText(""); log("Gaming: animation 0.5x; sẽ tắt banner nổi, gợi ý xoay và thẻ nhạc chờ khi bấm Áp dụng.") }
        b.btnBalanced.setOnClickListener { selectedProfile = "balanced"; b.seekPointerSpeed.progress = 7; b.seekAnimScale.progress = 5; b.etDpi.setText(""); log("Balanced: animation 0.5x; không thay đổi thông báo hay kết nối.") }
        b.btnBattery.setOnClickListener { selectedProfile = "battery"; b.seekPointerSpeed.progress = 7; b.seekAnimScale.progress = 5; b.etDpi.setText(""); log("Battery: animation 0.5x; giữ nguyên kết nối, thông báo và giới hạn CPU.") }
        b.btnApply.setOnClickListener { applySettings() }
        b.btnRestore.setOnClickListener { restoreSettings() }
        b.btnGenerateBrevent.setOnClickListener { generateModule() }
        b.btnDiagnostics.setOnClickListener { runDiagnostics() }
        b.btnRefreshGames.setOnClickListener { refreshGameLibrary() }
        b.btnLaunchGame.setOnClickListener { launchSelectedApp() }
        b.btnHudToggle.setOnClickListener { toggleHud() }
        b.btnBuildAdb.setOnClickListener { buildAdbCommand() }
        b.btnRunAdbReadOnly.setOnClickListener { runReadOnlyAdbCommand() }
        b.btnPluginScan.setOnClickListener { scanPluginPacks() }
        b.btnPluginTemplate.setOnClickListener { createPluginTemplate() }
        b.btnHealthReport.setOnClickListener { generateHealthReport() }
        b.btnSaveGameProfile.setOnClickListener { saveGameProfile() }
        b.btnLoadGameProfile.setOnClickListener { loadGameProfile() }
        b.touchSurface.setOnTouchListener { _, event -> recordTouchEvent(event); true }
        val rates = windowManager.defaultDisplay.supportedModes.map { String.format(Locale.US, "%.0f", it.refreshRate) }.distinct().joinToString(" / ")
        b.tvRefreshSupported.text = "Tần số quét máy hỗ trợ: $rates Hz"
        updateStatus()
        refreshInfo()
        refreshGameLibrary()
        scanPluginPacks()
    }


    private fun glassDrawable(fill: Int, stroke: Int, radius: Float = 22f): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(fill, Color.argb(22, 255, 255, 255), fill)
        ).apply {
            cornerRadius = radius * resources.displayMetrics.density
            setStroke((1f * resources.displayMetrics.density).toInt().coerceAtLeast(1), stroke)
        }
    }

    private fun applyLiquidGlassStyle() {
        val density = resources.displayMetrics.density
        b.root.setBackground(GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(8, 15, 29), Color.rgb(20, 31, 53), Color.rgb(9, 18, 34))
        ))
        b.root.alpha = 0f
        b.root.translationY = 18f * density
        b.root.animate().alpha(1f).translationY(0f).setDuration(520L)
            .setInterpolator(DecelerateInterpolator()).start()

        fun styleTree(view: View) {
            when (view) {
                is android.widget.Button -> {
                    val primary = view.id == b.btnApply.id
                    view.background = glassDrawable(
                        if (primary) Color.rgb(34, 104, 176) else Color.argb(105, 145, 177, 220),
                        if (primary) Color.rgb(142, 207, 255) else Color.argb(105, 220, 238, 255),
                        18f
                    )
                    view.setTextColor(Color.WHITE)
                    view.elevation = 3f * density
                    view.minHeight = (48f * density).toInt()
                    view.setOnTouchListener { v, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.975f).scaleY(0.975f)
                                .setDuration(90L).setInterpolator(DecelerateInterpolator()).start()
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f)
                                .setDuration(190L).setInterpolator(android.view.animation.OvershootInterpolator(1.15f)).start()
                        }
                        false
                    }
                }
                is android.widget.TextView -> {
                    if (view.background != null && view !is android.widget.Button && view !is android.widget.EditText) {
                        view.background = glassDrawable(
                            Color.argb(54, 190, 220, 255),
                            Color.argb(55, 220, 240, 255),
                            16f
                        )
                    }
                }
                is android.widget.EditText -> {
                    view.background = glassDrawable(
                        Color.argb(72, 185, 215, 255),
                        Color.argb(95, 220, 240, 255),
                        14f
                    )
                    view.setPadding((14 * density).toInt(), view.paddingTop, (14 * density).toInt(), view.paddingBottom)
                }
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) styleTree(view.getChildAt(i))
            }
        }
        styleTree(b.root)
        b.btnApply.text = "✦  Áp dụng thiết lập"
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
        val refreshText = b.etRefreshRate.text.toString().trim()
        val refresh = if (refreshText.isEmpty()) null else refreshText.toFloatOrNull()
        val supported = windowManager.defaultDisplay.supportedModes.map { it.refreshRate }.distinct()
        if (refreshText.isNotEmpty() && (refresh == null || supported.none { kotlin.math.abs(it - refresh) < 0.6f })) {
            log("Tần số quét không được hỗ trợ. Các mức máy báo cáo: " + supported.joinToString { String.format(Locale.US, "%.0f", it) } + " Hz"); return
        }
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
            if (refresh != null && !prefs.getBoolean("refresh_saved", false)) {
                val peak = raw("settings get system peak_refresh_rate").out.trim()
                val min = raw("settings get system min_refresh_rate").out.trim()
                prefs.edit().putString("refresh_peak", peak).putString("refresh_min", min).putBoolean("refresh_saved", true).apply()
            }
            val out = mutableListOf<String>()
            out += shell("settings put system pointer_speed $pointer")
            out += shell("settings put global window_animation_scale $anim")
            out += shell("settings put global transition_animation_scale $anim")
            out += shell("settings put global animator_duration_scale $anim")
            if (dpi != null) out += shell("wm density $dpi")
            if (refresh != null) {
                val hz = String.format(Locale.US, "%.2f", refresh)
                out += shell("settings put system peak_refresh_rate $hz")
                out += shell("settings put system min_refresh_rate $hz")
            }
            out += applySystemProfile(selectedProfile)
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
            if (prefs.getBoolean("refresh_saved", false)) {
                val peak = prefs.getString("refresh_peak", "null") ?: "null"
                val min = prefs.getString("refresh_min", "null") ?: "null"
                out += restoreSettingValue("system", "peak_refresh_rate", peak)
                out += restoreSettingValue("system", "min_refresh_rate", min)
                prefs.edit().remove("refresh_saved").remove("refresh_peak").remove("refresh_min").apply()
            }
            out += restoreSystemProfile()
            runOnUiThread { setBusy(false); log("Đã khôi phục cấu hình gốc:\n" + out.joinToString("\n")) }
        }
    }


    // Reversible Android settings subset inspired by publicly documented features.
    // VOID ADB source is closed and is not copied or redistributed here.
    private data class SettingSpec(val namespace: String, val key: String)

    private val profileSettings = listOf(
        SettingSpec("global", "heads_up_notifications_enabled"),
        SettingSpec("global", "qs_media_resumption"),
        SettingSpec("secure", "show_rotation_suggestions")
    )

    private fun applySystemProfile(profile: String): List<String> {
        val targets = when (profile) {
            "gaming" -> mapOf(
                "heads_up_notifications_enabled" to ("global" to "0"),
                "qs_media_resumption" to ("global" to "0"),
                "show_rotation_suggestions" to ("secure" to "0")
            )
            else -> emptyMap()
        }
        val output = mutableListOf<String>()
        if (profile != "gaming") output += restoreSystemProfile()
        for ((key, target) in targets) {
            val namespace = target.first
            val value = target.second
            val backupKey = "backup_${namespace}_${key}"
            if (!profilePrefs.getBoolean("saved_${backupKey}", false)) {
                val current = raw("settings get ${namespace} ${key}").out.trim()
                profilePrefs.edit()
                    .putBoolean("has_${backupKey}", current.isNotEmpty() && current != "null")
                    .putString(backupKey, current)
                    .putBoolean("saved_${backupKey}", true)
                    .apply()
            }
            output += shell("settings put ${namespace} ${key} ${value}")
        }
        if (profile == "balanced" || profile == "battery") {
            output += "[${profile}] Không áp dụng cờ hệ thống bổ sung; giữ nguyên tùy chọn cá nhân."
        }
        return output
    }

    private fun restoreSystemProfile(): List<String> {
        val output = mutableListOf<String>()
        for (spec in profileSettings) {
            val backupKey = "backup_${spec.namespace}_${spec.key}"
            if (!profilePrefs.getBoolean("saved_${backupKey}", false)) continue
            val hadValue = profilePrefs.getBoolean("has_${backupKey}", false)
            val original = profilePrefs.getString(backupKey, "") ?: ""
            output += if (hadValue && Regex("[A-Za-z0-9._-]+").matches(original)) {
                shell("settings put ${spec.namespace} ${spec.key} ${original}")
            } else {
                shell("settings delete ${spec.namespace} ${spec.key}")
            }
        }
        profilePrefs.edit().clear().apply()
        return output
    }

    private fun restoreSettingValue(namespace: String, key: String, value: String): String {
        return if (value.isNotBlank() && value != "null" && value.matches(Regex("[0-9.]+"))) shell("settings put $namespace $key $value")
        else shell("settings delete $namespace $key")
    }

    private fun runDiagnostics() {
        if (!ready()) return
        setBusy(true)
        worker.execute {
            val commands = linkedMapOf(
                "DEVICE / ANDROID" to "getprop ro.product.manufacturer; getprop ro.product.model; getprop ro.build.version.release; getprop ro.build.version.sdk",
                "CPU SNAPSHOT" to "dumpsys cpuinfo | head -n 12",
                "MEMORY SNAPSHOT" to "dumpsys meminfo | head -n 18",
                "THERMAL STATUS" to "dumpsys thermalservice | head -n 30",
                "BATTERY STATUS" to "dumpsys battery | grep -E 'level:|temperature:|status:|health:|voltage:'",
                "DISPLAY MODE" to "dumpsys display | grep -E 'mRefreshRate|refreshRate|DisplayMode' | head -n 16",
                "CURRENT TUNING" to "settings get system pointer_speed; settings get global window_animation_scale; settings get global transition_animation_scale; settings get global animator_duration_scale; settings get system peak_refresh_rate; wm density"
            )
            val report = StringBuilder("TRIDUNG TOUCHBOOST 4.2 - SYSTEM AUDIT\\n")
            for ((title, command) in commands) {
                val result = raw(command)
                report.append("\\n=== ").append(title).append(" ===\\n")
                report.append(result.out.ifBlank { result.err.ifBlank { "Không có dữ liệu / thiết bị chặn lệnh." } })
                report.append('\n')
            }
            runOnUiThread {
                setBusy(false)
                log(report.toString())
                refreshInfo()
            }
        }
    }


    private fun toggleHud() {
        hudRunning = !hudRunning
        if (hudRunning) {
            b.btnHudToggle.text = "Dừng theo dõi trực tiếp"
            updateHud()
            hudHandler.postDelayed(hudTick, 2000L)
        } else {
            hudHandler.removeCallbacks(hudTick)
            b.btnHudToggle.text = "Bắt đầu theo dõi trực tiếp"
            b.tvHud.text = "Đã dừng theo dõi."
        }
    }

    private fun updateHud() {
        try {
            val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            val hz = windowManager.defaultDisplay.refreshRate
            b.tvHud.text = "RAM trống: ${mi.availMem / 1048576} MB / ${mi.totalMem / 1048576} MB\n" +
                "Pin: ${if (level >= 0) "$level%" else "N/A"} · Nhiệt độ pin: ${if (temp >= 0) String.format(Locale.US, "%.1f°C", temp / 10f) else "N/A"}\n" +
                "Màn hình: ${String.format(Locale.US, "%.0f", hz)} Hz\nCập nhật mỗi 2 giây · Không phải FPS game."
        } catch (e: Exception) { b.tvHud.text = "Không đọc được HUD: ${e.message}" }
    }

    private fun refreshGameLibrary() {
        try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val rows = packageManager.queryIntentActivities(intent, 0)
                .distinctBy { it.activityInfo.packageName }
                .sortedBy { it.loadLabel(packageManager).toString().lowercase(Locale.getDefault()) }
                .map { info ->
                    val app = packageManager.getApplicationInfo(info.activityInfo.packageName, 0)
                    val kind = if (Build.VERSION.SDK_INT >= 26 && app.category == android.content.pm.ApplicationInfo.CATEGORY_GAME) "GAME" else "APP"
                    "${info.loadLabel(packageManager)} [$kind]\n${info.activityInfo.packageName}"
                }
            b.tvGameLibrary.text = if (rows.isEmpty()) "Không tìm thấy ứng dụng launcher." else rows.joinToString("\n\n")
        } catch (e: Exception) { b.tvGameLibrary.text = "Lỗi đọc thư viện: ${e.message}" }
    }

    private fun launchSelectedApp() {
        val pkg = b.etLaunchPackage.text.toString().trim()
        if (pkg.isEmpty()) { log("Nhập package name để khởi chạy."); return }
        try {
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch == null) { b.tvLaunchResult.text = "Không tìm thấy app: $pkg"; return }
            val start = android.os.SystemClock.elapsedRealtimeNanos()
            startActivity(launch)
            val elapsed = (android.os.SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0
            b.tvLaunchResult.text = String.format(Locale.US, "Đã gửi yêu cầu mở %s\nThời gian gọi startActivity: %.2f ms\nKhông phải thời gian tải app hoàn tất.", pkg, elapsed)
        } catch (e: Exception) { b.tvLaunchResult.text = "Không mở được: ${e.message}" }
    }

    private fun buildAdbCommand() {
        val command = when (b.spAdbCommand.selectedItem?.toString()) {
            "Thông tin Android" -> "getprop ro.build.version.release; getprop ro.build.version.sdk"
            "Thông tin màn hình" -> "dumpsys display | grep -E 'mRefreshRate|refreshRate|DisplayMode' | head -n 12"
            "Trạng thái cảm ứng" -> "dumpsys input | head -n 50"
            "Trạng thái nhiệt" -> "dumpsys thermalservice | head -n 30"
            else -> "getprop ro.product.model"
        }
        b.tvAdbCommand.text = command
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("ADB command", command))
        Toast.makeText(this, "Đã tạo và sao chép lệnh chỉ đọc", Toast.LENGTH_SHORT).show()
    }

    private fun runReadOnlyAdbCommand() {
        if (!ready()) return
        val command = b.tvAdbCommand.text.toString().trim()
        val allowed = setOf("getprop ro.product.model", "getprop ro.build.version.release; getprop ro.build.version.sdk",
            "dumpsys display | grep -E 'mRefreshRate|refreshRate|DisplayMode' | head -n 12",
            "dumpsys input | head -n 50", "dumpsys thermalservice | head -n 30")
        if (command !in allowed) { b.tvAdbResult.text = "Chỉ chạy được lệnh chẩn đoán có sẵn."; return }
        setBusy(true)
        worker.execute {
            val r = raw(command)
            runOnUiThread { setBusy(false); b.tvAdbResult.text = if (r.code == 0) r.out.ifBlank { "(Không có dữ liệu)" } else r.err.ifBlank { "Lệnh không được hỗ trợ." } }
        }
    }

    private fun scanPluginPacks() {
        val dir = File(getExternalFilesDir(null), "plugins").apply { mkdirs() }
        val packs = dir.listFiles { file -> file.isFile && file.extension.equals("tdp", true) } ?: emptyArray()
        val rows = packs.map { file ->
            try {
                val json = JSONObject(file.readText())
                "${json.optString("name", file.name)} · ${json.optString("version", "unknown")}\n${json.optString("description", "Không có mô tả")}"
            } catch (_: Exception) { "${file.name} · Manifest không hợp lệ" }
        }
        b.tvPluginList.text = if (rows.isEmpty()) "Chưa có gói .tdp. Trung tâm chỉ đọc metadata, không thực thi mã." else rows.joinToString("\n\n")
    }

    private fun createPluginTemplate() {
        try {
            val dir = File(getExternalFilesDir(null), "plugins").apply { mkdirs() }
            val file = File(dir, "sample_plugin.tdp")
            if (!file.exists()) file.writeText(JSONObject().put("name", "TriDung Sample Pack").put("version", "1.0")
                .put("description", "Metadata mẫu; không thực thi mã.").put("author", "TriDung").toString(2))
            scanPluginPacks()
            log("Đã tạo manifest plugin mẫu: ${file.absolutePath}")
        } catch (e: Exception) { log("Lỗi tạo plugin: ${e.message}") }
    }


    private fun saveGameProfile() {
        val pkg = b.etLaunchPackage.text.toString().trim()
        if (!Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+").matches(pkg)) {
            log("Package name không hợp lệ. Hãy nhập package name của game trước.")
            return
        }
        gameProfilePrefs.edit().putString("profile_" + pkg, selectedProfile).apply()
        log("Đã lưu hồ sơ " + selectedProfile.uppercase(Locale.US) + " cho " + pkg + ". Hồ sơ lưu trong app; chưa tự động áp dụng khi game mở.")
    }

    private fun loadGameProfile() {
        val pkg = b.etLaunchPackage.text.toString().trim()
        if (!Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+").matches(pkg)) {
            log("Package name không hợp lệ.")
            return
        }
        val saved = gameProfilePrefs.getString("profile_" + pkg, null)
        if (saved == null) {
            log("Chưa có hồ sơ riêng cho " + pkg + ".")
            return
        }
        selectedProfile = saved
        log("Đã nạp hồ sơ " + saved.uppercase(Locale.US) + " cho " + pkg + ". Nhấn Áp dụng thiết lập nếu muốn áp dụng.")
    }

    private fun generateHealthReport() {
        try {
            val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            val memory = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val fs = StatFs(filesDir.absolutePath)
            val freeStorage = fs.availableBytes
            val totalStorage = fs.totalBytes.coerceAtLeast(1L)
            val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            val ramPercent = (memory.availMem.toDouble() / memory.totalMem.coerceAtLeast(1L) * 100.0).coerceIn(0.0, 100.0)
            val storagePercent = (freeStorage.toDouble() / totalStorage * 100.0).coerceIn(0.0, 100.0)
            val power = getSystemService(POWER_SERVICE) as PowerManager
            val thermal = if (Build.VERSION.SDK_INT >= 29) power.currentThermalStatus else -1
            val thermalLabel = when (thermal) {
                PowerManager.THERMAL_STATUS_NONE -> "Bình thường"
                PowerManager.THERMAL_STATUS_LIGHT -> "Nhẹ"
                PowerManager.THERMAL_STATUS_MODERATE -> "Trung bình"
                PowerManager.THERMAL_STATUS_SEVERE -> "Cao"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Rất cao"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Khẩn cấp"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Nguy cơ tắt máy"
                else -> "Không hỗ trợ / không có dữ liệu"
            }
            val thermalScore = when (thermal) {
                PowerManager.THERMAL_STATUS_NONE -> 100
                PowerManager.THERMAL_STATUS_LIGHT -> 85
                PowerManager.THERMAL_STATUS_MODERATE -> 65
                PowerManager.THERMAL_STATUS_SEVERE -> 35
                PowerManager.THERMAL_STATUS_CRITICAL -> 15
                PowerManager.THERMAL_STATUS_EMERGENCY -> 5
                PowerManager.THERMAL_STATUS_SHUTDOWN -> 0
                else -> 75
            }
            val batteryScore = when {
                level < 0 -> 70
                level >= 50 -> 100
                level >= 20 -> 80
                level >= 10 -> 60
                else -> 40
            }
            val score = (ramPercent * 0.30 + storagePercent * 0.20 + batteryScore * 0.15 + thermalScore * 0.35).toInt().coerceIn(0, 100)
            val status = when {
                score >= 85 -> "Tốt"
                score >= 70 -> "Khá"
                score >= 50 -> "Cần theo dõi"
                else -> "Nên kiểm tra thiết bị"
            }
            val report = "TRIDUNG TOUCHBOOST 10.0 · DEVICE HEALTH REPORT\n" +
                "Thiết bị: " + Build.MANUFACTURER + " " + Build.MODEL + "\n" +
                "Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n" +
                "Điểm tình trạng tham khảo: " + score + "/100 · " + status + "\n" +
                "RAM khả dụng: " + (memory.availMem / 1048576) + " / " + (memory.totalMem / 1048576) + " MB (" + String.format(Locale.US, "%.1f", ramPercent) + "%)\n" +
                "Bộ nhớ trống: " + (freeStorage / 1073741824) + " / " + (totalStorage / 1073741824) + " GB (" + String.format(Locale.US, "%.1f", storagePercent) + "%)\n" +
                "Pin: " + (if (level >= 0) "$level%" else "N/A") + "\n" +
                "Nhiệt độ pin: " + (if (temp >= 0) String.format(Locale.US, "%.1f°C", temp / 10f) else "N/A") + "\n" +
                "Trạng thái nhiệt Android: " + thermalLabel + "\n\n" +
                "Lưu ý: Điểm này là chỉ số tham khảo từ RAM, dung lượng trống, pin và trạng thái nhiệt.\n" +
                "Không phải benchmark, không đo FPS game và không khẳng định tăng hiệu năng."
            val dir = File(getExternalFilesDir(null) ?: filesDir, "reports").apply { mkdirs() }
            val file = File(dir, "TriDung_Health_" + System.currentTimeMillis() + ".txt")
            file.writeText(report)
            b.tvHealthReport.text = report + "\n\nĐã lưu báo cáo: " + file.absolutePath
            log("Đã tạo báo cáo tình trạng thiết bị.")
        } catch (e: Exception) {
            b.tvHealthReport.text = "Không tạo được báo cáo: " + e.message
            log("Health Report lỗi: " + e.message)
        }
    }

    private fun recordTouchEvent(event: android.view.MotionEvent) {
        val now = event.eventTime
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            touchStartTime = now; touchEvents = 0; touchMoves = 0; touchMaxPointers = 1
            touchLastEventTime = now
            touchIntervals.clear(); touchStepSizes.clear()
            touchLastX = event.x; touchLastY = event.y
        }
        touchEvents++
        touchMaxPointers = maxOf(touchMaxPointers, event.pointerCount)
        if (event.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
            touchMoves++
            val interval = (now - touchLastEventTime).coerceAtLeast(0L)
            if (interval in 1L..100L) touchIntervals.add(interval)
            val dx = event.x - touchLastX
            val dy = event.y - touchLastY
            val step = kotlin.math.sqrt(dx * dx + dy * dy)
            if (step.isFinite()) touchStepSizes.add(step)
            touchLastX = event.x; touchLastY = event.y
        }
        touchLastEventTime = now
        val duration = if (touchStartTime > 0L) (now - touchStartTime).coerceAtLeast(0L) else 0L
        val action = when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> "DOWN"
            android.view.MotionEvent.ACTION_MOVE -> "MOVE"
            android.view.MotionEvent.ACTION_UP -> "UP"
            android.view.MotionEvent.ACTION_CANCEL -> "CANCEL"
            android.view.MotionEvent.ACTION_POINTER_DOWN -> "POINTER DOWN"
            android.view.MotionEvent.ACTION_POINTER_UP -> "POINTER UP"
            else -> "OTHER"
        }
        val avgInterval = if (touchIntervals.isNotEmpty()) touchIntervals.average() else 0.0
        val intervalSd = if (touchIntervals.size > 1) kotlin.math.sqrt(touchIntervals.map { (it - avgInterval) * (it - avgInterval) }.average()) else 0.0
        val avgStep = if (touchStepSizes.isNotEmpty()) touchStepSizes.average() else 0.0
        val stepSd = if (touchStepSizes.size > 1) kotlin.math.sqrt(touchStepSizes.map { (it - avgStep) * (it - avgStep) }.average()) else 0.0
        val assessment = when {
            touchIntervals.size < 8 || touchStepSizes.size < 8 -> "Chưa đủ mẫu · vuốt liên tục 3–5 giây"
            intervalSd > 5.0 -> "Nhịp event dao động trong bài test"
            else -> "Nhịp event tương đối đều trong bài test"
        }
        b.tvTouchResult.text =
            "Sự kiện: $action\nTổng event: $touchEvents · MOVE: $touchMoves · Số ngón tối đa: $touchMaxPointers" +
            "\nThời lượng: $duration ms · Tọa độ: ${event.x.toInt()}, ${event.y.toInt()}" +
            "\n\nTOUCH STABILITY CHECK" +
            "\nKhoảng event MOVE TB: ${String.format(Locale.US, "%.1f", avgInterval)} ms" +
            "\nĐộ dao động khoảng event (SD): ${String.format(Locale.US, "%.1f", intervalSd)} ms" +
            "\nBước di chuyển TB: ${String.format(Locale.US, "%.1f", avgStep)} px" +
            "\nĐộ dao động bước di chuyển (SD): ${String.format(Locale.US, "%.1f", stepSd)} px" +
            "\nĐánh giá: $assessment" +
            "\n\nChỉ là thống kê event/đường vuốt trong app; không đo độ trễ phần cứng hoặc khả năng bám đầu trong Free Fire."
    }

    private fun safeScale(s: String) = String.format(Locale.US, "%.1f", (s.toFloatOrNull() ?: 1f).coerceIn(0f, 10f))

    private fun generateModule() {
        val p = b.seekPointerSpeed.progress - 7
        val a = scale()
        val dText = b.etDpi.text.toString().trim()
        val d = if (dText.isEmpty()) null else dText.toIntOrNull()
        if (dText.isNotEmpty() && (d == null || d !in 240..640)) { log("DPI chỉ nhận 240–640."); return }
        val dpiCmd = if (d == null) "# Keep current density" else "wm density $d"
        val refreshText = b.etRefreshRate.text.toString().trim()
        val refresh = if (refreshText.isEmpty()) null else refreshText.toFloatOrNull()
        val supported = windowManager.defaultDisplay.supportedModes.map { it.refreshRate }
        if (refreshText.isNotEmpty() && (refresh == null || supported.none { kotlin.math.abs(it - refresh) < 0.6f })) {
            log("Tần số quét không được hỗ trợ."); return
        }
        val refreshCmd = if (refresh == null) "# Keep current refresh rate" else "settings put system peak_refresh_rate $refresh\\nsettings put system min_refresh_rate $refresh"
        val script = """#!/system/bin/sh
# TriDung TouchBoost 10.0 - reversible user-selected Android settings
BACKUP="/sdcard/TriDung_TouchBoost_10_0.backup"

save_backup() {
  [ -f "${'$'}BACKUP" ] && return 0
  {
    settings get system pointer_speed
    settings get global window_animation_scale
    settings get global transition_animation_scale
    settings get global animator_duration_scale
    settings get system peak_refresh_rate
    settings get system min_refresh_rate
    wm density | sed -n 's/.*Override density: //p'
  } > "${'$'}BACKUP"
  echo "Saved original settings to ${'$'}BACKUP"
}

restore_value() {
  NS="${'$'}1"; KEY="${'$'}2"; VALUE="${'$'}3"
  if [ "${'$'}VALUE" = "null" ] || [ -z "${'$'}VALUE" ]; then
    settings delete "${'$'}NS" "${'$'}KEY"
  else
    settings put "${'$'}NS" "${'$'}KEY" "${'$'}VALUE"
  fi
}

restore_settings() {
  if [ ! -f "${'$'}BACKUP" ]; then echo "Backup not found: ${'$'}BACKUP"; exit 1; fi
  IFS= read -r P < "${'$'}BACKUP"
  W=$(sed -n '2p' "${'$'}BACKUP")
  T=$(sed -n '3p' "${'$'}BACKUP")
  A=$(sed -n '4p' "${'$'}BACKUP")
  R1=$(sed -n '5p' "${'$'}BACKUP")
  R2=$(sed -n '6p' "${'$'}BACKUP")
  D=$(sed -n '7p' "${'$'}BACKUP")
  settings put system pointer_speed "${'$'}P"
  settings put global window_animation_scale "${'$'}W"
  settings put global transition_animation_scale "${'$'}T"
  settings put global animator_duration_scale "${'$'}A"
  restore_value system peak_refresh_rate "${'$'}R1"
  restore_value system min_refresh_rate "${'$'}R2"
  if [ -n "${'$'}D" ] && [ "${'$'}D" != "0" ]; then wm density "${'$'}D"; else wm density reset; fi
  echo "Original settings restored."
}

case "${'$'}1" in
  restore) restore_settings; exit $? ;;
  apply|"")
    save_backup
    settings put system pointer_speed $p
    settings put global window_animation_scale $a
    settings put global transition_animation_scale $a
    settings put global animator_duration_scale $a
    $dpiCmd
    $refreshCmd
    echo "TouchBoost 10.0 applied. Run with 'restore' to revert."
    ;;
  *) echo "Usage: sh TriDung_TouchBoost_v10_0.sh [apply|restore]"; exit 2 ;;
esac
""".trimIndent() + "\\n"
        try {
            val dir = File(getExternalFilesDir(null), "brevent_modules").apply { mkdirs() }
            val file = File(dir, "TriDung_TouchBoost_v10_0.sh")
            file.writeText(script)
            b.tvBreventPath.text = file.absolutePath
            log("Đã xuất script 10.0 có backup lần đầu và lệnh restore. Chạy mặc định để apply; thêm 'restore' để khôi phục.")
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
        hudRunning = false
        hudHandler.removeCallbacks(hudTick)
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        Shizuku.removeBinderReceivedListener(binderReceived)
        Shizuku.removeBinderDeadListener(binderDead)
        worker.shutdown()
        super.onDestroy()
    }
}
