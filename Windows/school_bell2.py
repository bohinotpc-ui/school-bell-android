# -*- coding: utf-8 -*-
"""
ระบบออดโรงเรียนอัตโนมัติ version 2.0
copyright©2026 โรงเรียนบ้านโคกน้อย

ความสามารถ
 - ตั้งเวลาละเอียดถึงวินาที (HH:MM:SS)
 - เลือกวันที่ให้ออดดังได้ทีละรายการ (จ. อ. พ. พฤ. ศ. ส. อา.)
 - มีตารางเวลาได้หลายชุด (เช่น วันปกติ / วันสอบ) สลับชุดที่ใช้งานได้
 - ปรับระดับเสียงได้ และแก้ไขรายการเวลาได้โดยไม่ต้องลบก่อน
 - แสดงเวลาที่ออดจะดังครั้งถัดไป

ความทนทาน (แก้จากเวอร์ชันเดิม)
 - เธรดตรวจเวลาไม่ตายเมื่อเกิด error, ไม่แตะหน้าจอจากเธรดเบื้องหลัง (ส่งงานผ่านคิว)
 - ข้ามไฟล์เสียงขนาด 0 ไบต์ และดัก error ตอนเล่นเสียงทุกจุด
 - หาไฟล์จากโฟลเดอร์ที่ .exe อยู่ ใช้กับ Startup / shortcut ได้
 - ไม่มีลำโพงตอนเปิดโปรแกรม -> ไม่ปิดตัว จะลองเปิดระบบเสียงใหม่อัตโนมัติ
 - schedule.json เสีย -> สำรองไฟล์เดิมไว้ ไม่เขียนทับ, บันทึกไฟล์แบบปลอดภัย
 - ตรวจทุกวินาที ถ้าลูปช้าจนข้ามวินาทีจะย้อนตรวจให้ จึงไม่พลาดเวลา
 - บันทึก error ลง bell_error.log
 - อ่าน schedule.json รูปแบบเดิม ({"08:00": "boo.mp3"}) แล้วแปลงให้อัตโนมัติ
"""

import customtkinter as ctk
from tkinter import messagebox
import time
import threading
import os
import sys
import json
import glob
import traceback
import queue
from datetime import datetime, timedelta

APP_VERSION = "2.0"

# ---------------------------------------------------------------------------
# โฟลเดอร์ของโปรแกรม: ใช้ตำแหน่งของ .exe (หรือไฟล์ .py) เสมอ
# ---------------------------------------------------------------------------
if getattr(sys, "frozen", False):
    BASE_DIR = os.path.dirname(os.path.abspath(sys.executable))
else:
    BASE_DIR = os.path.dirname(os.path.abspath(__file__))

SCHEDULE_FILE = os.path.join(BASE_DIR, "schedule.json")
LOG_FILE = os.path.join(BASE_DIR, "bell_error.log")
NO_SOUND = "ไม่พบไฟล์เสียง"
DEFAULT_PROFILE = "วันปกติ"

DAY_NAMES = ["จ.", "อ.", "พ.", "พฤ.", "ศ.", "ส.", "อา."]   # ตรงกับ tm_wday: 0=จันทร์ ... 6=อาทิตย์
WEEKDAYS = [0, 1, 2, 3, 4]
ALL_DAYS = [0, 1, 2, 3, 4, 5, 6]

data_lock = threading.Lock()
mixer_ready = False
bell_queue = queue.Queue()      # เธรดตรวจเวลาส่งงานมาให้เธรดหลักผ่านคิวนี้


def log_error(msg):
    """บันทึกข้อผิดพลาดลงไฟล์ (exe แบบไม่มี console จะมองไม่เห็น error เป็นอย่างอื่น)"""
    try:
        with open(LOG_FILE, "a", encoding="utf-8") as f:
            f.write(f"[{datetime.now():%Y-%m-%d %H:%M:%S}] {msg}\n")
    except Exception:
        pass


# ---------------------------------------------------------------------------
# ฟอนต์ภาษาไทย: เลือกฟอนต์แรกที่มีในเครื่อง (Helvetica บน Windows แสดงภาษาไทยเพี้ยน)
# ---------------------------------------------------------------------------
THAI_FONTS = ["Leelawadee UI", "Leelawadee", "Tahoma", "TH Sarabun New", "Noto Sans Thai"]
UI_FONT = "Tahoma"


def pick_thai_font():
    global UI_FONT
    try:
        from tkinter import font as tkfont
        installed = set(tkfont.families())
        for name in THAI_FONTS:
            if name in installed:
                UI_FONT = name
                if name.startswith("Leelawadee"):
                    global FONT_BOOST
                    FONT_BOOST = 1
                return
    except Exception as e:
        log_error(f"ตรวจฟอนต์ไม่ได้: {e}")


