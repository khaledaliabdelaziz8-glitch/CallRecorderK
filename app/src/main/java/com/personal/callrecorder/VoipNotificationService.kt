package com.personal.callrecorder

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat

class VoipNotificationService : NotificationListenerService() {

    private val voipPackages = mapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp_Business",
        "com.facebook.orca" to "Messenger",
        "im.thebot.messenger" to "Botim",
        "com.imo.android.imoim" to "IMO",
        "org.telegram.messenger" to "Telegram",
        "com.viber.voip" to "Viber"
    )

    private val handler = Handler(Looper.getMainLooper())
    private var activeVoipApp: String? = null
    private var isMonitoring = false

    private val audioModeChecker = object : Runnable {
        override fun run() {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION && activeVoipApp != null) {
                stopVoipRecording()
            } else if (activeVoipApp != null) {
                handler.postDelayed(this, 2000)
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val appLabel = voipPackages[sbn.packageName] ?: return
        val prefs = getSharedPreferences("recorder_prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("auto_record", true)) return

        val notification = sbn.notification
        val isOngoingCall = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            notification.category == Notification.CATEGORY_CALL

        if (!isOngoingCall) return

        val extras = notification.extras
        val caller = extras.getString(Notification.EXTRA_TITLE) ?: appLabel

        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (audioManager.mode == AudioManager.MODE_IN_COMMUNICATION && activeVoipApp == null) {
            activeVoipApp = appLabel
            startVoipRecording(appLabel, caller)
        } else if (activeVoipApp == null) {
            // Poll briefly in case AudioManager mode switches right after notification appears
            handler.postDelayed({
                if (audioManager.mode == AudioManager.MODE_IN_COMMUNICATION && activeVoipApp == null) {
                    activeVoipApp = appLabel
                    startVoipRecording(appLabel, caller)
                }
            }, 1200)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val appLabel = voipPackages[sbn.packageName] ?: return
        if (activeVoipApp == appLabel) {
            stopVoipRecording()
        }
    }

    private fun startVoipRecording(appLabel: String, caller: String) {
        val intent = Intent(this, CallRecordingService::class.java).apply {
            action = CallRecordingService.ACTION_START
            putExtra(CallRecordingService.EXTRA_CALL_TYPE, appLabel)
            putExtra(CallRecordingService.EXTRA_CALLER_LABEL, caller)
        }
        ContextCompat.startForegroundService(this, intent)
        if (!isMonitoring) {
            isMonitoring = true
            handler.postDelayed(audioModeChecker, 2000)
        }
    }

    private fun stopVoipRecording() {
        activeVoipApp = null
        isMonitoring = false
        handler.removeCallbacks(audioModeChecker)
        val intent = Intent(this, CallRecordingService::class.java).apply {
            action = CallRecordingService.ACTION_STOP
        }
        startService(intent)
    }
}
