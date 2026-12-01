package com.bankhoknoi.schoolbell

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/** เล่นเสียงออดเป็น foreground service (ใช้ช่องเสียง "นาฬิกาปลุก" จึงดังแม้เปิดโหมดเงียบ) */
class BellService : Service() {

    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val safetyStop = Runnable { finish() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finish()
            return START_NOT_STICKY
        }
        val sound = intent?.getStringExtra(EXTRA) ?: run { finish(); return START_NOT_STICKY }
        val data = BellData.load(this)

        createChannel(this)
        val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty()
        val notification = buildNotification(
            if (title.isBlank()) data.soundName(sound) else "$title — ${data.soundName(sound)}"
        )
        ServiceCompat.startForeground(
            this, NOTIF_ID, notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        )

        releasePlayer()
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            val raw = builtinRes(sound)
            if (raw != null) {
                resources.openRawResourceFd(raw).use { afd ->
                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            } else {
                mp.setDataSource(this, Uri.parse(sound))
            }
            val v = data.volume / 100f
            mp.setVolume(v, v)
            mp.setOnCompletionListener { finish() }
            mp.setOnErrorListener { _, _, _ -> finish(); true }
            mp.prepare()
            mp.start()
            player = mp
            handler.removeCallbacks(safetyStop)
            handler.postDelayed(safetyStop, 10 * 60 * 1000L)   // กันเสียงค้าง: หยุดเองไม่เกิน 10 นาที
        } catch (e: Exception) {
            showError(this, "เล่นไฟล์เสียงไม่ได้: ${data.soundName(sound)}")
            finish()
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(name: String): Notification {
        val stopPi = PendingIntent.getService(
            this, 2, Intent(this, BellService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bell)
            .setContentTitle("ออดกำลังดัง")
            .setContentText(name)
            .setContentIntent(openPi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .addAction(0, "หยุดเสียง", stopPi)
            .setOngoing(true)
            .build()
    }

    private fun releasePlayer() {
        player?.let {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        player = null
    }

    private fun finish() {
        handler.removeCallbacks(safetyStop)
        releasePlayer()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(safetyStop)
        releasePlayer()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "bell"
        const val ACTION_PLAY = "play"
        const val ACTION_STOP = "stop"
        const val EXTRA = "sound"
        const val EXTRA_TITLE = "title"
        const val NOTIF_ID = 1
        const val ERROR_ID = 2

        fun builtinRes(ref: String): Int? = when (ref) {
            BellData.BUILTIN_BELL -> R.raw.school_bell
            BellData.BUILTIN_CHIME -> R.raw.chime
            else -> null
        }

        fun play(ctx: Context, sound: String, title: String = "") {
            val i = Intent(ctx, BellService::class.java).setAction(ACTION_PLAY)
                .putExtra(EXTRA, sound).putExtra(EXTRA_TITLE, title)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun stop(ctx: Context) {
            try {
                ctx.startService(Intent(ctx, BellService::class.java).setAction(ACTION_STOP))
            } catch (_: Exception) {}
        }

        fun createChannel(ctx: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                if (nm.getNotificationChannel(CHANNEL) == null) {
                    val ch = NotificationChannel(CHANNEL, "เสียงออด", NotificationManager.IMPORTANCE_HIGH)
                    ch.description = "แจ้งเตือนขณะออดกำลังดัง"
                    ch.setSound(null, null)   // เสียงมาจากตัวแอปเอง ไม่ใช่เสียงแจ้งเตือน
                    nm.createNotificationChannel(ch)
                }
            }
        }

        fun showError(ctx: Context, text: String) {
            createChannel(ctx)
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_bell)
                .setContentTitle("ระบบออด: เกิดปัญหา")
                .setContentText(text)
                .setAutoCancel(true)
                .build()
            try {
                ctx.getSystemService(NotificationManager::class.java).notify(ERROR_ID, n)
            } catch (_: SecurityException) {}
        }
    }
}