FONT_BOOST = 0     # Leelawadee แสดงภาษาไทยเล็กกว่าตัวเลข จึงขยายเพิ่มเล็กน้อย


def F(size, bold=False):
    if size <= 24:
        size += FONT_BOOST
    return (UI_FONT, size, "bold") if bold else (UI_FONT, size)


# ---------------------------------------------------------------------------
# ระบบเสียง
# ---------------------------------------------------------------------------
import pygame


def init_mixer():
    """เปิดระบบเสียง คืนค่า True ถ้าสำเร็จ"""
    global mixer_ready
    if mixer_ready:
        return True
    try:
        pygame.mixer.init()
        mixer_ready = True
    except Exception as e:
        mixer_ready = False
        log_error(f"เปิดระบบเสียงไม่สำเร็จ: {e}")
    return mixer_ready


def sound_path(sound_file):
    """แปลงชื่อไฟล์เป็น path เต็มในโฟลเดอร์โปรแกรม"""
    if os.path.isabs(sound_file):
        return sound_file
    return os.path.join(BASE_DIR, sound_file)


def sound_ok(sound_file):
    p = sound_path(sound_file)
    try:
        return os.path.isfile(p) and os.path.getsize(p) > 0
    except OSError:
        return False


def apply_volume():
    try:
        if mixer_ready:
            pygame.mixer.music.set_volume(app_data["volume"] / 100)
    except Exception as e:
        log_error(f"ตั้งระดับเสียงไม่ได้: {e}")


def play_bell(sound_file, show_error=True):
    """เล่นเสียง เรียกจากเธรดหลักเท่านั้น คืนค่า True ถ้าเล่นได้"""
    path = sound_path(sound_file)
    problem = None

    if not os.path.isfile(path):
        problem = f"ไม่พบไฟล์เสียง: {sound_file}"
    elif os.path.getsize(path) == 0:
        problem = f"ไฟล์เสียงเสีย (ขนาด 0 ไบต์): {sound_file}"
    elif not init_mixer():
        problem = "เปิดระบบเสียงไม่ได้ กรุณาตรวจสอบลำโพง/การ์ดเสียง"
    else:
        try:
            pygame.mixer.music.load(path)
            apply_volume()
            pygame.mixer.music.play()
            return True
        except Exception as e:
            problem = f"เล่นไฟล์เสียงไม่ได้: {sound_file}\n({e})"

    log_error(problem)
    if show_error:
        messagebox.showwarning("แจ้งเตือน", problem)
    return False


def stop_bell():
    try:
        if mixer_ready:
            pygame.mixer.music.stop()
    except Exception as e:
        log_error(f"หยุดเสียงไม่ได้: {e}")


# ---------------------------------------------------------------------------
# ข้อมูลตารางเวลา
#
# รูปแบบ schedule.json:
# {
#   "format": 2,
#   "active": "วันปกติ",
#   "volume": 80,
#   "profiles": {
#     "วันปกติ": [ {"time": "08:00:00", "sound": "boo.mp3", "days": [0,1,2,3,4]} ],
#     "วันสอบ":  [ ... ]
#   }
# }
# ---------------------------------------------------------------------------
def normalize_time(t):
    """คืนค่าเวลาแบบ HH:MM:SS หรือ None ถ้ารูปแบบไม่ถูกต้อง
    รับได้ทั้ง HH:MM:SS และ HH:MM (จะถือเป็นวินาทีที่ 00)"""
    text = str(t).strip().replace(".", ":")
    for fmt in ("%H:%M:%S", "%H:%M"):
        try:
            return datetime.strptime(text, fmt).strftime("%H:%M:%S")
        except ValueError:
            pass
    return None


def normalize_days(days):
    try:
        result = sorted({int(d) for d in days if 0 <= int(d) <= 6})
    except (TypeError, ValueError):
        return None
    return result or None


def days_text(days):
    days = sorted(days)
    if days == ALL_DAYS:
        return "ทุกวัน"
    if days == WEEKDAYS:
        return "จ.-ศ."
    if days == [5, 6]:
        return "ส.-อา."
    return " ".join(DAY_NAMES[d] for d in days)


def empty_data():
    return {"format": 2, "active": DEFAULT_PROFILE, "volume": 80, "profiles": {DEFAULT_PROFILE: []}}


load_warnings = []


