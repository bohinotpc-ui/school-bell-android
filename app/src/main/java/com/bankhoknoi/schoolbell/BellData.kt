package com.bankhoknoi.schoolbell

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/** วันใช้เลข 0=จันทร์ ... 6=อาทิตย์ (เหมือนโปรแกรมบน Windows) */
data class BellEntry(var time: String, var sound: String, var days: MutableList<Int>)

data class SoundItem(val ref: String, val name: String)

class BellData(
    var active: String,
    var volume: Int,
    val profiles: LinkedHashMap<String, MutableList<BellEntry>>,
    val sounds: MutableList<SoundItem>,
) {
    fun entries(): MutableList<BellEntry> = profiles.getOrPut(active) { mutableListOf() }

    fun allSounds(): List<SoundItem> = BUILTINS + sounds

    fun soundName(ref: String): String =
        allSounds().firstOrNull { it.ref == ref }?.name ?: "ไฟล์เสียงที่ถูกลบไปแล้ว"

    fun sortEntries() {
        for (list in profiles.values) list.sortBy { it.time }
    }

    /** ออดครั้งถัดไปที่ "หลัง" afterMillis ในชุดที่ใช้งาน */
    fun nextBell(afterMillis: Long): Pair<Long, BellEntry>? {
        var best: Pair<Long, BellEntry>? = null
        val cal = Calendar.getInstance()
        for (e in entries()) {
            val p = e.time.split(":").map { it.toIntOrNull() ?: 0 }
            if (p.size != 3) continue
            for (add in 0..7) {
                cal.timeInMillis = afterMillis
                cal.add(Calendar.DAY_OF_YEAR, add)
                cal.set(Calendar.HOUR_OF_DAY, p[0])
                cal.set(Calendar.MINUTE, p[1])
                cal.set(Calendar.SECOND, p[2])
                cal.set(Calendar.MILLISECOND, 0)
                val t = cal.timeInMillis
                if (t > afterMillis && dayIndex(cal) in e.days) {
                    if (best == null || t < best.first) best = t to e
                    break
                }
            }
        }
        return best
    }

    fun save(ctx: Context) {
        sortEntries()
        val root = JSONObject()
        root.put("format", 2)
        root.put("active", active)
        root.put("volume", volume)
        val pr = JSONObject()
        for ((name, list) in profiles) {
            val arr = JSONArray()
            for (e in list) {
                arr.put(JSONObject().apply {
                    put("time", e.time)
                    put("sound", e.sound)
                    put("days", JSONArray(e.days.sorted()))
                })
            }
            pr.put(name, arr)
        }
        root.put("profiles", pr)
        val snd = JSONArray()
        for (s in sounds) snd.put(JSONObject().put("ref", s.ref).put("name", s.name))
        root.put("sounds", snd)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, root.toString()).commit()
    }

    companion object {
        private const val PREFS = "school_bell"
        private const val KEY = "data"
        const val DEFAULT_PROFILE = "วันปกติ"
        const val BUILTIN_BELL = "builtin:school_bell"
        const val BUILTIN_CHIME = "builtin:chime"
        val BUILTINS = listOf(
            SoundItem(BUILTIN_BELL, "ออดโรงเรียน (เสียงในแอป)"),
            SoundItem(BUILTIN_CHIME, "ระฆังดิ่งด่อง (เสียงในแอป)"),
        )
        val DAY_NAMES = listOf("จ.", "อ.", "พ.", "พฤ.", "ศ.", "ส.", "อา.")
        val DAY_FULL = listOf("จันทร์", "อังคาร", "พุธ", "พฤหัสบดี", "ศุกร์", "เสาร์", "อาทิตย์")
        val WEEKDAYS = listOf(0, 1, 2, 3, 4)
        val ALL_DAYS = listOf(0, 1, 2, 3, 4, 5, 6)

        fun dayIndex(cal: Calendar): Int = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7

        fun formatTime(h: Int, m: Int, s: Int): String =
            String.format(Locale.US, "%02d:%02d:%02d", h, m, s)

        fun daysText(days: List<Int>): String {
            val d = days.sorted()
            return when (d) {
                ALL_DAYS -> "ทุกวัน"
                WEEKDAYS -> "จ.-ศ."
                listOf(5, 6) -> "ส.-อา."
                else -> d.joinToString(" ") { DAY_NAMES[it] }
            }
        }

        fun load(ctx: Context): BellData {
            val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            val empty = BellData(
                DEFAULT_PROFILE, 100,
                linkedMapOf(DEFAULT_PROFILE to mutableListOf()), mutableListOf()
            )
            if (raw == null) return empty
            return try {
                val root = JSONObject(raw)
                val profiles = LinkedHashMap<String, MutableList<BellEntry>>()
                val pr = root.getJSONObject("profiles")
                for (name in pr.keys()) {
                    val arr = pr.getJSONArray(name)
                    val list = mutableListOf<BellEntry>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val da = o.getJSONArray("days")
                        val days = MutableList(da.length()) { da.getInt(it) }
                        list.add(BellEntry(o.getString("time"), o.getString("sound"), days))
                    }
                    profiles[name] = list
                }
                if (profiles.isEmpty()) profiles[DEFAULT_PROFILE] = mutableListOf()
                val sounds = mutableListOf<SoundItem>()
                root.optJSONArray("sounds")?.let { sa ->
                    for (i in 0 until sa.length()) {
                        val o = sa.getJSONObject(i)
                        sounds.add(SoundItem(o.getString("ref"), o.getString("name")))
                    }
                }
                var active = root.optString("active", DEFAULT_PROFILE)
                if (active !in profiles) active = profiles.keys.first()
                BellData(active, root.optInt("volume", 100).coerceIn(0, 100), profiles, sounds)
            } catch (e: Exception) {
                empty
            }
        }
    }
}
