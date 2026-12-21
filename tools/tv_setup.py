"""Installs Halo on a TV over ADB and switches its remote-button helper on or off. Python 3.8+, and adb on PATH.

    python tools/tv_setup.py install 192.168.1.60    install the APK you built, switch the helper on, open Halo
    python tools/tv_setup.py status  192.168.1.60    is Halo installed, is the helper on, which home screen is in front
    python tools/tv_setup.py off     192.168.1.60    switch the helper off: Home goes back to the TV's own home screen
    python tools/tv_setup.py remove  192.168.1.60    switch the helper off and uninstall Halo

It never disables or uninstalls anything but Halo, and it leaves the TV's other accessibility services as they are.
The TV needs ADB over the network: Developer options, then USB debugging (or Network debugging), and say yes to
this computer on the TV the first time.
"""
import pathlib
import subprocess
import sys
import time

APP = "local.halo"
HELPER = f"{APP}/.HomeKeyService"
HOME = f"{APP}/.HomeActivity"
APK = pathlib.Path(__file__).resolve().parent.parent / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"


def adb(serial, *args, check=True):
    done = subprocess.run(["adb", "-s", serial, *args], capture_output=True, text=True, timeout=120)
    if check and done.returncode != 0:
        sys.exit(f"adb {' '.join(args)} failed: {(done.stderr or done.stdout).strip()}")
    return done.stdout.strip()


def shell(serial, command):
    return adb(serial, "shell", command)


def helper(serial, on):
    current = shell(serial, "settings get secure enabled_accessibility_services")
    others = [s for s in current.split(":") if "/" in s and not s.startswith(APP + "/")]
    services = others + ([HELPER] if on else [])
    # Clearing first makes Android bind the helper again after Halo was updated.
    shell(serial, "settings put secure enabled_accessibility_services ''")
    if services:
        shell(serial, "settings put secure enabled_accessibility_services " + ":".join(services))
    shell(serial, f"settings put secure accessibility_enabled {1 if services else 0}")


def status(serial):
    installed = f"package:{APP}" in shell(serial, f"pm list packages {APP}").split()
    services = shell(serial, "settings get secure enabled_accessibility_services").split(":")
    front = shell(serial, "dumpsys activity activities | grep -m 1 mFocusedApp")
    print(f"Halo installed:  {'yes' if installed else 'no'}")
    print(f"Helper:          {'on' if HELPER in services else 'off'}")
    print(f"In front:        {front.split()[-2] if front else 'unknown'}")


def main():
    if len(sys.argv) != 3 or sys.argv[1] not in ("install", "status", "off", "remove"):
        sys.exit(__doc__)
    command, host = sys.argv[1], sys.argv[2]
    serial = host if ":" in host else f"{host}:5555"
    connected = subprocess.run(["adb", "connect", serial], capture_output=True, text=True, timeout=30).stdout
    if "connected" not in connected:
        sys.exit(f"Can't reach {serial}: {connected.strip()}\nIs network debugging on, and was this computer allowed?")
    if command == "install":
        if not APK.is_file():
            sys.exit(f"Build it first (see README): {APK} is not there.")
        print("Installing", APK.name)
        adb(serial, "install", "-r", str(APK))
        helper(serial, True)
        time.sleep(2)
        shell(serial, f"am start -n {HOME}")
        time.sleep(2)
        shell(serial, "input keyevent HOME")
        time.sleep(2)
        status(serial)
        print("\nNow press Home on the real remote: Halo should come up. If the TV asks which app to use for Home,"
              " choose Halo.")
    elif command == "status":
        status(serial)
    elif command == "off":
        helper(serial, False)
        shell(serial, "am force-stop " + APP)
        shell(serial, "input keyevent HOME")
        print("Helper off: Home opens the TV's own home screen again (unless you made Halo the default).")
    elif command == "remove":
        helper(serial, False)
        adb(serial, "uninstall", APP, check=False)
        shell(serial, "input keyevent HOME")
        print("Halo is uninstalled.")


if __name__ == "__main__":
    main()