def clean_entries(raw_list, profile_name):
    """ตรวจรายการในชุดตาราง ข้ามรายการที่ผิดรูปแบบ"""
    entries, skipped = [], []
    if not isinstance(raw_list, list):
        raw_list = []
    for item in raw_list:
        if not isinstance(item, dict):
            skipped.append(str(item))
            continue
        t = normalize_time(item.get("time", ""))
        snd = item.get("sound")
        days = normalize_days(item.get("days", ALL_DAYS))
        if t and isinstance(snd, str) and snd.strip() and days:
            entries.append({"time": t, "sound": snd.strip(), "days": days})
        else:
            skipped.append(str(item.get("time", item)))
    if skipped:
        load_warnings.append(f"ชุด '{profile_name}': ข้ามรายการที่รูปแบบไม่ถูกต้อง " + ", ".join(skipped))
    entries.sort(key=lambda e: e["time"])
    return entries


def load_data():
    if not os.path.exists(SCHEDULE_FILE):
        return empty_data()
    try:
        with open(SCHEDULE_FILE, "r", encoding="utf-8-sig") as f:
            raw = json.load(f)
        if not isinstance(raw, dict):
            raise ValueError("รูปแบบไฟล์ไม่ใช่ตารางเวลา")
    except Exception as e:
        backup = SCHEDULE_FILE + f".broken-{datetime.now():%Y%m%d-%H%M%S}"
        try:
            os.replace(SCHEDULE_FILE, backup)
        except Exception:
            backup = "(สำรองไม่สำเร็จ)"
        log_error(f"อ่าน schedule.json ไม่ได้: {e} -> สำรองไว้ที่ {backup}")
        load_warnings.append(f"ไฟล์ตารางเวลาเสีย อ่านไม่ได้\nได้สำรองไฟล์เดิมไว้ที่: {os.path.basename(backup)}")
        return empty_data()

    # ---- รูปแบบเดิม {"08:00": "boo.mp3"} -> แปลงเป็นชุด "วันปกติ" ดังทุกวัน (เหมือนเดิม)
    if "profiles" not in raw:
        old_list = [{"time": k, "sound": v, "days": ALL_DAYS} for k, v in raw.items()]
        data = empty_data()
        data["profiles"][DEFAULT_PROFILE] = clean_entries(old_list, DEFAULT_PROFILE)
        data["_migrated"] = True
        return data

    data = empty_data()
    try:
        data["volume"] = max(0, min(100, int(raw.get("volume", 80))))
    except (TypeError, ValueError):
        pass
    profiles = raw.get("profiles")
    if isinstance(profiles, dict) and profiles:
        data["profiles"] = {str(name).strip() or DEFAULT_PROFILE: clean_entries(lst, name)
                            for name, lst in profiles.items()}
    active = raw.get("active")
    data["active"] = active if active in data["profiles"] else next(iter(data["profiles"]))
    return data


def save_data():
    """บันทึกแบบปลอดภัย: เขียนไฟล์ชั่วคราวก่อน แล้วค่อยแทนที่ไฟล์จริง"""
    tmp = SCHEDULE_FILE + ".tmp"
    with data_lock:
        out = {
            "format": 2,
            "active": app_data["active"],
            "volume": app_data["volume"],
            "profiles": {name: sorted(lst, key=lambda e: e["time"])
                         for name, lst in app_data["profiles"].items()},
        }
    try:
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(out, f, ensure_ascii=False, indent=4)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, SCHEDULE_FILE)
        return True
    except Exception as e:
        log_error(f"บันทึก schedule.json ไม่ได้: {e}")
        messagebox.showerror("ข้อผิดพลาด", f"บันทึกตารางเวลาไม่ได้\n{e}")
        return False


app_data = load_data()


def active_entries():
    return app_data["profiles"][app_data["active"]]


def get_sound_files():
    files = []
    for pattern in ("*.mp3", "*.wav", "*.ogg"):
        for f in glob.glob(os.path.join(BASE_DIR, pattern)):
            try:
                if os.path.getsize(f) > 0:          # ข้ามไฟล์เสีย 0 ไบต์
                    files.append(os.path.basename(f))
            except OSError:
                pass
    files.sort(key=str.lower)
    return files if files else [NO_SOUND]


def find_next_bell():
    """หาออดครั้งถัดไปในชุดที่ใช้งาน คืนค่า (datetime, entry) หรือ None"""
    now = datetime.now().replace(microsecond=0)
    with data_lock:
        entries = list(active_entries())
    best = None
    for e in entries:
        h, m, s = map(int, e["time"].split(":"))
        for add in range(0, 8):
            day = now + timedelta(days=add)
            cand = day.replace(hour=h, minute=m, second=s)
            if cand > now and cand.weekday() in e["days"]:
                if best is None or cand < best[0]:
                    best = (cand, e)
                break
    return best


