package com.personal.callrecorder

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class CallRecordingService : Service() {

    companion object {
        const val ACTION_START = "com.personal.callrecorder.START"
        const val ACTION_STOP = "com.personal.callrecorder.STOP"
        const val EXTRA_CALL_TYPE = "call_type"
        const val EXTRA_CALLER_LABEL = "caller_label"
        private const val CHANNEL_ID = "call_recording_channel"
        private const val NOTIF_ID = 1001
    }

    private var isRecording = false
    private var mediaRecorder: MediaRecorder? = null
    private var mediaProjection: MediaProjection? = null
    private var playbackRecord: AudioRecord? = null
    private var micRecord: AudioRecord? = null
    private var recordingThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!isRecording) {
                    val callType = intent.getStringExtra(EXTRA_CALL_TYPE) ?: "Call"
                    val caller = intent.getStringExtra(EXTRA_CALLER_LABEL) ?: "Unknown"
                    startForegroundNotification(callType, caller)
                    startRecording(callType, caller)
                }
            }
            ACTION_STOP -> {
                stopRecording()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification(callType: String, caller: String) {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "تسجيل المكالمات",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("جاري تسجيل مكالمة ($callType)")
            .setContentText(caller)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        val fgsType = if (MediaProjectionHolder.isReady()) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, fgsType)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun getOutputDirectory(): File {
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Recordings")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun sanitize(name: String): String {
        return name.replace(Regex("[^a-zA-Z0-9_\u0600-\u06FF-]"), "_").take(30)
    }

    @SuppressLint("MissingPermission")
    private fun startRecording(callType: String, caller: String) {
        isRecording = true
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val baseName = "${callType}_${sanitize(caller)}_$timestamp"

        val isVoip = callType != "Cellular"
        if (isVoip && MediaProjectionHolder.isReady()) {
            val outFile = File(getOutputDirectory(), "$baseName.wav")
            startVoipMixedRecording(outFile)
        } else {
            val outFile = File(getOutputDirectory(), "$baseName.m4a")
            startStandardMediaRecorder(outFile)
        }
    }

    private fun startStandardMediaRecorder(outFile: File) {
        try {
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(96000)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            mediaRecorder = recorder
        } catch (e: Exception) {
            e.printStackTrace()
            // Fallback to MIC if VOICE_COMMUNICATION is blocked by OEM
            try {
                val fallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    MediaRecorder(this)
                } else {
                    @Suppress("DEPRECATION")
                    MediaRecorder()
                }
                fallback.apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioSamplingRate(44100)
                    setAudioEncodingBitRate(96000)
                    setOutputFile(outFile.absolutePath)
                    prepare()
                    start()
                }
                mediaRecorder = fallback
            } catch (ex: Exception) {
                ex.printStackTrace()
                isRecording = false
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startVoipMixedRecording(outFile: File) {
        try {
            val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val data = MediaProjectionHolder.data ?: return startStandardMediaRecorder(
                File(outFile.parentFile, outFile.nameWithoutExtension + ".m4a")
            )
            mediaProjection = mpManager.getMediaProjection(MediaProjectionHolder.resultCode, data)

            val sampleRate = 16000
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val audioFormat = AudioFormat.ENCODING_PCM_16BIT
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
            val bufferSize = (minBuf * 2).coerceAtLeast(4096)

            val config = AudioPlaybackCaptureConfiguration.Builder(mediaProjection!!)
                .addMatchingUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(audioFormat)
                .setSampleRate(sampleRate)
                .setChannelMask(channelConfig)
                .build()

            playbackRecord = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setAudioPlaybackCaptureConfig(config)
                .build()

            micRecord = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                channelConfig,
                audioFormat,
                bufferSize
            )

            playbackRecord?.startRecording()
            micRecord?.startRecording()

            recordingThread = thread(start = true) {
                writeMixedWav(outFile, sampleRate, bufferSize)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            startStandardMediaRecorder(File(outFile.parentFile, outFile.nameWithoutExtension + ".m4a"))
        }
    }

    private fun writeMixedWav(outFile: File, sampleRate: Int, bufferSize: Int) {
        val pbBuf = ShortArray(bufferSize / 2)
        val micBuf = ShortArray(bufferSize / 2)
        val outBytes = ByteArray(bufferSize)

        FileOutputStream(outFile).use { fos ->
            // Write placeholder 44-byte WAV header
            fos.write(ByteArray(44))
            var totalBytes = 0L

            while (isRecording) {
                val pbRead = playbackRecord?.read(pbBuf, 0, pbBuf.size) ?: 0
                val micRead = micRecord?.read(micBuf, 0, micBuf.size) ?: 0
                val samples = maxOf(pbRead, micRead)
                if (samples <= 0) continue

                for (i in 0 until samples) {
                    val s1 = if (i < pbRead) pbBuf[i].toInt() else 0
                    val s2 = if (i < micRead) micBuf[i].toInt() else 0
                    val mixed = (s1 + s2).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    outBytes[i * 2] = (mixed and 0xFF).toByte()
                    outBytes[i * 2 + 1] = ((mixed shr 8) and 0xFF).toByte()
                }
                fos.write(outBytes, 0, samples * 2)
                totalBytes += samples * 2L
            }
            updateWavHeader(outFile, totalBytes, sampleRate)
        }
    }

    private fun updateWavHeader(file: File, totalAudioLen: Long, sampleRate: Int) {
        val totalDataLen = totalAudioLen + 36
        val byteRate = sampleRate * 2L
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.writeBytes("RIFF")
            raf.write(intToByteArray(totalDataLen.toInt()))
            raf.writeBytes("WAVEfmt ")
            raf.write(intToByteArray(16))
            raf.write(shortToByteArray(1))
            raf.write(shortToByteArray(1))
            raf.write(intToByteArray(sampleRate))
            raf.write(intToByteArray(byteRate.toInt()))
            raf.write(shortToByteArray(2))
            raf.write(shortToByteArray(16))
            raf.writeBytes("data")
            raf.write(intToByteArray(totalAudioLen.toInt()))
        }
    }

    private fun intToByteArray(v: Int): ByteArray = byteArrayOf(
        (v and 0xff).toByte(),
        ((v shr 8) and 0xff).toByte(),
        ((v shr 16) and 0xff).toByte(),
        ((v shr 24) and 0xff).toByte()
    )

    private fun shortToByteArray(v: Short): ByteArray = byteArrayOf(
        (v.toInt() and 0xff).toByte(),
        ((v.toInt() shr 8) and 0xff).toByte()
    )

    private fun stopRecording() {
        isRecording = false
        try {
            mediaRecorder?.apply {
                stop()
                release()
            }
        } catch (_: Exception) {}
        mediaRecorder = null

        try {
            playbackRecord?.stop()
            playbackRecord?.release()
        } catch (_: Exception) {}
        playbackRecord = null

        try {
            micRecord?.stop()
            micRecord?.release()
        } catch (_: Exception) {}
        micRecord = null

        try {
            mediaProjection?.stop()
        } catch (_: Exception) {}
        mediaProjection = null
    }

    override fun onDestroy() {
        stopRecording()
        super.onDestroy()
    }
}
