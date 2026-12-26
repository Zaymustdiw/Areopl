#!/usr/bin/env python3
"""Drives the app on an emulator and compares the old build with the new one.

Usage: run.py <new-release.apk> <old-debug.apk>

Results go to stdout; screenshots are printed as base64 (lines starting "B64 ").
URLs are scrubbed from anything read off the device before it is printed.
"""
import base64
import io
import json
import os
import random
import re
import statistics
import subprocess
import sys
import tempfile
import time
import traceback
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

from PIL import Image

PKG = "com.example.ytmusicbase"
ACTIVITY = f"{PKG}/.MainActivity"
PORT = 4533
SERVER = f"http://10.0.2.2:{PORT}"
WORK = tempfile.mkdtemp()
HERE = os.path.dirname(os.path.abspath(__file__))
TABS = ("Home", "Search", "Library", "Stats")
YT_QUERY = "never gonna give you up rick astley"
YT_CARD = "Built in. Always on, and the fallback for the sources above."
PAUSED, PLAYING, ERROR = 2, 3, 7

checks = []  # (build, name, ok, detail, required)
metrics = {}


# ---- device helpers ---------------------------------------------------------------------------

def run(args, timeout=120, check=False, binary=False):
    p = subprocess.run(args, capture_output=True, timeout=timeout)
    if check and p.returncode != 0:
        raise RuntimeError(f"{args[:4]} failed: {p.stderr.decode('utf-8', 'replace')[:400]}")
    return p.stdout if binary else p.stdout.decode("utf-8", "replace")


def adb(*args, **kw):
    return run(["adb", *args], **kw)


def sh(command, **kw):
    return adb("shell", command, **kw)


def log(message):
    print(f"{time.strftime('%H:%M:%S')} {message}", flush=True)


def scrub(text):
    return re.sub(r"(https?|content|track)://\S+", "<url>", text)


def check(build, name, ok, detail="", required=True):
    required = required and build != "before"
    checks.append((build, name, bool(ok), detail, required))
    log(f"CHECK [{build}] {'ok  ' if ok else 'FAIL'} {name}: {detail}")


def dump():
    for _ in range(4):
        sh("rm -f /sdcard/ui.xml")
        if "dumped" in sh("uiautomator dump /sdcard/ui.xml", timeout=60):
            try:
                return ET.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml", binary=True))
            except ET.ParseError:
                pass
        time.sleep(1.5)
    log("warning: could not read the screen")
    return None