# ---------------------------------------------------------------------------
# เธรดตรวจเวลา (ห้ามแตะ widget ในเธรดนี้)
# ---------------------------------------------------------------------------
def check_time():
    """ตรวจทุกวินาที ถ้าลูปช้าไปจนข้ามวินาทีใด จะย้อนตรวจวินาทีที่ข้ามไปด้วย
    แต่ละวินาทีถูกตรวจเพียงครั้งเดียว จึงไม่ดังซ้ำ"""
    last_checked = int(time.time()) - 1
    while True:
        try:
            now = int(time.time())
            # นาฬิกาถูกปรับย้อน หรือเครื่องเพิ่งตื่นจาก Sleep นานเกิน 5 วินาที -> ไม่ย้อนเล่นของเก่า
            if now < last_checked or now - last_checked > 5:
                last_checked = now - 1
            for ts in range(last_checked + 1, now + 1):
                lt = time.localtime(ts)
                key = time.strftime("%H:%M:%S", lt)
                with data_lock:
                    hits = [e["sound"] for e in active_entries()
                            if e["time"] == key and lt.tm_wday in e["days"]]
                if hits:
                    bell_queue.put(hits[0])          # ให้เธรดหลักเป็นคนเล่นเสียง
            last_checked = now
            if not mixer_ready:
                init_mixer()                         # ลองเปิดระบบเสียงใหม่เรื่อย ๆ
        except Exception:
            log_error("check_time error:\n" + traceback.format_exc())
        time.sleep(1.02 - (time.time() % 1))        # หลับจนถึงต้นวินาทีถัดไป


def tick_clock():
    """ทำงานในเธรดหลัก: เล่นออดที่เธรดตรวจเวลาส่งมา และอัปเดตนาฬิกา/สถานะ"""
    try:
        while True:
            try:
                sound = bell_queue.get_nowait()
            except queue.Empty:
                break
            play_bell(sound, show_error=True)
    except Exception:
        log_error("play from queue error:\n" + traceback.format_exc())

    try:
        now = datetime.now()
        label_time.configure(text=now.strftime("%H:%M:%S"))
        label_date.configure(text=f"วัน{['จันทร์', 'อังคาร', 'พุธ', 'พฤหัสบดี', 'ศุกร์', 'เสาร์', 'อาทิตย์'][now.weekday()]}")
        if mixer_ready:
            label_status.configure(text="● ระบบเสียงพร้อม", text_color="#27AE60")
        else:
            label_status.configure(text="● ระบบเสียงไม่พร้อม (ตรวจสอบลำโพง)", text_color="#E74C3C")

        nxt = find_next_bell()
        if nxt:
            when, e = nxt
            if when.date() == now.date():
                day_label = "วันนี้"
            elif when.date() == (now + timedelta(days=1)).date():
                day_label = "พรุ่งนี้"
            else:
                day_label = "วัน" + ["จันทร์", "อังคาร", "พุธ", "พฤหัสบดี", "ศุกร์", "เสาร์", "อาทิตย์"][when.weekday()]
            label_next.configure(text=f"ออดครั้งถัดไป:  {day_label}  {when:%H:%M:%S}   ({e['sound']})")
        else:
            label_next.configure(text="ออดครั้งถัดไป:  ไม่มีรายการ")
    except Exception:
        log_error("tick_clock error:\n" + traceback.format_exc())
    root.after(200, tick_clock)


# ---------------------------------------------------------------------------
# ชุดตาราง
# ---------------------------------------------------------------------------
def refresh_profile_menu():
    names = list(app_data["profiles"].keys())
    profile_menu.configure(values=names)
    profile_menu.set(app_data["active"])


def switch_profile(name):
    if name not in app_data["profiles"]:
        return
    cancel_edit()
    with data_lock:
        app_data["active"] = name
    save_data()
    update_schedule_list()


