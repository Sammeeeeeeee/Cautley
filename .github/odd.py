"""Takes the launcher through what nobody who tests it has, on a real Android. usage: odd.py <apk> <race|flows|odd>"""
import re, subprocess, sys, time, os
apk, what = sys.argv[1:]
HOME = "app.cautley/.MainActivity"
os.makedirs("odd", exist_ok=True)
log = open("odd/log.txt", "w")
def say(*it): print(*it, flush=True); print(*it, file=log, flush=True)
def adb(*a, bin=False, t=120):
    try: r = subprocess.run(["adb", *a], capture_output=True, timeout=t)
    except subprocess.TimeoutExpired: say("TIMEOUT", a); return b"" if bin else ""
    return r.stdout if bin else r.stdout.decode(errors="replace")
def sh(c, t=120): return adb("shell", c, t=t)
def nap(s): time.sleep(s)
n = 0
def shot(name):
    global n; n += 1
    open(f"odd/{what}-{n:03d}-{name.replace(' ', '-')}.png", "wb").write(adb("exec-out", "screencap", "-p", bin=True)); say("shot", n, name)
def size():
    w, h = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    r = re.search(r"mCurrentRotation=ROTATION_(\d+)", sh("dumpsys window displays")) or re.search(r"rotation (\d)", "")
    return (h, w) if r and r.group(1) in ("90", "270") else (w, h)
def nodes():
    for _ in range(5):
        x = sh("rm -f /sdcard/s.xml; uiautomator dump /sdcard/s.xml > /dev/null 2>&1; cat /sdcard/s.xml 2> /dev/null")
        if x.strip():
            out = []
            for it in re.findall(r"<node [^>]*>", x):
                g = lambda k: re.search(rf'{k}="([^"]*)"', it).group(1)
                b = list(map(int, re.findall(r"\d+", g("bounds"))))
                out.append((g("text"), g("content-desc"), b, g("package")))
            return out
        nap(1)
    return []
def at(says, tries=4, part=False):
    for _ in range(tries):
        for t, d, b, _p in nodes():
            if any(says == v or part and says in v for v in (t, d)): return (b[0] + b[2]) // 2, (b[1] + b[3]) // 2
        nap(1)
def tap(says, wait=2, part=False, scroll=False):
    p = at(says, part=part)
    if not p and scroll:
        w, h = size()
        for _ in range(3):
            sh(f"input swipe {w//2} {int(h*.75)} {w//2} {int(h*.35)} 400"); nap(1.5); p = at(says, 1, part)
            if p: break
    if not p: say("NOWHERE", says); shot("nowhere " + says); return False
    sh(f"input tap {p[0]} {p[1]}"); nap(wait); return True
def hold(x, y, wait=2.5): sh(f"input swipe {int(x)} {int(y)} {int(x)} {int(y)} 900"); nap(wait)
def swipe(a, b, c, d, ms=250, wait=2):
    w, h = size(); sh(f"input swipe {int(w*a)} {int(h*b)} {int(w*c)} {int(h*d)} {ms}"); nap(wait)
def key(k, wait=2): sh(f"input keyevent {k}"); nap(wait)
def go(wait=4): sh("input keyevent 3"); nap(wait)
def alive(): return sh("pidof app.cautley").strip()
def crash():
    c = sh("logcat -b crash -d")
    if "app.cautley" in c: say("CRASH", c[:6000]); sh("logcat -b crash -c")
def step(f, *a):
    try: f(*a)
    except Exception as e: say("STUCK", f.__name__, a, repr(e))
    crash()
def change(**k):
    for a, b in k.items(): sh(f"am broadcast -p app.cautley -a app.cautley.CHANGE --es {a} '{b}'"); nap(1)
    nap(4)

sh("settings put global hide_error_dialogs 1")
sh("settings put system screen_off_timeout 1800000; svc power stayon true; locksettings set-disabled true")

