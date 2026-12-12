package com.personal.callrecorder

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import com.personal.callrecorder.databinding.ActivityMainBinding
import rikka.shizuku.Shizuku
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: RecordingsAdapter
    private var mediaPlayer: MediaPlayer? = null

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            val msg = if (grantResult == PackageManager.PERMISSION_GRANTED) {
                "تم تفعيل صلاحية Shizuku بنجاح"
            } else {
                "تم رفض صلاحية Shizuku"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            refreshStatus()
        }

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshStatus()
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            MediaProjectionHolder.resultCode = result.resultCode
            MediaProjectionHolder.data = result.data
            Toast.makeText(this, "تم تفعيل التقاط صوت مكالمات النت (VoIP)", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "لم يتم تفعيل التقاط الصوت الداخلي", Toast.LENGTH_SHORT).show()
        }
        refreshStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)

        val prefs = getSharedPreferences("recorder_prefs", Context.MODE_PRIVATE)
        binding.switchAutoRecord.isChecked = prefs.getBoolean("auto_record", true)
        binding.switchAutoRecord.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("auto_record", isChecked).apply()
        }

        binding.btnPermissions.setOnClickListener { requestCorePermissions() }
        binding.btnVoipListener.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        binding.btnShizuku.setOnClickListener { requestShizuku() }
        binding.btnVoipAudio.setOnClickListener { requestMediaProjection() }
        binding.btnBattery.setOnClickListener { requestBatteryOptimizationExemption() }

        adapter = RecordingsAdapter(
            items = emptyList(),
            onPlay = { playRecording(it) },
            onShare = { shareRecording(it) },
            onDelete = { deleteRecording(it) }
        )
        binding.rvRecordings.layoutManager = LinearLayoutManager(this)
        binding.rvRecordings.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        loadRecordings()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        mediaPlayer?.release()
        super.onDestroy()
    }

    private fun requestCorePermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionsLauncher.launch(perms.toTypedArray())
    }

    private fun requestShizuku() {
        try {
            if (!Shizuku.pingBinder()) {
                Toast.makeText(this, "افتح تطبيق Shizuku وشغّل الخدمة أولاً", Toast.LENGTH_LONG).show()
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Shizuku مفعّل بالفعل", Toast.LENGTH_SHORT).show()
            } else {
                Shizuku.requestPermission(101)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "تأكد من تثبيت تطبيق Shizuku أولاً", Toast.LENGTH_LONG).show()
        }
    }

    private fun requestMediaProjection() {
        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mpManager.createScreenCaptureIntent())
    }

    private fun requestBatteryOptimizationExemption() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        startActivity(intent)
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        val cn = ComponentName(this, VoipNotificationService::class.java).flattenToString()
        return flat.contains(cn)
    }

    private fun refreshStatus() {
        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val phoneOk = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        val voipListenerOk = isNotificationListenerEnabled()
        val voipAudioOk = MediaProjectionHolder.isReady()
        val shizukuOk = try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) { false }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)

        fun icon(ok: Boolean) = if (ok) "✅" else "❌"

        binding.tvStatusSummary.text = buildString {
            appendLine("${icon(micOk && phoneOk)} الصلاحيات الأساسية (الميكروفون والهاتف)")
            appendLine("${icon(voipListenerOk)} مراقبة مكالمات النت (واتساب / بوتيم / إيمو)")
            appendLine("${icon(voipAudioOk)} التقاط صوت VoIP الداخلي للجلسة الحالية")
            appendLine("${icon(shizukuOk)} Shizuku (للمكالمات العادية عالية النقاء)")
            append("${icon(batteryOk)} استثناء البطارية في الخلفية")
        }
    }

    private fun loadRecordings() {
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Recordings")
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

        val items = files.map { file ->
            val kb = (file.length() / 1024).coerceAtLeast(1)
            RecordingItem(
                file = file,
                displayName = file.nameWithoutExtension,
                dateFormatted = sdf.format(Date(file.lastModified())),
                sizeFormatted = "$kb KB"
            )
        }
        adapter.updateData(items)
        binding.tvEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun playRecording(item: RecordingItem) {
        try {
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setDataSource(item.file.absolutePath)
                prepare()
                start()
            }
            Toast.makeText(this, "جاري التشغيل: ${item.displayName}", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "تعذر تشغيل الملف", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareRecording(item: RecordingItem) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", item.file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "مشاركة التسجيل"))
    }

    private fun deleteRecording(item: RecordingItem) {
        if (item.file.delete()) {
            loadRecordings()
            Toast.makeText(this, "تم حذف التسجيل", Toast.LENGTH_SHORT).show()
        }
    }
}