class ThaiInputDialog(ctk.CTkToplevel):
    """หน้าต่างกรอกข้อความที่ใช้ฟอนต์ไทยและปุ่มภาษาไทย"""

    def __init__(self, title, prompt, initial=""):
        super().__init__(root)
        self.result = None
        self.title(title)
        self.resizable(False, False)
        self.transient(root)

        ctk.CTkLabel(self, text=prompt, font=F(14), wraplength=320,
                     justify="left").pack(padx=20, pady=(18, 8), anchor="w")
        self.entry = ctk.CTkEntry(self, width=320, height=34, font=F(15))
        self.entry.pack(padx=20, pady=(0, 14))
        self.entry.insert(0, initial)

        row = ctk.CTkFrame(self, fg_color="transparent")
        row.pack(padx=20, pady=(0, 16), fill="x")
        ctk.CTkButton(row, text="ยกเลิก", width=100, font=F(14),
                      fg_color="#7F8C8D", hover_color="#616A6B",
                      command=self._cancel).pack(side="right")
        ctk.CTkButton(row, text="ตกลง", width=100, font=F(14, True),
                      command=self._ok).pack(side="right", padx=(0, 8))

        self.bind("<Return>", lambda e: self._ok())
        self.bind("<Escape>", lambda e: self._cancel())
        self.protocol("WM_DELETE_WINDOW", self._cancel)

        # วางกลางหน้าต่างหลัก
        self.update_idletasks()
        x = root.winfo_rootx() + (root.winfo_width() - self.winfo_width()) // 2
        y = root.winfo_rooty() + (root.winfo_height() - self.winfo_height()) // 3
        self.geometry(f"+{max(x, 0)}+{max(y, 0)}")
        self.after(150, self._focus)

    def _focus(self):
        try:
            self.lift()
            self.grab_set()
            self.entry.focus_set()
            self.entry.select_range(0, "end")
        except Exception:
            pass

    def _ok(self):
        self.result = self.entry.get()
        self.destroy()

    def _cancel(self):
        self.result = None
        self.destroy()

    def get_input(self):
        self.wait_window()
        return self.result


def ask_profile_name(title, initial=""):
    dlg = ThaiInputDialog(title, "ชื่อชุดตาราง (เช่น วันปกติ, วันสอบ, ครึ่งวัน)", initial)
    name = dlg.get_input()
    if name is None:
        return None
    name = name.strip()
    if not name:
        messagebox.showwarning("แจ้งเตือน", "กรุณาตั้งชื่อชุดตาราง")
        return None
    if name in app_data["profiles"] and name != initial:
        messagebox.showwarning("แจ้งเตือน", f"มีชุดชื่อ '{name}' อยู่แล้ว")
        return None
    return name


def new_profile():
    name = ask_profile_name("สร้างชุดตารางใหม่")
    if not name:
        return
    copy = False
    if active_entries():
        copy = messagebox.askyesno("สร้างชุดตารางใหม่",
                                   f"คัดลอกเวลาจากชุด '{app_data['active']}' มาด้วยไหม?\n"
                                   "(เลือก No = เริ่มจากตารางว่าง)")
    with data_lock:
        app_data["profiles"][name] = [dict(e, days=list(e["days"])) for e in active_entries()] if copy else []
    refresh_profile_menu()
    switch_profile(name)
    refresh_profile_menu()


def rename_profile():
    old = app_data["active"]
    name = ask_profile_name("เปลี่ยนชื่อชุดตาราง", initial=old)
    if not name or name == old:
        return
    with data_lock:
        # คงลำดับชุดเดิมไว้
        app_data["profiles"] = {(name if k == old else k): v for k, v in app_data["profiles"].items()}
        app_data["active"] = name
    save_data()
    refresh_profile_menu()


def delete_profile():
    name = app_data["active"]
    if len(app_data["profiles"]) <= 1:
        messagebox.showwarning("แจ้งเตือน", "ต้องมีชุดตารางอย่างน้อย 1 ชุด")
        return
    if not messagebox.askyesno("ยืนยันการลบ", f"ลบชุดตาราง '{name}' และเวลาทั้งหมดในชุดนี้?"):
        return
    cancel_edit()
    with data_lock:
        del app_data["profiles"][name]
        app_data["active"] = next(iter(app_data["profiles"]))
    save_data()
    refresh_profile_menu()
    update_schedule_list()


# ---------------------------------------------------------------------------
# เพิ่ม / แก้ไข / ลบ รายการเวลา
# ---------------------------------------------------------------------------
editing_entry = None    # รายการที่กำลังแก้ไข (None = โหมดเพิ่มใหม่)


def selected_days():
    return [i for i, v in enumerate(day_vars) if v.get()]


def set_days(days):
    for i, v in enumerate(day_vars):
        v.set(i in days)


def quick_days(days):
    set_days(days)