def front(): return re.search(r"topResumedActivity.*? (\S+)/", sh("dumpsys activity activities") + " none/").group(1)
def ready():
    adb("install", "-g", apk, t=300)
    adb("root"); nap(3); adb("wait-for-device")
    sh(f"cmd package set-home-activity {HOME}")
    sh("cmd appops set app.cautley GET_USAGE_STATS allow; cmd notification allow_listener app.cautley/app.cautley.Notices")
    sh(f"am start -W -n {HOME}"); nap(8); shot("first")
    tap("Start guide", 4); w, h = size(); sh(f"input tap {int(w*.17)} {int(h*.085)}"); nap(3)
    go(5); shot("ready")
    if not at("Widgets"): say("NOT READY"); sys.exit(1)
    settings_on = "/data/data/app.cautley/shared_prefs/home.xml"; say(sh(f"cat {settings_on}")[:1500])

# ---- Coming home from an app that was opened from the list.
def race():
    ready()
    from PIL import Image, ImageChops
    import io
    def dock():
        i = Image.open(io.BytesIO(adb("exec-out", "screencap", "-p", bin=True))).convert("RGB"); w, h = i.size
        return i.crop((0, int(h * .9), w, h))
    def off(a, b): return sum(1 for p in ImageChops.difference(a, b).convert("L").resize((200, 40)).getdata() if p > 30)
    go(3); say("still", off(dock(), dock()))
    def way(name, times, back):
        lost = tried = 0
        for i in range(times):
            go(3); good = dock(); w, h = size()
            swipe(.5, .7, .5, .25, wait=3); sh(f"input tap {int(w*.2)} {int(h*.117)}"); nap(4)
            if front() == "app.cautley": shot(f"{name} {i} no app opened"); go(3); go(3); continue
            tried += 1; back(); d = off(good, dock()); say(name, i, "off by", d); shot(f"{name} {i} off by {d}"); lost += d > 200
            if d > 200: nap(20); say("  20 s later", off(good, dock())); swipe(.5, .01, .5, .6, 300); key(4, 3); say("  after the notifications", off(good, dock())); shot(f"{name} {i} after notifications")
        say("==", name, "different", lost, "of", tried, "tries of", times)
    way("home key", 8, lambda: key(3, 4))
    def gesture():
        w, h = size(); sh(f"input swipe {w//2} {h-5} {w//2} {int(h*.45)} 180"); nap(4)
    way("home swipe", 10, gesture)
    way("back at once", 3, lambda: key(4, 4))
    def late(): nap(125); key(4, 4)
    way("back after two minutes", 4, late)
    def later(): nap(125); key(3, 4)
    way("home after two minutes", 2, later)

