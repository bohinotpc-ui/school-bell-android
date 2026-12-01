package com.bankhoknoi.schoolbell

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var data: BellData
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var tvClock: TextView
    private lateinit var tvDate: TextView
    private lateinit var tvNext: TextView
    private lateinit var boxWarn: View
    private lateinit var tvWarn: TextView
    private lateinit var btnFix: MaterialButton
    private lateinit var spProfile: Spinner
    private lateinit var tvVolume: TextView
    private lateinit var seekVolume: SeekBar
    private lateinit var listBox: LinearLayout

    private var ignoreSpinner = false
    private val clockFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        checkWarnings()
    }

    private val pickSound = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addSoundFile(uri)
    }

    private val exportDoc = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) writeExport(uri)
    }

    private val importDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readImport(uri)
    }

    private val ticker = object : Runnable {
        override fun run() {
            updateClock()
            handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        title = "ระบบออดโรงเรียนอัตโนมัติ version 2.0"

        tvClock = findViewById(R.id.tvClock)
        tvDate = findViewById(R.id.tvDate)
        tvNext = findViewById(R.id.tvNext)
        boxWarn = findViewById(R.id.boxWarn)
        tvWarn = findViewById(R.id.tvWarn)
        btnFix = findViewById(R.id.btnFix)
        spProfile = findViewById(R.id.spProfile)
        tvVolume = findViewById(R.id.tvVolume)
        seekVolume = findViewById(R.id.seekVolume)
        listBox = findViewById(R.id.listBox)

        BellService.createChannel(this)
        data = BellData.load(this)

        findViewById<MaterialButton>(R.id.btnAdd).setOnClickListener { showEntryDialog(null) }
        findViewById<MaterialButton>(R.id.btnStop).setOnClickListener { BellService.stop(this) }
        findViewById<MaterialButton>(R.id.btnSounds).setOnClickListener { showSoundsDialog() }
        findViewById<MaterialButton>(R.id.btnExport).setOnClickListener {
            exportDoc.launch("ตารางออด-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json")
        }
        findViewById<MaterialButton>(R.id.btnImport).setOnClickListener {
            importDoc.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
        }
        findViewById<MaterialButton>(R.id.btnNewProfile).setOnClickListener { newProfile() }
        findViewById<MaterialButton>(R.id.btnRenameProfile).setOnClickListener { renameProfile() }
        findViewById<MaterialButton>(R.id.btnDeleteProfile).setOnClickListener { deleteProfile() }

        spProfile.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (ignoreSpinner) return
                val name = data.profiles.keys.elementAt(pos)
                if (name != data.active) {
                    data.active = name
                    commit()
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        seekVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, value: Int, fromUser: Boolean) {
                tvVolume.text = "ระดับเสียง $value%"
                if (fromUser) data.volume = value
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) { data.save(this@MainActivity) }
        })

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        data = BellData.load(this)
        refreshAll()
        Scheduler.scheduleNext(this)
        checkWarnings()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    /** บันทึก + ตั้งออดครั้งถัดไปใหม่ + วาดหน้าจอใหม่ */
    private fun commit() {
        data.save(this)
        Scheduler.scheduleNext(this)
        refreshAll()
    }

    // ------------------------------------------------------------------ หน้าจอ
    private fun refreshAll() {
        ignoreSpinner = true
        val names = data.profiles.keys.toList()
        spProfile.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        spProfile.setSelection(names.indexOf(data.active).coerceAtLeast(0), false)
        spProfile.post { ignoreSpinner = false }

        seekVolume.progress = data.volume
        tvVolume.text = "ระดับเสียง ${data.volume}%"
        rebuildList()
        updateClock()
    }

    private fun updateClock() {
        val now = System.currentTimeMillis()
        tvClock.text = clockFmt.format(Date(now))
        val cal = Calendar.getInstance()
        tvDate.text = "วัน" + BellData.DAY_FULL[BellData.dayIndex(cal)]

        val next = data.nextBell(now)
        tvNext.text = if (next == null) {
            "ออดครั้งถัดไป: ไม่มีรายการ"
        } else {
            val c = Calendar.getInstance().apply { timeInMillis = next.first }
            val today = Calendar.getInstance()
            val tomorrow = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
            val dayLabel = when {
                sameDay(c, today) -> "วันนี้"
                sameDay(c, tomorrow) -> "พรุ่งนี้"
                else -> "วัน" + BellData.DAY_FULL[BellData.dayIndex(c)]
            }
            "ออดครั้งถัดไป: $dayLabel ${next.second.title()}"
        }
    }

    private fun sameDay(a: Calendar, b: Calendar) =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rebuildList() {
        listBox.removeAllViews()
        val items = data.entries()
        if (items.isEmpty()) {
            listBox.addView(TextView(this).apply {
                text = "ยังไม่มีเวลาในชุดนี้ — กด \"+ เพิ่มเวลา\""
                setTextColor(Color.GRAY)
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(0, dp(24), 0, dp(24))
            })
            return
        }
        for (e in items) {
            val ok = data.allSounds().any { it.ref == e.sound }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(6))
                setBackgroundColor(Color.parseColor("#F1F5FB"))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            card.addView(TextView(this).apply {
                text = "${e.title()}     วัน: ${BellData.daysText(e.days)}"
                textSize = 18f
                setTypeface(typeface, Typeface.BOLD)
            })
            card.addView(TextView(this).apply {
                text = "เสียง: " + data.soundName(e.sound) +
                    if (ok) "  (ยาว ${SoundInfo.text(this@MainActivity, e.sound)})" else "  (ใช้ไม่ได้)"
                textSize = 14f
                setTextColor(if (ok) Color.DKGRAY else Color.RED)
            })
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            row.addView(smallButton("ลองฟัง", "#43A047") { BellService.play(this, e.sound, e.title()) })
            row.addView(smallButton("แก้ไข", "#8E24AA") { showEntryDialog(e) })
            row.addView(smallButton("ลบ", "#E53935") { deleteEntry(e) })
            card.addView(row)
            listBox.addView(card)
        }
    }

    private fun smallButton(label: String, color: String, onClick: () -> Unit) =
        MaterialButton(this).apply {
            text = label
            textSize = 14f
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor(color))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
            setOnClickListener { onClick() }
        }

    // ------------------------------------------------------------------ เพิ่ม/แก้ไขเวลา
    private fun showEntryDialog(editing: BellEntry?) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }

        // ชื่อรายการ
        box.addView(label("ชื่อ (ไม่บังคับ)"))
        val etName = EditText(this).apply {
            hint = "เช่น เข้าแถว, คาบ 1, พักกลางวัน"
            isSingleLine = true
            setText(editing?.name ?: "")
        }
        box.addView(etName)

        // เวลา HH : MM : SS
        val init = (editing?.time ?: "08:00:00").split(":").map { it.toInt() }
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun picker(max: Int, value: Int) = NumberPicker(this).apply {
            minValue = 0
            maxValue = max
            this.value = value
            setFormatter { String.format(Locale.US, "%02d", it) }
            wrapSelectorWheel = true
        }
        fun colon() = TextView(this).apply {
            text = ":"
            textSize = 26f
            setPadding(dp(6), 0, dp(6), 0)
        }
        val npH = picker(23, init[0])
        val npM = picker(59, init[1])
        val npS = picker(59, init[2])
        timeRow.addView(npH); timeRow.addView(colon()); timeRow.addView(npM); timeRow.addView(colon()); timeRow.addView(npS)
        box.addView(label("เวลา (ชั่วโมง : นาที : วินาที)"))
        box.addView(timeRow)

        // วัน
        box.addView(label("วันที่ให้ออดดัง"))
        val chips = ChipGroup(this)
        val dayChips = BellData.DAY_NAMES.mapIndexed { i, n ->
            Chip(this).apply {
                text = n
                isCheckable = true
                isChecked = i in (editing?.days ?: BellData.WEEKDAYS)
            }
        }
        dayChips.forEach { chips.addView(it) }
        box.addView(chips)
        val quick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun setDays(d: List<Int>) = dayChips.forEachIndexed { i, c -> c.isChecked = i in d }
        quick.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "จ.-ศ."; setOnClickListener { setDays(BellData.WEEKDAYS) }
        })
        quick.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "ทุกวัน"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener { setDays(BellData.ALL_DAYS) }
        })
        box.addView(quick)

        // เสียง
        box.addView(label("เสียงออด"))
        val sounds = data.allSounds()
        val spSound = Spinner(this)
        spSound.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            sounds.map { "${it.name}  (${SoundInfo.text(this, it.ref)})" })
        val idx = sounds.indexOfFirst { it.ref == editing?.sound }
        if (idx >= 0) spSound.setSelection(idx)
        box.addView(spSound)
        box.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "ลองฟังเสียงนี้"
            setOnClickListener { BellService.play(this@MainActivity, sounds[spSound.selectedItemPosition].ref) }
        })

        val scroll = android.widget.ScrollView(this).apply { addView(box) }
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (editing == null) "เพิ่มเวลาออด" else "แก้ไขเวลาออด")
            .setView(scroll)
            .setPositiveButton("บันทึก", null)
            .setNegativeButton("ยกเลิก", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val time = BellData.formatTime(npH.value, npM.value, npS.value)
                val days = dayChips.indices.filter { dayChips[it].isChecked }.toMutableList()
                val sound = sounds[spSound.selectedItemPosition].ref
                val name = etName.text.toString().trim().take(60)
                if (days.isEmpty()) {
                    toast("กรุณาเลือกวันที่ให้ออดดังอย่างน้อย 1 วัน"); return@setOnClickListener
                }
                val clash = data.entries().firstOrNull {
                    it !== editing && it.time == time && it.days.any { d -> d in days }
                }
                if (clash != null) {
                    val overlap = clash.days.filter { it in days }
                    toast("มีเวลา $time ในวัน ${BellData.daysText(overlap)} อยู่แล้ว")
                    return@setOnClickListener
                }
                if (editing != null) {
                    editing.time = time; editing.days = days; editing.sound = sound; editing.name = name
                } else {
                    data.entries().add(BellEntry(time, sound, days, name))
                }
                commit()
                dlg.dismiss()
            }
        }
        dlg.show()
    }

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(12), 0, dp(4))
    }

    private fun deleteEntry(e: BellEntry) {
        AlertDialog.Builder(this)
            .setTitle("ยืนยันการลบ")
            .setMessage("ลบเวลา ${e.title()} (${BellData.daysText(e.days)}) ?")
            .setPositiveButton("ลบ") { _, _ -> data.entries().remove(e); commit() }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    // ------------------------------------------------------------------ ชุดตาราง
    private fun askName(title: String, initial: String, onOk: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial)
            setSelection(initial.length)
            hint = "เช่น วันปกติ, วันสอบ, ครึ่งวัน"
            isSingleLine = true
        }
        val wrap = LinearLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("ตกลง") { _, _ ->
                val name = input.text.toString().trim()
                when {
                    name.isEmpty() -> toast("กรุณาตั้งชื่อชุดตาราง")
                    name != initial && name in data.profiles -> toast("มีชุดชื่อ '$name' อยู่แล้ว")
                    else -> onOk(name)
                }
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    private fun newProfile() {
        askName("สร้างชุดตารางใหม่", "") { name ->
            val create = { copy: Boolean ->
                data.profiles[name] = if (copy)
                    data.entries().map { it.copy(days = it.days.toMutableList()) }.toMutableList()
                else mutableListOf()
                data.active = name
                commit()
            }
            if (data.entries().isEmpty()) create(false)
            else AlertDialog.Builder(this)
                .setTitle("สร้างชุดตารางใหม่")
                .setMessage("คัดลอกเวลาจากชุด '${data.active}' มาด้วยไหม?")
                .setPositiveButton("คัดลอก") { _, _ -> create(true) }
                .setNegativeButton("เริ่มจากตารางว่าง") { _, _ -> create(false) }
                .show()
        }
    }

    private fun renameProfile() {
        val old = data.active
        askName("เปลี่ยนชื่อชุดตาราง", old) { name ->
            if (name == old) return@askName
            val rebuilt = LinkedHashMap<String, MutableList<BellEntry>>()
            for ((k, v) in data.profiles) rebuilt[if (k == old) name else k] = v
            data.profiles.clear()
            data.profiles.putAll(rebuilt)
            data.active = name
            commit()
        }
    }

    private fun deleteProfile() {
        if (data.profiles.size <= 1) {
            toast("ต้องมีชุดตารางอย่างน้อย 1 ชุด"); return
        }
        AlertDialog.Builder(this)
            .setTitle("ยืนยันการลบ")
            .setMessage("ลบชุดตาราง '${data.active}' และเวลาทั้งหมดในชุดนี้?")
            .setPositiveButton("ลบ") { _, _ ->
                data.profiles.remove(data.active)
                data.active = data.profiles.keys.first()
                commit()
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    // ------------------------------------------------------------------ ไฟล์เสียง
    private fun showSoundsDialog() {
        val names = data.sounds.map { it.name }
        val msg = if (names.isEmpty()) "ยังไม่ได้เพิ่มไฟล์เสียงจากเครื่อง\n(ใช้เสียงที่มีในแอปได้เลย)" else null
        val b = AlertDialog.Builder(this)
            .setTitle("ไฟล์เสียงจากเครื่อง")
            .setPositiveButton("+ เพิ่มไฟล์เสียง") { _, _ -> pickSound.launch(arrayOf("audio/*")) }
            .setNegativeButton("ปิด", null)
        if (msg != null) b.setMessage(msg)
        else b.setItems(names.map { "$it   (แตะเพื่อลบ)" }.toTypedArray()) { _, which -> removeSound(data.sounds[which]) }
        b.show()
    }

    private fun addSoundFile(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {}
        var name = "ไฟล์เสียง"
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0) ?: name
        }
        if (data.sounds.none { it.ref == uri.toString() }) {
            data.sounds.add(SoundItem(uri.toString(), name))
            data.save(this)
        }
        toast("เพิ่มเสียง $name แล้ว")
        refreshAll()
    }

    private fun removeSound(s: SoundItem) {
        val used = data.profiles.values.flatten().count { it.sound == s.ref }
        AlertDialog.Builder(this)
            .setTitle("ลบไฟล์เสียงออกจากรายการ")
            .setMessage("ลบ '${s.name}' ?" + if (used > 0) "\n\nมี $used รายการที่ใช้เสียงนี้อยู่ จะเปลี่ยนเป็นเสียงออดในแอปแทน" else "")
            .setPositiveButton("ลบ") { _, _ ->
                data.sounds.remove(s)
                data.profiles.values.flatten().filter { it.sound == s.ref }.forEach { it.sound = BellData.BUILTIN_BELL }
                try {
                    contentResolver.releasePersistableUriPermission(Uri.parse(s.ref), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
                commit()
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    // ------------------------------------------------------------------ ส่งออก / นำเข้า
    private fun writeExport(uri: Uri) {
        try {
            contentResolver.openOutputStream(uri, "wt")?.use { it.write(data.toPortableJson().toByteArray(Charsets.UTF_8)) }
                ?: throw IllegalStateException("เปิดไฟล์ไม่ได้")
        } catch (e: Exception) {
            toast("ส่งออกไม่สำเร็จ: ${e.message}"); return
        }
        val n = data.profiles.values.sumOf { it.size }
        val files = data.profiles.values.flatten().map { data.portableSound(it.sound) }.toSortedSet()
        AlertDialog.Builder(this)
            .setTitle("ส่งออกแล้ว")
            .setMessage(
                "บันทึกตาราง ${data.profiles.size} ชุด $n รายการแล้ว\n\n" +
                    "นำไฟล์นี้ไปกด \"นำเข้าตาราง\" ในเครื่องอื่นหรือในโปรแกรม Windows ได้\n\n" +
                    "ไฟล์เสียงที่ใช้ (ถ้าเป็นเพลงของตัวเอง ต้องคัดลอกไปด้วย):\n" + files.joinToString(", ")
            )
            .setPositiveButton("ตกลง", null)
            .show()
    }

    private fun readImport(uri: Uri) {
        val result = try {
            val text = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: throw IllegalStateException("เปิดไฟล์ไม่ได้")
            data.parsePortable(text.removePrefix("\uFEFF"))
        } catch (e: Exception) {
            AlertDialog.Builder(this).setTitle("นำเข้าไม่สำเร็จ")
                .setMessage("อ่านไฟล์ไม่ได้ หรือไม่ใช่ไฟล์ตารางออด").setPositiveButton("ตกลง", null).show()
            return
        }
        val n = result.profiles.values.sumOf { it.size }
        if (n == 0) { toast("ไฟล์นี้ไม่มีรายการเวลา"); return }

        fun finish(replace: Boolean) {
            if (replace) {
                data.profiles.clear()
                data.profiles.putAll(result.profiles)
                data.active = result.active ?: data.profiles.keys.first()
            } else {
                for ((name, list) in result.profiles) {
                    var nm = name
                    var i = 2
                    while (nm in data.profiles) nm = "$name (${i++})"
                    data.profiles[nm] = list
                }
            }
            commit()
            val msg = StringBuilder("นำเข้า $n รายการแล้ว")
            if (result.missingSounds.isNotEmpty()) msg.append(
                "\n\nไม่พบไฟล์เสียงเหล่านี้ในแอป จึงใช้ \"ออดโรงเรียน\" แทน:\n" +
                    result.missingSounds.joinToString("\n") +
                    "\n\nเพิ่มไฟล์ได้ที่ \"จัดการไฟล์เสียง\" แล้วกด แก้ไข ที่รายการนั้น"
            )
            if (result.skipped > 0) msg.append("\n\nข้ามรายการที่รูปแบบไม่ถูกต้อง ${result.skipped} รายการ")
            AlertDialog.Builder(this).setTitle("นำเข้าตาราง").setMessage(msg).setPositiveButton("ตกลง", null).show()
        }

        AlertDialog.Builder(this)
            .setTitle("นำเข้าตาราง")
            .setMessage("พบ ${result.profiles.size} ชุด $n รายการ: ${result.profiles.keys.joinToString(", ")}")
            .setPositiveButton("แทนที่ทั้งหมด") { _, _ -> finish(true) }
            .setNeutralButton("เพิ่มเป็นชุดใหม่") { _, _ -> finish(false) }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    // ------------------------------------------------------------------ คำเตือนสิทธิ์
    @SuppressLint("BatteryLife")
    private fun checkWarnings() {
        val pm = getSystemService(PowerManager::class.java)
        when {
            !Scheduler.canExact(this) -> showWarn(
                "แอปยังไม่ได้รับสิทธิ์ \"ตั้งนาฬิกาปลุก\" ออดอาจดังไม่ตรงเวลา"
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                    startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            }
            !NotificationManagerCompat.from(this).areNotificationsEnabled() -> showWarn(
                "การแจ้งเตือนถูกปิดอยู่ จะไม่เห็นปุ่ม \"หยุดเสียง\" ตอนออดดัง"
            ) {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
            pm != null && !pm.isIgnoringBatteryOptimizations(packageName) -> showWarn(
                "แนะนำ: ปิดการประหยัดแบตเตอรี่ของแอปนี้ เพื่อไม่ให้ระบบปิดแอปจนออดไม่ดัง"
            ) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
            else -> boxWarn.visibility = View.GONE
        }
    }

    private fun showWarn(text: String, fix: () -> Unit) {
        tvWarn.text = text
        btnFix.setOnClickListener {
            try { fix() } catch (_: Exception) { toast("เปิดหน้าตั้งค่าไม่ได้ กรุณาตั้งค่าในเมนูของเครื่อง") }
        }
        boxWarn.visibility = View.VISIBLE
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}