def save_entry():
    global editing_entry
    new_time = normalize_time(entry_time.get())
    if not new_time:
        messagebox.showerror("ข้อผิดพลาด", "กรุณากรอกเวลาให้ถูกต้อง (HH:MM:SS) เช่น 08:30:00")
        return

    days = selected_days()
    if not days:
        messagebox.showwarning("แจ้งเตือน", "กรุณาเลือกวันที่ให้ออดดังอย่างน้อย 1 วัน")
        return

    sound = combo_sound.get()
    if not sound or sound == NO_SOUND:
        messagebox.showwarning("แจ้งเตือน", "กรุณาเลือกไฟล์เสียงด้วยครับ")
        return
    if not sound_ok(sound):
        messagebox.showwarning("แจ้งเตือน", f"ไฟล์เสียงใช้งานไม่ได้: {sound}")
        refresh_sounds()
        return

    # ห้ามมีเวลาเดียวกันในวันที่ซ้ำกัน (ยกเว้นรายการที่กำลังแก้ไขอยู่)
    for e in active_entries():
        if e is editing_entry:
            continue
        overlap = set(e["days"]) & set(days)
        if e["time"] == new_time and overlap:
            messagebox.showwarning(
                "แจ้งเตือน",
                f"มีเวลา {new_time} ในวัน {days_text(sorted(overlap))} อยู่แล้ว\n"
                "กดปุ่ม แก้ไข ที่รายการเดิมถ้าต้องการเปลี่ยน")
            return

    new_item = {"time": new_time, "sound": sound, "days": days}
    with data_lock:
        lst = active_entries()
        if editing_entry is not None and editing_entry in lst:
            lst[lst.index(editing_entry)] = new_item
        else:
            lst.append(new_item)
        lst.sort(key=lambda e: e["time"])

    if save_data():
        cancel_edit()
        update_schedule_list()


def start_edit(entry):
    global editing_entry
    editing_entry = entry
    entry_time.delete(0, "end")
    entry_time.insert(0, entry["time"])
    files = get_sound_files()
    if entry["sound"] not in files:
        files = [entry["sound"]] + [f for f in files if f != NO_SOUND]
    combo_sound.configure(values=files)
    combo_sound.set(entry["sound"])
    set_days(entry["days"])
    btn_add.configure(text="บันทึก", fg_color="#8E44AD", hover_color="#6C3483")
    btn_cancel.grid()
    label_mode.configure(text=f"กำลังแก้ไขเวลา {entry['time']}")
    update_schedule_list()


def cancel_edit():
    global editing_entry
    editing_entry = None
    entry_time.delete(0, "end")
    entry_time.insert(0, "08:00:00")
    set_days(WEEKDAYS)
    btn_add.configure(text="+ เพิ่มเวลา", fg_color=default_btn_color, hover_color=default_btn_hover)
    btn_cancel.grid_remove()
    label_mode.configure(text="")
    refresh_sounds()
    update_schedule_list()


def delete_entry(entry):
    if not messagebox.askyesno("ยืนยันการลบ",
                               f"ลบเวลา {entry['time']} ({days_text(entry['days'])}) ?"):
        return
    with data_lock:
        lst = active_entries()
        if entry in lst:
            lst.remove(entry)
    if editing_entry is entry:
        cancel_edit()
    save_data()
    update_schedule_list()


def refresh_sounds():
    files = get_sound_files()
    current = combo_sound.get()
    combo_sound.configure(values=files)
    combo_sound.set(current if current in files else files[0])


# ---------------------------------------------------------------------------
# ระดับเสียง
# ---------------------------------------------------------------------------
_volume_save_job = None


def on_volume(value):
    global _volume_save_job
    v = int(round(float(value)))
    app_data["volume"] = v
    label_volume.configure(text=f"ระดับเสียง {v}%")
    apply_volume()
    # หน่วงการบันทึกไว้จนเลิกเลื่อน จะได้ไม่เขียนไฟล์ถี่เกินไป
    if _volume_save_job:
        root.after_cancel(_volume_save_job)
    _volume_save_job = root.after(600, save_data)


# ---------------------------------------------------------------------------
# รายการตารางเวลา
# ---------------------------------------------------------------------------
def update_schedule_list():
    for widget in scrollable_frame.winfo_children():
        widget.destroy()

    with data_lock:
        items = list(active_entries())

    if not items:
        ctk.CTkLabel(scrollable_frame, text="ยังไม่มีเวลาในชุดนี้ — เพิ่มเวลาจากด้านบน",
                     font=F(14), text_color="gray").pack(pady=20)
        return

    for e in items:
        ok = sound_ok(e["sound"])
        editing = e is editing_entry
        item_frame = ctk.CTkFrame(scrollable_frame,
                                  fg_color=("#E8DAEF", "#4A235A") if editing else "transparent")
        item_frame.pack(fill="x", pady=2)

        info = ctk.CTkFrame(item_frame, fg_color="transparent")
        info.pack(side="left", padx=10, fill="x", expand=True)
        ctk.CTkLabel(info, text=f"{e['time']}     วัน: {days_text(e['days'])}",
                     font=F(15, True), anchor="w").pack(fill="x")
        ctk.CTkLabel(info, text=f"เสียง: {e['sound']}" + ("" if ok else "   (ไฟล์ใช้ไม่ได้)"),
                     font=F(13), anchor="w",
                     text_color=None if ok else "#E74C3C").pack(fill="x")

        ctk.CTkButton(item_frame, text="ลบ", width=50, font=F(13),
                      fg_color="#E74C3C", hover_color="#C0392B",
                      command=lambda x=e: delete_entry(x)).pack(side="right", padx=(3, 5))
        ctk.CTkButton(item_frame, text="แก้ไข", width=60, font=F(13),
                      fg_color="#8E44AD", hover_color="#6C3483",
                      command=lambda x=e: start_edit(x)).pack(side="right", padx=3)
        ctk.CTkButton(item_frame, text="ลองฟัง", width=70, font=F(13),
                      fg_color="#2ECC71", hover_color="#27AE60",
                      command=lambda s=e["sound"]: play_bell(s)).pack(side="right", padx=3)