# ---- What a new person goes through, with Android's own pages.
def flows():
    adb("install", apk, t=300); sh("logcat -b crash -c")
    sh(f"am start -W -n {HOME}"); nap(8); shot("first start")
    tap("Set as home app", 4); shot("android asks for home")
    w, h = size()
    if not tap("Cautley", 1): pass
    shot("android home chosen"); tap("Set as default", 6); shot("permissions")
    for name in ("Most used apps", "Notifications", "Calendar", "Double tap to lock"):
        if tap(name, 5): shot("android " + name)
        if name == "Calendar": tap("Allow", 3)
        go(4); shot("back from " + name)
    tap("Start guide", 4) or tap("Done", 4); shot("guide 1")
    swipe(.5, .7, .5, .25, wait=4); shot("guide 2")
    swipe(.5, .25, .5, .7, wait=4); shot("guide 3")
    swipe(.985, .3, .985, .5, 600, 4); shot("guide 4")
    sh(f"input tap {w//2} {int(h*.07)}"); nap(4); shot("guide 5")
    swipe(.7, .925, .3, .925, wait=4); shot("guide 6")
    sh(f"input tap {int(w*.17)} {int(h*.085)}"); nap(3); shot("guide skipped")
    adb("root"); nap(3); adb("wait-for-device")
    sh("cmd appops set app.cautley GET_USAGE_STATS allow; cmd notification allow_listener app.cautley/app.cautley.Notices; pm grant app.cautley android.permission.READ_CALENDAR")
    adb("push", "app/src/main/res/raw/horse.webp", "/sdcard/Pictures/horse.webp")
    sh("content call --uri content://media --method scan_file --arg /storage/emulated/0/Pictures/horse.webp")
    sh("am force-stop app.cautley"); go(8); shot("home before a wallpaper")
    def bare(): go(3); (go(3) if at("Search apps", 1) else None)
    def settings(): bare(); hold(w * .5, h * .12)
    def dock():
        p = at("Widgets"); return p[1] if p else int(h * .93)
    def wallpaper():
        settings(); shot("settings"); tap("Wallpaper", 4); shot("wallpapers"); tap("Photos", 3); shot("wallpapers photos")
        tap("Your own photo", 5) or tap("Own photo", 5) or sh(f"input tap {int(w*.12)} {int(h*.82)}"); nap(4); shot("android photo picker"); key(4)
        bare(); change(wallpaper="Dunes"); bare(); shot("wallpaper hung")
    step(wallpaper)
    def widget():
        bare(); swipe(.7, dock() / h, .3, dock() / h); shot("dock floor"); settings(); tap("Widgets", 3); tap("Add widget", 6)
        q = [b for t, d, b, _ in nodes() if "Clock" in d and ", " in d]
        if q: b = q[0]; sh(f"input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}"); nap(5); shot("android asks for the widget")
        tap("Create", 5) or tap("Add", 5); shot("widget added"); hold(w * .5, h * .78); shot("widget held"); tap("Done", 2)
        settings(); tap("Widgets", 3); shot("widgets page with one"); q = [b for t, d, b, _ in nodes() if d.startswith("Remove ")]
        if q: b = q[0]; sh(f"input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}"); nap(1); shot("widget removed")
    step(widget)
    def looks():
        settings(); tap("Looks", 4); shot("looks"); tap("Save this look", 5); shot("look saved"); q = [b for t, d, b, _ in nodes() if "file" in d.lower() and "save" in d.lower()]
        if q: b = q[0]; sh(f"input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}"); nap(6); shot("android saves the file"); key(4)
        tap("Add from a file", 6); shot("android opens a file"); key(4)
        change(wallpaper="Sierra"); settings(); tap("Looks", 4); tap("Look 1", 4); shot("look question")
    step(looks)
    def lists():
        bare(); swipe(.5, .7, .5, .25, wait=4); shot("list with keyboard"); sh("input text weather%sin%sparis"); nap(3); shot("search elsewhere"); bare()
        swipe(.985, .3, .985, .5, 600, 3); shot("letters"); bare(); hold(w * .15, dock()); shot("app menu")
        tap("Info", 5); shot("android app info"); bare(); hold(w * .15, dock()); tap("Icon", 4); shot("one icon"); bare()
        sh(f"input swipe {w//2} {int(h*.3)} {w//2} {int(h*.6)} 300"); nap(3); shot("notifications"); key(4)
        bare(); swipe(.5, .7, .5, .25, wait=3); key(4); swipe(.5, .7, .5, .4, wait=3); shot("list scrolled")
    step(lists)
    def rooms():
        for name in ("About", "Icons", "Gestures", "Permissions", "Hide and lock", "Search"): settings(); tap(name, 4, scroll=True); shot("page " + name)
        settings(); tap("Hide and lock", 3, scroll=True); tap("Add apps", 4); shot("page add apps")
        settings(); tap("Get icon packs", 1); settings(); tap("Icons", 3); tap("Get icon packs", 7, scroll=True); shot("get icon packs")
        settings(); tap("Weather", 3); tap("Weather options", 5, scroll=True); shot("weather without a town"); tap("Town", 3); sh("input text London"); nap(5); shot("weather town typed"); key(66, 6); shot("weather town chosen"); bare(); nap(12); shot("home with weather")
        bare(); hold(w * .5, h * .5); shot("clock editor")
    step(rooms)
    def others():
        sh("am start -a android.intent.action.ATTACH_DATA -t image/webp -d content://media/external/images/media/$(content query --uri content://media/external/images/media --projection _id | grep -o '_id=[0-9]*' | tail -1 | cut -d= -f2) --grant-read-uri-permission"); nap(6); shot("android set as"); bare()
        sh("cmd uimode night yes"); nap(5); bare(); shot("home dark"); settings(); shot("settings dark"); sh("cmd uimode night no")
    step(others)

