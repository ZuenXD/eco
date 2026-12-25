#!/usr/bin/env python3
"""Checks on an emulator that Eco updates itself, and only to versions with its own signature.

Usage: probar-actualizacion.py <this version.apk> <newer.apk> <newer, signed by someone else.apk>
The three are debug builds. The newer one is left where Eco leaves what it downloads; the emulator is offline meanwhile.
"""
import re, subprocess, sys, time

APP = "app.eco.sonidos"
old, new, other = sys.argv[1:]

def adb(*args, check=True):
    r = subprocess.run(["adb", *args], capture_output=True, text=True)
    assert not check or r.returncode == 0, (args, r.stdout, r.stderr)
    return r.stdout.strip()
def shell(command, check=True): return adb("shell", command, check=check)
def version(): return re.search(r"versionName=(\S+)", shell(f"dumpsys package {APP}"))[1]
def waiting(): return "Eco.apk" in shell(f"run-as {APP} ls cache/update", check=False)
def until(what, done, seconds=60):
    end = time.time() + seconds
    while not done():
        assert time.time() < end, f"{what}\n{screen()}\n{adb('logcat', '-d', '-t', '150', check=False)}"
        time.sleep(1)
    print("bien:", what, flush=True)
def screen():
    shell("uiautomator dump /sdcard/ui.xml", check=False)
    return shell("cat /sdcard/ui.xml", check=False)
def tap(*names):
    for node in re.findall(r"<node [^>]*>", screen()):
        if re.search(r'text="([^"]*)"', node)[1].lower() in names:
            a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
            shell(f"input tap {(a + c) // 2} {(b + d) // 2}")
            return True
    return False
def start(apk):
    adb("uninstall", APP, check=False)
    adb("install", "-t", old)
    mine = version()
    adb("push", apk, "/data/local/tmp/new.apk")
    shell("chmod 644 /data/local/tmp/new.apk")
    shell(f"run-as {APP} sh -c 'mkdir -p cache/update && cp /data/local/tmp/new.apk cache/update/Eco.apk'")
    return mine
def open_eco(): shell(f"am start -W -n {APP}/app.eco.MainActivity")

api = int(shell("getprop ro.build.version.sdk"))
shell("svc wifi disable; svc data disable")
print("Android API", api)

mine = start(other)
shell(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow")
open_eco()
until("la firmada por otro se tira", lambda: not waiting())
shell("input keyevent HOME"); time.sleep(15)
assert version() == mine

start(new)
shell(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow")
open_eco(); time.sleep(12)
assert version() == mine and waiting(), "it was installed while in use"
if api >= 31:
    shell("input keyevent HOME")
    until("se instala sola al dejar de usarla, sin tocar nada", lambda: version() != mine)
else:
    until("se toca Instalar", lambda: tap("install", "instalar"))
    until("Android pregunta una vez", lambda: tap("install", "update"))
    until("se instala", lambda: version() != mine)
print("de", mine, "a", version())
open_eco(); time.sleep(3)
assert shell(f"pidof {APP}"), "the new version does not open"
assert not waiting(), "what was installed is still there"