def on_close():
    stop_bell()
    root.destroy()


# ---------------------------------------------------------------------------
# หน้าจอ
# ---------------------------------------------------------------------------
ctk.set_appearance_mode("System")
ctk.set_default_color_theme("blue")

root = ctk.CTk()
root.title(f"ระบบออดโรงเรียนอัตโนมัติ version {APP_VERSION}")
root.geometry("620x720")
root.minsize(620, 600)
root.protocol("WM_DELETE_WINDOW", on_close)
pick_thai_font()

# ---- ส่วนบน: นาฬิกา
frame_top = ctk.CTkFrame(root, fg_color="transparent")
frame_top.pack(pady=(12, 4))

ctk.CTkLabel(frame_top, text="ระบบนาฬิกาออดโรงเรียน", font=F(22, True)).pack()
label_time = ctk.CTkLabel(frame_top, text="00:00:00", font=F(50, True), text_color="#3498DB")
label_time.pack()
label_date = ctk.CTkLabel(frame_top, text="", font=F(14))
label_date.pack()
label_next = ctk.CTkLabel(frame_top, text="", font=F(14, True), text_color="#2874A6")
label_next.pack()
label_status = ctk.CTkLabel(frame_top, text="", font=F(12))
label_status.pack()

# ---- ชุดตาราง
frame_profile = ctk.CTkFrame(root)
frame_profile.pack(pady=(6, 4), padx=20, fill="x")

ctk.CTkLabel(frame_profile, text="ชุดตารางที่ใช้งาน:", font=F(14, True)).pack(side="left", padx=(10, 6), pady=8)
profile_menu = ctk.CTkOptionMenu(frame_profile, values=[DEFAULT_PROFILE], width=150, font=F(14),
                                 dropdown_font=F(14), command=switch_profile)
profile_menu.pack(side="left", padx=4)
ctk.CTkButton(frame_profile, text="ลบชุด", width=65, font=F(12),
              fg_color="#E74C3C", hover_color="#C0392B", command=delete_profile).pack(side="right", padx=(3, 10))
ctk.CTkButton(frame_profile, text="เปลี่ยนชื่อ", width=85, font=F(12),
              fg_color="#7F8C8D", hover_color="#616A6B", command=rename_profile).pack(side="right", padx=3)
ctk.CTkButton(frame_profile, text="+ ชุดใหม่", width=85, font=F(12),
              command=new_profile).pack(side="right", padx=3)

# ---- เพิ่ม/แก้ไขเวลา
frame_input = ctk.CTkFrame(root)
frame_input.pack(pady=4, padx=20, fill="x")
frame_input.grid_columnconfigure(3, weight=1)

ctk.CTkLabel(frame_input, text="เวลา (HH:MM:SS)", font=F(14)).grid(row=0, column=0, padx=10, pady=(8, 0), sticky="w")
ctk.CTkLabel(frame_input, text="ไฟล์เสียง", font=F(14)).grid(row=0, column=1, padx=10, pady=(8, 0), sticky="w")
label_mode = ctk.CTkLabel(frame_input, text="", font=F(13, True), text_color="#8E44AD")
label_mode.grid(row=0, column=2, columnspan=2, padx=10, pady=(8, 0), sticky="w")

entry_time = ctk.CTkEntry(frame_input, width=110, font=F(16), justify="center")
entry_time.insert(0, "08:00:00")
entry_time.grid(row=1, column=0, padx=10, pady=6)
entry_time.bind("<Return>", lambda e: save_entry())

combo_sound = ctk.CTkComboBox(frame_input, width=180, font=F(14), dropdown_font=F(14))
combo_sound.grid(row=1, column=1, padx=10, pady=6)

btn_add = ctk.CTkButton(frame_input, text="+ เพิ่มเวลา", font=F(14, True), width=110, command=save_entry)
btn_add.grid(row=1, column=2, padx=(10, 4), pady=6)
default_btn_color = btn_add.cget("fg_color")
default_btn_hover = btn_add.cget("hover_color")

