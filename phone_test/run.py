import json, os, re, subprocess, time
import xml.etree.ElementTree as ET
PK = "com.siba.galleryorganiser"
os.makedirs("out", exist_ok=True)
def sh(*a, check=False): return subprocess.run(["adb", *a], capture_output=True, text=True, check=check, timeout=300).stdout
def shot(n): open(f"out/{n}.png", "wb").write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
def nodes():
    for _ in range(5):
        sh("shell", "uiautomator", "dump", "/sdcard/u.xml"); x = sh("shell", "cat", "/sdcard/u.xml")
        try: return [(n.get("text") or n.get("content-desc") or "", list(map(int, re.findall(r"\d+", n.get("bounds"))))) for n in ET.fromstring(x[x.index("<?xml"):]).iter("node")]
        except Exception: time.sleep(1)
    return []
def texts(): return [t for t, _ in nodes() if t]
def tap(t, last=False):
    m = [b for s, b in nodes() if s == t]
    assert m, f"'{t}' not on screen: {texts()}"
    b = m[-1 if last else 0]; sh("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2)); time.sleep(2)
def back(): sh("shell", "input", "keyevent", "4"); time.sleep(1.5)
try:
    sh("root"); time.sleep(5); sh("wait-for-device")
    print(sh("install", "-r", "app/build/outputs/apk/debug/app-debug.apk"))
    for d in ("DCIM", "Pictures"): sh("push", f"/tmp/gallery/{d}", "/sdcard/")
    sh("shell", "content", "call", "--uri", "content://media/", "--method", "scan_volume", "--arg", "external_primary"); time.sleep(8)
    for p in ("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_MEDIA_VISUAL_USER_SELECTED", "ACCESS_MEDIA_LOCATION", "POST_NOTIFICATIONS"): print(p, subprocess.run(["adb", "shell", "pm", "grant", PK, "android.permission." + p], capture_output=True, text=True))
    print("PERM", [l.strip() for l in sh("shell", "dumpsys", "package", PK).splitlines() if "MEDIA" in l])
    sh("logcat", "-c"); sh("shell", "am", "start", "-W", "-n", PK + "/.MainActivity"); time.sleep(6); shot("01_start"); t0 = time.time()
    while time.time() - t0 < 400:
        t = texts()
        if "Photos" in t and not {"Pause", "Continue"} & set(t): break
        time.sleep(4)
    print("scan seconds", round(time.time() - t0)); shot("02_photos"); print(texts()[:12])
    tap("Clean up"); shot("03_clean"); print("CLEAN", texts())
    for n, t in (("04_copies", "Exact copies"), ("05_similar", "Similar photos"), ("06_blurry", "Blurry photos"), ("07_greet", "Good morning & posters")):
        tap(t); time.sleep(2); shot(n); print(n, texts()); back()
    tap("Albums"); time.sleep(3); shot("08_albums"); print("ALBUMS", texts()); tap("Photos"); time.sleep(2); shot("02b_dates"); print("DATES", texts()[:8]); tap("Albums")
    assert "Bhubaneswar, Odisha" in texts() and "Puri, Odisha" in texts(); tap("See all"); time.sleep(3); shot("09_people"); print("PEOPLE", texts())
    tap("Add name"); shot("10_person"); tap("Name"); sh("shell", "input", "text", "Asha"); time.sleep(1); shot("11_name"); tap("Save"); time.sleep(2); shot("12_named"); assert "Asha" in texts()
    back(); back()
    tap("Clean up"); tap("Exact copies"); time.sleep(2)
    tap([t for t in texts() if "Move to Bin" in t][0]); time.sleep(2); shot("13_confirm"); print("CONFIRM", texts())
    ok = [t for t in texts() if t.lower() in ("allow", "move to trash", "move to bin")]; tap(ok[0], last=True); time.sleep(5); shot("14_after"); print("AFTER", texts())
    back(); tap("Bin"); time.sleep(3); shot("15_bin")
    tap("Select all"); tap("Restore 3"); time.sleep(2); ok = [t for t in texts() if t.lower() in ("allow", "restore", "move out of trash")]; print("RESTORE", texts()); tap(ok[-1], last=True); time.sleep(5); shot("16_restored"); print(texts())
    assert "Bin is empty" in texts(); back()
    tap("Photos"); time.sleep(2); sh("shell", "input", "tap", "200", "1000"); time.sleep(3); shot("17_viewer"); print("VIEWER", texts()); back()
    print("ALL STEPS PASSED")
finally:
    shot("99_last")
    log = sh("logcat", "-d"); open("out/log.txt", "w").write(log)
    print("\n".join(l for l in log.splitlines() if "GalleryOrganiser" in l or "AndroidRuntime" in l or "FATAL" in l)[-6000:])
    for l in log.splitlines():
        if "GalleryOrganiser:" in l and ("INSIDE" not in l or re.search(r"P_img\d\.", l)): print("APPLOG", l)
    sh("shell", "cp", f"/data/data/{PK}/databases/gallery.db*", "/sdcard/"); sh("pull", f"/data/data/{PK}/databases", "out/db")
