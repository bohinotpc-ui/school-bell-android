package com.bankhoknoi.schoolbell

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * ตั้งปลุกเฉพาะ "ออดครั้งถัดไป" ด้วย AlarmManager.setAlarmClock
 * ซึ่งเป็นระบบนาฬิกาปลุกของ Android: ดังตรงเวลาแม้ปิดจอ/ปิดแอป/อยู่ในโหมดประหยัดพลังงาน
 * พอออดดังแล้ว BellReceiver จะเรียกตั้งครั้งถัดไปต่อเอง
 */
object Scheduler {
    const val EXTRA_SOUND = "sound"
    const val EXTRA_AT = "at"
    const val EXTRA_NAME = "name"

    fun scheduleNext(ctx: Context, afterMillis: Long = System.currentTimeMillis()) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val data = BellData.load(ctx)
        val next = data.nextBell(afterMillis)

        val intent = Intent(ctx, BellReceiver::class.java)
        if (next == null) {
            val old = PendingIntent.getBroadcast(
                ctx, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (old != null) {
                am.cancel(old)
                old.cancel()
            }
            return
        }

        intent.putExtra(EXTRA_SOUND, next.second.sound)
        intent.putExtra(EXTRA_NAME, next.second.title())
        intent.putExtra(EXTRA_AT, next.first)
        val pi = PendingIntent.getBroadcast(
            ctx, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val show = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(next.first, show), pi)
        } catch (e: SecurityException) {
            // Android 12 ที่ผู้ใช้ปิดสิทธิ์ "ตั้งปลุกที่แน่นอน" -> ใช้แบบไม่แน่นอนแทน (อาจช้าไปบ้าง)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.first, pi)
        }
    }

    fun canExact(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return false
        return am.canScheduleExactAlarms()
    }
}