btn_cancel = ctk.CTkButton(frame_input, text="ยกเลิก", font=F(13), width=70,
                           fg_color="#7F8C8D", hover_color="#616A6B", command=lambda: cancel_edit())
btn_cancel.grid(row=1, column=3, padx=4, pady=6, sticky="w")
btn_cancel.grid_remove()

# วันที่ให้ดัง
frame_days = ctk.CTkFrame(frame_input, fg_color="transparent")
frame_days.grid(row=2, column=0, columnspan=4, padx=6, pady=(2, 4), sticky="w")
ctk.CTkLabel(frame_days, text="วันที่ดัง:", font=F(14)).pack(side="left", padx=(4, 6))
day_vars = []
for i, name in enumerate(DAY_NAMES):
    v = ctk.BooleanVar(value=i in WEEKDAYS)
    day_vars.append(v)
    ctk.CTkCheckBox(frame_days, text=name, variable=v, width=46, font=F(13),
                    checkbox_width=18, checkbox_height=18).pack(side="left", padx=1)
ctk.CTkButton(frame_days, text="จ.-ศ.", width=48, height=24, font=F(12),
              fg_color="#5D6D7E", hover_color="#4D5656",
              command=lambda: quick_days(WEEKDAYS)).pack(side="left", padx=(8, 2))
ctk.CTkButton(frame_days, text="ทุกวัน", width=48, height=24, font=F(12),
              fg_color="#5D6D7E", hover_color="#4D5656",
              command=lambda: quick_days(ALL_DAYS)).pack(side="left", padx=2)

# ปุ่มอื่น ๆ และระดับเสียง
frame_tools = ctk.CTkFrame(frame_input, fg_color="transparent")
frame_tools.grid(row=3, column=0, columnspan=4, padx=6, pady=(2, 8), sticky="we")
ctk.CTkButton(frame_tools, text="รีเฟรชไฟล์", font=F(12), width=100,
              fg_color="#F39C12", hover_color="#D68910",
              command=lambda: (refresh_sounds(), update_schedule_list())).pack(side="left", padx=4)
ctk.CTkButton(frame_tools, text="หยุดเสียง", font=F(12, True), width=100,
              fg_color="#E74C3C", hover_color="#C0392B", command=stop_bell).pack(side="left", padx=4)
label_volume = ctk.CTkLabel(frame_tools, text="", font=F(13), width=110)
label_volume.pack(side="left", padx=(14, 4))
slider_volume = ctk.CTkSlider(frame_tools, from_=0, to=100, number_of_steps=20, width=150,
                              command=on_volume)
slider_volume.pack(side="left", padx=4)

# ---- footer
frame_footer = ctk.CTkFrame(root, fg_color="transparent")
frame_footer.pack(side="bottom", fill="x", pady=(0, 8))

ctk.CTkLabel(frame_footer, text=f"ระบบออดโรงเรียนอัตโนมัติ version {APP_VERSION} Free",
             font=F(12, True), text_color="gray").pack(side="left", padx=20)
ctk.CTkLabel(frame_footer, text="copyright©2026โรงเรียนบ้านโคกน้อย",
             font=F(12, True), text_color="gray").pack(side="right", padx=20)

# ---- รายการเวลา
ctk.CTkLabel(root, text="รายการตารางเวลา", font=F(16, True)).pack(anchor="w", padx=20, pady=(6, 0))
scrollable_frame = ctk.CTkScrollableFrame(root, width=560, height=180)
scrollable_frame.pack(pady=(4, 6), padx=20, fill="both", expand=True)

# ---- เริ่มทำงาน
refresh_profile_menu()
refresh_sounds()
slider_volume.set(app_data["volume"])
label_volume.configure(text=f"ระดับเสียง {app_data['volume']}%")
update_schedule_list()

init_mixer()            # ถ้าไม่สำเร็จ โปรแกรมไม่ปิด จะลองใหม่ในเธรดตรวจเวลา
apply_volume()

if app_data.pop("_migrated", False):
    save_data()          # แปลง schedule.json รูปแบบเดิมเป็นรูปแบบใหม่
    load_warnings.append("แปลงตารางเวลาเดิมเป็นชุด 'วันปกติ' แล้ว\n"
                         "เวลาเดิมทั้งหมดตั้งให้ดังทุกวัน (เหมือนเดิม) — กดปุ่ม แก้ไข เพื่อเลือกวันได้")

if load_warnings:
    root.after(300, lambda: messagebox.showinfo("แจ้งเตือน", "\n\n".join(load_warnings)))

tick_clock()
time_thread = threading.Thread(target=check_time, daemon=True)
time_thread.start()

root.mainloop()