def center(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds"))[:4])
    return (x1 + x2) // 2, (y1 + y2) // 2


def matches(root, text=None, desc=None, contains=None):
    found = []
    for n in (root.iter("node") if root is not None else []):
        t, d = n.get("text", ""), n.get("content-desc", "")
        if text is not None and t != text:
            continue
        if desc is not None and d != desc:
            continue
        if contains is not None and contains not in t and contains not in d:
            continue
        found.append(n)
    return found


def texts(root):
    return [n.get("text") for n in root.iter("node") if n.get("text")] if root is not None else []


def wait_for(timeout=25, index=0, **what):
    end = time.time() + timeout
    while True:
        found = matches(dump(), **what)
        if found:
            return center(found[index])
        if time.time() > end:
            return None
        time.sleep(1)


def tap(pos, wait=1.0):
    sh(f"input tap {pos[0]} {pos[1]}")
    time.sleep(wait)


def tap_on(timeout=25, wait=1.5, index=0, **what):
    pos = wait_for(timeout=timeout, index=index, **what)
    if pos:
        tap(pos, wait)
    return pos is not None


def swipe(up, wait=0.9):
    y1, y2 = (1100, 450) if up else (450, 1100)
    sh(f"input swipe 360 {y1} 360 {y2} 220")
    time.sleep(wait)


def key(name, wait=1.0):
    sh(f"input keyevent {name}")
    time.sleep(wait)


def pause():
    # The screen can only be read while nothing is animating, so stop playback first.
    key("KEYCODE_MEDIA_PAUSE", 1.0)


def session():
    out = sh("dumpsys media_session")
    i = out.find(f"package={PKG}")
    if i < 0:
        return None, ""
    block = out[i:i + 3000]
    state = re.search(r"state=PlaybackState \{state=[A-Z_]*\(?(\d+)\)?", block)
    title = re.search(r"description=([^,\n]*)", block)
    return (int(state.group(1)) if state else None), (title.group(1) if title else "")


def wait_session(predicate, timeout=30):
    end = time.time() + timeout
    while True:
        state, title = session()
        if predicate(state, title):
            return True, state, title
        if time.time() > end:
            return False, state, title
        time.sleep(0.5)


def wait_playing(name, timeout=30):
    return wait_session(lambda s, t: s == PLAYING and t == name, timeout)


def shot(name):
    png = adb("exec-out", "screencap", "-p", binary=True, timeout=60)
    image = Image.open(io.BytesIO(png)).convert("RGB")
    image.thumbnail((360, 780))
    buffer = io.BytesIO()
    image.save(buffer, "JPEG", quality=60)
    data = base64.b64encode(buffer.getvalue()).decode()
    for i in range(0, len(data), 4000):
        print(f"B64 {name} {i // 4000:03d} {data[i:i + 4000]}", flush=True)


def start():
    m = re.search(r"TotalTime: (\d+)", sh(f"am start -W -n {ACTIVITY}"))
    return int(m.group(1)) if m else None


def stop():
    sh(f"am force-stop {PKG}")


def restart(wait=6):
    stop()
    time.sleep(1)
    start()
    time.sleep(wait)


def find_tabs():
    root = dump()
    return {name: center(found[-1]) for name in TABS if (found := matches(root, desc=name))}


# ---- install and seed -------------------------------------------------------------------------

def xml_prefs(booleans, strings):
    lines = ["<?xml version='1.0' encoding='utf-8' standalone='yes' ?>", "<map>"]
    lines += [f'<boolean name="{k}" value="{str(v).lower()}" />' for k, v in booleans.items()]
    lines += [f'<string name="{k}">{escape(v).replace(chr(10), "&#10;")}</string>' for k, v in strings.items()]
    return "\n".join(lines + ["</map>", ""])


def history_entries():
    rng = random.Random(7)
    now = int(time.time() * 1000)
    entries = []
    for i in range(1, 61):
        track = {
            "s": "subsonic", "sn": "Subsonic / Navidrome", "i": f"h{i:02d}", "t": f"Zzqx History {i:02d}",
            "a": f"Zzqx Band {i % 7}", "d": 60000, "art": f"{SERVER}/rest/getCoverArt.view?id=h{i:02d}",
            "f": "FLAC", "m": "audio/flac", "ai": None,
        }
        entries.append({"track": track, "plays": rng.randint(1, 20), "last": now - i * 3_600_000})
    return entries


def seed():
    start()
    time.sleep(4)  # lets the app create its directories
    stop()
    history = history_entries()
    playlists = [{"id": "zzqx-mix", "name": "Zzqx Mix", "created": int(time.time() * 1000),
                  "tracks": [e["track"] for e in history[:12]]}]
    files = {
        "history.json": json.dumps(history),
        "playlists.json": json.dumps(playlists),
        "modules.xml": xml_prefs(
            {"local_enabled": True, "subsonic_enabled": True},
            {"subsonic_url": SERVER, "subsonic_user": "test", "subsonic_password": "test"},
        ),
        "app_prefs.xml": xml_prefs({"autoplay": False}, {"recent": f"zzqx\nzzqx local\n{YT_QUERY}"}),
    }
    for name, content in files.items():
        path = os.path.join(WORK, name)
        with open(path, "w") as f:
            f.write(content)
        adb("push", path, f"/data/local/tmp/{name}", check=True)
    data = f"/data/data/{PKG}"
    owner = sh(f"stat -c %u {data}").strip()
    sh(f"mkdir -p {data}/files {data}/shared_prefs"
       f" && cp /data/local/tmp/history.json /data/local/tmp/playlists.json {data}/files/"
       f" && cp /data/local/tmp/modules.xml /data/local/tmp/app_prefs.xml {data}/shared_prefs/"
       f" && chown -R {owner}:{owner} {data}/files {data}/shared_prefs"
       f" && restorecon -R {data}", check=True)


def install(apk):
    adb("uninstall", PKG)
    adb("install", apk, timeout=300, check=True)
    sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
    sh(f"pm grant {PKG} android.permission.READ_MEDIA_AUDIO")
    seed()


# ---- measurements -----------------------------------------------------------------------------

def cold_starts(runs=10):
    times = []
    restart(3)  # not counted
    for _ in range(runs):
        stop()
        time.sleep(2)
        t = start()
        if t:
            times.append(t)
        time.sleep(3)
    stop()
    result = {"median": statistics.median(times), "min": min(times), "max": max(times), "runs": times}
    log(f"cold start ms: {result}")
    return result


def read_frames(frames):
    inside, columns = False, None
    for line in sh(f"dumpsys gfxinfo {PKG} framestats").splitlines():
        line = line.strip()
        if line == "---PROFILEDATA---":
            inside, columns = not inside, None
        elif inside and line:
            cells = line.rstrip(",").split(",")
            if columns is None:
                columns = cells
                continue
            row = dict(zip(columns, cells))
            try:
                if int(row["Flags"]) != 0:
                    continue
                vsync = int(row["IntendedVsync"])
                ui = (int(row["SyncQueued"]) - int(row["HandleInputStart"])) / 1e6
                total = (int(row["FrameCompleted"]) - vsync) / 1e6
            except (KeyError, ValueError):
                continue
            if ui >= 0 and total >= 0:
                frames[vsync] = (ui, total)


def percentile(values, p):
    ordered = sorted(values)
    return round(ordered[min(len(ordered) - 1, int(p / 100 * len(ordered)))], 1) if ordered else None


def share_over(values, ms):
    return round(100 * sum(v > ms for v in values) / len(values), 1) if values else None


def scenario(label):
    """The same taps and swipes for each build, with frame timings collected along the way."""
    restart(10)
    tabs = find_tabs()
    check(label, "navigation bar", len(tabs) == 4, f"tabs found: {sorted(tabs)}")
    tap(tabs["Library"], 2)
    chip = wait_for(text="History", timeout=15)
    tap(chip, 1.5)
    row = wait_for(text="Zzqx History 01", timeout=15)
    check(label, "history list", row is not None, "seeded songs listed")
    row = row or (360, 800)
    restart(10)

    mini = (200, tabs["Home"][1] - 135)
    frames = {}
    sh(f"dumpsys gfxinfo {PKG} reset")

    def scroll(count):
        for up in [True] * count + [False] * count:
            swipe(up)
            read_frames(frames)

    def go(pos, wait):
        tap(pos, wait)
        read_frames(frames)

    scroll(4)                                   # Home
    go(tabs["Library"], 1.5)
    go(chip, 1.0)
    scroll(4)                                   # Library, 60 songs
    go(row, 3)                                  # start one
    ok, state, title = wait_session(lambda s, t: s == PLAYING, 20)
    check(label, "plays a song from history", ok, f"state={state} title={title}")
    scroll(4)                                   # Library while playing
    go(tabs["Stats"], 1.5)
    scroll(3)                                   # Stats while playing
    for _ in range(3):
        for name in TABS:
            go(tabs[name], 0.8)
    for i in range(3):                          # open and close the full player
        go(mini, 1.2)
        if i == 0:
            shot(f"{label}-player-while-playing")
        key("KEYCODE_BACK", 1.0)
        read_frames(frames)
    pause()
    summary = sh(f"dumpsys gfxinfo {PKG}")

    ui = [v[0] for v in frames.values()]
    total = [v[1] for v in frames.values()]
    found = lambda pattern: (m.group(1) if (m := re.search(pattern, summary)) else None)
    result = {
        "frames": len(ui),
        "ui_p50_ms": percentile(ui, 50), "ui_p90_ms": percentile(ui, 90), "ui_p99_ms": percentile(ui, 99),
        "ui_over_16ms_pct": share_over(ui, 16.7), "ui_over_33ms_pct": share_over(ui, 33.4),
        "total_p50_ms": percentile(total, 50), "total_p90_ms": percentile(total, 90),
        "gfxinfo_janky_pct": found(r"Janky frames: \d+ \(([\d.]+)%\)"),
        "gfxinfo_slow_ui_frames": found(r"Number Slow UI thread: (\d+)"),
        "gfxinfo_frames": found(r"Total frames rendered: (\d+)"),
    }
    log(f"frames: {result}")
    stop()
    return result


# ---- functional checks ------------------------------------------------------------------------

def modules_test(label, server=False):
    restart(6)
    if not (tap_on(desc="Settings") and tap_on(text="Music sources", wait=2)):
        check(label, "modules screen", False, "could not open it")
        return
    if server:
        tap_on(text="Test module", index=0, wait=6)
        detail = next((w for w in texts(dump()) if w.startswith("HTTP")), "no HTTP result")
        check(label, "server module test", "range seeking OK" in detail, detail[:200])
    for _ in range(3):
        swipe(True, 0.8)
    buttons = matches(dump(), text="Test module")
    if not buttons:
        check(label, "YouTube module test", False, "button not found", required=False)
        return
    tap(center(buttons[-1]), 5)
    tail = []
    for _ in range(12):
        swipe(True, 0.8)
        words = texts(dump())
        tail = words[words.index(YT_CARD) + 1:] if YT_CARD in words else words[-6:]
        if "Stream" in tail and "Testing..." not in words:
            break
        time.sleep(4)
    check(label, "YouTube search + stream (module test)", "Stream resolved" in tail,
          scrub(" | ".join(tail))[:300], required=False)
    shot(f"{label}-modules")
    stop()


def youtube_playback(label):
    restart(6)
    tabs = find_tabs()
    tap(tabs["Search"], 1.5)
    if not tap_on(text=YT_QUERY, timeout=15, wait=8):
        check(label, "YouTube playback", False, "could not start the search", required=False)
        return
    rows = matches(dump(), contains="YouTube Music")
    if not rows:
        shot(f"{label}-youtube")
        check(label, "YouTube playback", False, "no YouTube results", required=False)
        return
    started = time.time()
    tap(center(rows[0]), 0)
    ok, seen, errored_since, state, title = False, [], None, None, ""
    while not ok and time.time() - started < 70:
        state, title = session()
        now = round(time.time() - started, 1)
        if title and (not seen or seen[-1][1] != title):
            seen.append((now, title[:30]))
        ok = state == PLAYING
        errored_since = (errored_since or now) if state == ERROR else None
        if errored_since and now - errored_since > 4:
            break
        time.sleep(0.5)
    waited = round(time.time() - started, 1)
    if ok:
        time.sleep(12)
        state, title = session()
        ok = state == PLAYING
    detail = f"state={state} after {waited}s; songs tried (time, title): {seen}"
    shot(f"{label}-youtube")
    if not ok:
        pause()
        errors = [w for w in texts(dump()) if "ERROR" in w or "Exception" in w]
        detail += " | " + scrub(" | ".join(errors))[:300]
    check(label, "YouTube playback", ok, detail, required=False)
    pause()
    stop()


def walk(label):
    """Goes through search, playback, queue, skip-on-error, persistence and offline behaviour."""
    restart(12)
    for _ in range(10):
        swipe(True, 0.5)
    online_shelves = "Refresh suggestions" in texts(dump())
    check(label, "home suggestions online", online_shelves, "from YouTube", required=False)
    restart(8)
    shot(f"{label}-home")
    tabs = find_tabs()

    tap(tabs["Search"], 1.5)
    tap_on(text="zzqx local", wait=6)
    found = tap_on(text="Zzqx Local", timeout=10, wait=0)
    ok, state, title = wait_playing("Zzqx Local", 30)
    check(label, "local file plays", found and ok, f"state={state} title={title}")

    pause()
    tap_on(desc="Clear", wait=1.5)
    tap_on(text="zzqx", wait=6)
    words = texts(dump())
    check(label, "server search", "Zzqx Song 01" in words, f"{sum(w.startswith('Zzqx Song') for w in words)} rows visible")
    shot(f"{label}-search")
    tap_on(text="Zzqx Song 01", wait=0)
    ok, state, title = wait_playing("Zzqx Song 01", 30)
    check(label, "server FLAC plays", ok, f"state={state} title={title}")

    pause()
    mini = (200, tabs["Home"][1] - 135)
    tap(mini, 2)
    words = texts(dump())
    format_line = next((w for w in words if "FLAC" in w and "kHz" in w), None)
    check(label, "player shows FLAC", format_line is not None, format_line or " | ".join(words)[:200])
    shot(f"{label}-player")
    queue_button = matches(dump(), contains="Queue (")
    if queue_button:
        label_text = queue_button[0].get("text")
        tap(center(queue_button[0]), 2)
        shot(f"{label}-queue")
        check(label, "queue opens", "Queue" in texts(dump()), label_text)
    else:
        check(label, "queue opens", False, "no queue button")
    key("KEYCODE_BACK", 1.5)

    key("KEYCODE_MEDIA_PLAY")
    wait_playing("Zzqx Song 01", 15)
    key("KEYCODE_MEDIA_NEXT", 0)
    ok, state, title = wait_playing("Zzqx Song 02", 20)
    check(label, "skip to next", ok, f"state={state} title={title}")

    pause()
    broken = wait_for(text="Zzqx Broken", timeout=10)
    if broken:
        started = time.time()
        tap(broken, 0)
        ok, state, title = wait_session(lambda s, t: s == PLAYING and t != "Zzqx Broken", 45)
        waited = round(time.time() - started, 1)
        key("KEYCODE_MEDIA_PAUSE", 0)
        shot(f"{label}-skipped")
        notice = next((w for w in texts(dump()) if "skipped" in w), "")
        check(label, "broken song is skipped", ok and title == "Zzqx Song 03", f"now {title!r} after {waited}s; {notice}")
    else:
        check(label, "broken song is skipped", False, "row not found")

    pause()
    tap_on(text="Zzqx Song 01", wait=0)
    wait_playing("Zzqx Song 01", 30)
    time.sleep(34)  # a play counts after half the song
    restart(6)
    tap(find_tabs()["Library"], 1.5)
    tap_on(text="History", wait=1.5)
    titles = [w for w in texts(dump()) if w.startswith("Zzqx ") and " - " not in w]
    check(label, "history kept after restart", titles[:1] == ["Zzqx Song 01"], f"top of history: {titles[:3]}")

    sh("svc wifi disable")
    sh("svc data disable")
    time.sleep(6)
    restart(6)
    for _ in range(10):
        swipe(True, 0.5)
    cached = "Refresh suggestions" in texts(dump())
    check(label, "home shows offline from cache", cached or not online_shelves,
          f"shelves online={online_shelves} offline={cached}")
    restart(5)
    shot(f"{label}-offline-home")
    tap(find_tabs()["Library"], 1.5)
    tap_on(text="History", wait=1.5)
    titles = [w for w in texts(dump()) if w.startswith("Zzqx ") and " - " not in w]
    if titles:
        tap_on(text=titles[0], wait=0)
        wait_session(lambda s, t: s == ERROR, 45)
        time.sleep(8)
        state, title = session()
        shot(f"{label}-offline-error")
        check(label, "offline: reports the error and keeps the song", state == ERROR and title == titles[0],
              f"state={state} title={title} expected={titles[0]}")
    sh("svc wifi enable")
    sh("svc data enable")
    time.sleep(20)
    stop()


def read_logs(label):
    lines = adb("logcat", "-d", "-v", "brief", timeout=180).splitlines()
    bad = [i for i, l in enumerate(lines) if "FATAL EXCEPTION" in l or f"ANR in {PKG}" in l]
    for i in bad[:2]:
        for l in lines[i:i + 40]:
            log("LOG " + scrub(l))
    check(label, "no crashes or ANRs", not bad, f"{len(bad)} found")
    ours = [l for l in lines if "/Areopl" in l or "/ModuleRegistry" in l]
    for l in ours[:12]:
        log("LOG " + scrub(l))
    leaks = sum(bool(re.search(r"videoplayback|googlevideo|rest/stream\.view", l)) for l in lines)
    check(label, "no stream URLs in logs", leaks == 0, f"{leaks} lines")


# ---- main -------------------------------------------------------------------------------------

def stage(name, block):
    log(f"=== {name} ===")
    try:
        return block()
    except Exception:
        log(scrub(traceback.format_exc()))
        check(name, "stage completed", False, "see the traceback above")
        return None


def prepare_device():
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    sh("svc power stayon true")
    sh("settings put system screen_off_timeout 1800000")
    sh("input keyevent KEYCODE_WAKEUP")
    sh("wm dismiss-keyguard")
    flac, local = os.path.join(WORK, "song.flac"), os.path.join(WORK, "local.flac")
    tone = "sine=frequency={}:sample_rate=44100:duration=60"
    run(["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", tone.format(440), "-ac", "2", flac], check=True)
    run(["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", tone.format(330), "-ac", "2",
         "-metadata", "title=Zzqx Local", "-metadata", "artist=Zzqx Band 9", local], check=True)
    server = subprocess.Popen([sys.executable, os.path.join(HERE, "fake_subsonic.py"), flac, str(PORT)],
                              stdout=subprocess.PIPE, text=True)
    log(server.stdout.readline().strip())
    sh("mkdir -p /sdcard/Music")
    adb("push", local, "/sdcard/Music/zzqx_local.flac", check=True)
    sh("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Music/zzqx_local.flac")
    sh("content call --uri content://media --method scan_volume --arg external_primary")
    time.sleep(6)
    log("media store: " + sh("content query --uri content://media/external/audio/media --projection title")[:200].strip())
    return server


def warm_up(apk):
    install(apk)
    for _ in range(2):
        restart(8)
        for up in (True, True, False, False):
            swipe(up)


def measure(label):
    return {"cold_start_ms": cold_starts(), "frames": scenario(label)}


def compile_with_profile():
    log(sh(f"am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE "
           f"-n {PKG}/androidx.profileinstaller.ProfileInstallReceiver").strip())
    log(sh(f"cmd package compile -f -m speed-profile {PKG}", timeout=300).strip())
    dexopt = sh(f"dumpsys package {PKG} | grep -A4 -i 'Dexopt state' | head -12")
    log("dexopt: " + " / ".join(l.strip() for l in dexopt.splitlines()))


def report():
    log("=== METRICS ===")
    print(json.dumps(metrics, indent=1), flush=True)
    log("=== CHECKS ===")
    for build, name, ok, detail, required in checks:
        print(f"{'PASS' if ok else 'FAIL' if required else 'note'} [{build}] {name}: {detail}", flush=True)
    return 1 if any(not ok and required for _, _, ok, _, required in checks) else 0


def compare(new_apk, old_apk):
    stage("warm-up", lambda: warm_up(new_apk))

    adb("logcat", "-c")
    stage("before", lambda: install(old_apk))
    metrics["before"] = stage("before", lambda: measure("before"))
    stage("before", lambda: modules_test("before"))
    stage("before", lambda: youtube_playback("before"))
    stage("before", lambda: read_logs("before"))

    adb("logcat", "-c")
    stage("after", lambda: install(new_apk))
    metrics["after_just_installed"] = stage("after", lambda: measure("after-new"))
    stage("after", compile_with_profile)
    metrics["after_optimised_by_android"] = stage("after", lambda: measure("after"))


def main():
    new_apk = sys.argv[1]
    quick = os.environ.get("QUICK") == "1"  # behaviour checks only, no old build or timings
    server = prepare_device()
    try:
        if quick:
            adb("logcat", "-c")
            stage("after", lambda: install(new_apk))
        else:
            compare(new_apk, sys.argv[2])
        stage("after", lambda: walk("after"))
        stage("after", lambda: modules_test("after", server=True))
        stage("after", lambda: youtube_playback("after"))
        stage("after", lambda: read_logs("after"))
    finally:
        server.kill()
        code = report()
    sys.exit(code)


if __name__ == "__main__":
    main()
