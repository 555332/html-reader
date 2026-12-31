"""Run on a disposable emulator containing the old and new APKs built by this job."""
import hashlib
import json
from pathlib import Path
import sqlite3
import subprocess
import time

PKG = "com.local.htmlreader"
COMPONENT = PKG + "/.MainActivity"


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=60)


def snapshot(tag, version):
    for _ in range(35):
        time.sleep(1)
        listing = adb("shell", "run-as", PKG, "ls", "databases").decode()
        if "library.db" not in listing:
            continue
        contents = adb("exec-out", "run-as", PKG, "cat", "databases/library.db")
        path = Path(tag + ".db")
        path.write_bytes(contents)
        db = sqlite3.connect(path)
        try:
            if db.execute("pragma user_version").fetchone()[0] != version:
                continue
            row = db.execute("select id,metadata,progress from docs").fetchone()
            if not row or not json.loads(row[1]).get("lastOpenedAt"):
                continue
        finally:
            db.close()
        meta = json.loads(row[1])
        assert meta["fileName"] == "scroll.html"
        data = adb("exec-out", "run-as", PKG, "cat", "files/library/" + meta["sandboxRelPath"])
        assert b"Scroll fixture paragraph 160" in data
        return row[0], meta["sandboxRelPath"], row[2], hashlib.sha256(data).hexdigest()
    raise RuntimeError("Could not read imported scroll.html from database v" + str(version))


device = adb("get-serialno").decode().strip()
assert device.startswith("emulator-"), "Use a disposable emulator"
adb("install", "-t", "legacy/app/build/outputs/apk/debug/app-debug.apk")
adb("install", "-t", "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")
adb("shell", "am", "start", "-W", "-n", COMPONENT, "-a", "android.intent.action.VIEW",
    "-d", "content://com.local.htmlreader.acceptance/scroll.html", "-t", "text/html")
snapshot("initial", 1)
time.sleep(3)
for _ in range(3):
    adb("shell", "input", "swipe", "350", "920", "350", "340", "450")
    time.sleep(1)
time.sleep(2)
before = snapshot("before", 1)
print("SQLite v1 ID, mirror, scroll, digest", before)
subprocess.run(["python", "tools/export_legacy.py"], check=True)
adb("install", "-r", "-t", "app/build/outputs/apk/debug/app-debug.apk")
adb("shell", "am", "start", "-W", "-n", COMPONENT)
after = snapshot("after", 2)
print("SQLite v2 ID, mirror, scroll, digest", after)
assert before[2] > 0, "Old version did not scroll"
assert before == after, "Changed shelf data"
print("PASS 1.1.0 -> 2.0.0 with matching runner debug key, offline content and nonzero progress retained")