# ---- Phones and settings nobody here has.
def odd():
    ready()
    def bare(): go(3); (go(3) if at("Search apps", 1) else None)
    def walk(tag, short=False):
        w, h = size(); say(tag, w, h, alive()); bare(); shot(tag + " home")
        swipe(.5, .7, .5, .25, wait=3); shot(tag + " list"); sh("input text ca"); nap(2); shot(tag + " typed"); bare()
        hold(w * .5, h * .12); hold(w * .06, h * .3) if not at("Permissions", 2) else None; shot(tag + " settings")
        if not short: swipe(.5, .8, .5, .2, 400); shot(tag + " settings below")
        go(3); swipe(.985, .3, .985, .5, 600, 3); shot(tag + " letters"); go(3)
        p = at("Widgets", 2)
        if p: sh(f"input tap {p[0]} {p[1]}"); nap(3); shot(tag + " floor"); go(3)
        c = [b for t, d, b, _ in nodes() if re.fullmatch(r"\D{0,4}\d?\d:\d\d.{0,4}", d) and b[3] - b[1] > h * .1]
        if c: b = c[0]; hold((b[0] + b[2]) / 2, (b[1] + b[3]) / 2); shot(tag + " editor"); key(4); go(3)
        if p and not short:
            d = [b for t, d, b, q in nodes() if q == "app.cautley" and d and abs((b[1] + b[3]) / 2 - p[1]) < 30 and d != "Widgets"]
            if d: hold((d[0][0] + d[0][2]) / 2, p[1]); shot(tag + " menu"); key(4); go(3)
        crash()
    def shape(w=None, h=None, d=None):
        sh(f"wm size {w}x{h}" if w else "wm size reset"); sh(f"wm density {d}" if d else "wm density reset"); nap(6)
    def letters(s): sh(f"settings put system font_scale {s}"); nap(5)
    step(walk, "plain")
    letters(2.0); step(walk, "font 200"); letters(1.3); step(walk, "font 130", True)
    letters(2.0); shape(1080, 2400, 540); step(walk, "all largest"); letters(1.0); shape()
    for tongue in ("ar-EG", "iw-IL", "fa-IR", "bn-BD", "ja-JP", "de-DE"):
        sh(f"cmd locale set-app-locales app.cautley --locales {tongue}"); nap(4); step(walk, tongue, tongue not in ("ar-EG", "iw-IL"))
    sh("cmd locale set-app-locales app.cautley --locales ''"); nap(3)
    sh("settings put system accelerometer_rotation 0")
    shape(1600, 2560, 320); step(walk, "tablet"); sh("settings put system user_rotation 1"); nap(6); step(walk, "tablet turned"); sh("settings put system user_rotation 0"); nap(4)
    shape(2076, 2152, 390); step(walk, "fold open"); sh("settings put system user_rotation 1"); nap(6); step(walk, "fold turned", True); sh("settings put system user_rotation 0"); nap(4)
    shape(1080, 2520, 480); step(walk, "narrow", True); shape()
    sh("cmd overlay enable com.android.internal.systemui.navbar.threebutton"); nap(6); step(walk, "three buttons"); sh("cmd overlay enable com.android.internal.systemui.navbar.gestural"); nap(5)
    sh("settings put secure font_weight_adjustment 300"); nap(4); step(walk, "bold letters", True); sh("settings delete secure font_weight_adjustment")
    sh("settings put secure high_text_contrast_enabled 1"); nap(4); step(walk, "high contrast", True); sh("settings put secure high_text_contrast_enabled 0")
    sh("settings put global animator_duration_scale 0; settings put global transition_animation_scale 0; settings put global window_animation_scale 0"); nap(3); step(walk, "no animations", True)
    sh("settings put global animator_duration_scale 1; settings put global transition_animation_scale 1; settings put global window_animation_scale 1")
    sh("settings put system time_12_24 12"); nap(2); step(walk, "twelve hours", True); sh("settings put system time_12_24 24")
    def meanwhile():
        w, h = size(); go(3); hold(w * .5, h * .14); tap("Gestures", 3, scroll=True); letters(1.15); shot("font changed in a room"); letters(1.0)
        go(3); hold(w * .5, h * .14); sh("cmd uimode night yes"); nap(5); shot("dark while in settings"); sh("cmd uimode night no"); nap(3); go(3)
        swipe(.5, .7, .5, .25, wait=2); sh("input text cal"); nap(2); letters(1.15); shot("font changed while searching"); letters(1.0)
    step(meanwhile)

try: dict(race=race, flows=flows, odd=odd)[what]()
except Exception as e: import traceback; say("STUCK", traceback.format_exc()); shot("stuck")
crash(); say("alive", alive())
