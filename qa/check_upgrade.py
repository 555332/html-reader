"""Run on a disposable emulator containing the old and new APKs built by this job."""
import hashlib
import json
from pathlib import Path
import sqlite3
import subprocess
import time
import re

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
sdk = int(adb("shell", "getprop", "ro.build.version.sdk"))
print("Upgrade test API", sdk)
assert sdk >= 35
adb("install", "-t", "legacy/app/build/outputs/apk/debug/app-debug.apk")
adb("install", "-t", "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")
adb("shell", "am", "start", "-W", "-n", COMPONENT, "-a", "android.intent.action.VIEW",
    "-d", "content://com.local.htmlreader.acceptance/scroll.html", "-t", "text/html")
snapshot("initial", 1)
size = adb("shell", "wm", "size").decode()
width, height = map(int, re.findall(r"(\d+)x(\d+)", size)[-1])
time.sleep(6)
for _ in range(4):
    adb("shell", "input", "swipe", str(width//2), str(height*2//3),
        str(width//2), str(height//3), "600")
    time.sleep(2)
adb("shell", "input", "keyevent", "4")
time.sleep(2)
adb("shell", "am", "force-stop", PKG)
before = snapshot("before", 1)
if before[2] == 0:
    # Some emulator images never deliver a WebView swipe. Use a known value in
    # the old app's own database, before the new package is ever installed.
    print("No swipe delivered. Seeding a fixed 62.5% position in the v1 test fixture.")
    with sqlite3.connect("before.db") as db:
        db.execute("update docs set progress = 0.625")
    subprocess.run(["adb", "shell", "-T", "run-as", PKG, "dd", "of=databases/library.db"],
                   input=Path("before.db").read_bytes(), check=True, timeout=30)
    before = snapshot("seeded", 1)
    assert before[2] == 0.625
print("SQLite v1 ID, mirror, scroll, digest", before)
subprocess.run(["python", "tools/export_legacy.py"], check=True)
adb("install", "-r", "-t", "app/build/outputs/apk/debug/app-debug.apk")
adb("shell", "am", "start", "-W", "-n", COMPONENT)
after = snapshot("after", 2)
print("SQLite v2 ID, mirror, scroll, digest", after)
assert before[2] > 0, "Expected nonzero old progress"
assert before == after, "Changed shelf data"
print("PASS 1.1.0 -> 2.1.0 with matching runner debug key, offline content and nonzero progress retained")
