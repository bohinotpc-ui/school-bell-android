package com.bankhoknoi.schoolbell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** ถึงเวลาออด: เล่นเสียง แล้วตั้งออดครั้งถัดไป */
class BellReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sound = intent.getStringExtra(Scheduler.EXTRA_SOUND)
        val now = System.currentTimeMillis()
        val at = intent.getLongExtra(Scheduler.EXTRA_AT, now)
        val late = now - at
        // ถ้าช้าเกิน 1 นาที (เช่น เครื่องเพิ่งเปิด) ไม่ต้องดังย้อนหลัง
        if (sound != null && late < 60_000) {
            try {
                BellService.play(context, sound, intent.getStringExtra(Scheduler.EXTRA_NAME) ?: "")
            } catch (e: Exception) {
                // บางเครื่องห้ามเริ่ม service จากเบื้องหลัง -> ข้ามไป แต่ยังตั้งครั้งถัดไป
            }
        }
        Scheduler.scheduleNext(context, if (late < 60_000) at else now)
    }
}

/** เปิดเครื่องใหม่ / อัปเดตแอป / เปลี่ยนเวลาเครื่อง -> ตั้งออดใหม่ */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Scheduler.scheduleNext(context)
    }
}
