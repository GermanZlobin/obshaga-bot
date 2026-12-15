#!/usr/bin/env python3
"""Управление приложением «Башенка» (local.towerprobe) на телефонах через ADB.

Приложение играет само захватом экрана (MediaProjection) и accessibility-
жестами. Сеанс автоигры завершается сам при конце партии, выходе из Telegram
или сбое службы тапов — перезапуск делается этой же командой start.

Важно: не открывайте лаунчер Telegram (monkey/am start) во время сеанса —
он показывает список чатов, игра уходит с переднего плана и сеанс умирает
(«Выход из Telegram»). Приложение само возвращает игру после запуска.

Команды:
    python3 probe_ctl.py status [serial|all]
    python3 probe_ctl.py start  [serial|all]
    python3 probe_ctl.py stop   [serial|all]
"""
import os
import subprocess
import sys
import time
from pathlib import Path

ADB = Path(os.environ.get("ADB", Path.home() / "Android/Sdk/platform-tools/adb"))
PKG = "local.towerprobe"
CAPTURE_MARK = "Башенка · захват экрана"
DEVICES = {
    "QV78072P8G": "Sony",
    "yl4dwwvo7taeaiee": "Xiaomi",
}
# Кнопка «Запустить автоигру» в MainActivity (проверено uiautomator/скриншотом).
START_BUTTON = {
    "QV78072P8G": (548, 560),
    "yl4dwwvo7taeaiee": (540, 646),
}
# Кнопка «Начать» в системном диалоге захвата. На Xiaomi диалог подтверждает
# сама служба тапов приложения, поэтому там координаты не нужны.
CONSENT_BUTTON = {
    "QV78072P8G": (889, 1505),
}


def adb(serial, *args, timeout=30):
    result = subprocess.run([str(ADB), "-s", serial, *args],
                            capture_output=True, text=True, timeout=timeout)
    if result.returncode:
        raise RuntimeError(result.stderr.strip() or "adb error")
    return result.stdout


def shell(serial, command, timeout=30):
    return adb(serial, "shell", command, timeout=timeout)


def alive(serial):
    """Живой сеанс = уведомление foreground-службы захвата экрана."""
    out = shell(serial, "dumpsys notification --noredact | grep -c '%s' || true"
                % CAPTURE_MARK)
    return out.strip().isdigit() and int(out.strip()) > 0


def focus(serial):
    out = shell(serial, "dumpsys window | grep mCurrentFocus || true")
    lines = [l for l in out.splitlines() if "null" not in l]
    return lines[-1] if lines else ""


def app_foreground(serial):
    if PKG not in focus(serial):
        shell(serial, "am start -n %s/.MainActivity >/dev/null 2>&1 || true" % PKG)
        time.sleep(2)
    if PKG not in focus(serial):
        # MIUI не выводит приложение поверх другого без HOME.
        shell(serial, "input keyevent KEYCODE_HOME")
        time.sleep(1)
        shell(serial, "monkey -p %s -c android.intent.category.LAUNCHER 1 "
                      ">/dev/null 2>&1 || true" % PKG)
        time.sleep(2)
    return PKG in focus(serial)


def start(serial):
    if alive(serial):
        return True
    if not app_foreground(serial):
        return False
    time.sleep(1)
    if alive(serial):  # сеанс успел начаться сам, пока открывали приложение
        return True
    x, y = START_BUTTON[serial]
    shell(serial, "input tap %d %d" % (x, y))
    for _ in range(20):
        time.sleep(1)
        if alive(serial):
            return True
        if "MediaProjectionPermissionActivity" in focus(serial):
            if serial in CONSENT_BUTTON:
                cx, cy = CONSENT_BUTTON[serial]
                shell(serial, "input tap %d %d" % (cx, cy))
            else:
                time.sleep(3)  # Xiaomi: служба тапов подтверждает диалог сама
    time.sleep(3)
    return alive(serial)


def stop(serial):
    """Сеанс завершается с сохранением CSV при уходе игры с переднего плана."""
    if alive(serial):
        app_foreground(serial)
        time.sleep(3)
    shell(serial, "am force-stop %s" % PKG)
    return not alive(serial)


def main():
    args = sys.argv[1:]
    if not args or args[0] not in ("status", "start", "stop"):
        print(__doc__)
        return 1
    action = args[0]
    targets = args[1:] or ["all"]
    serials = list(DEVICES) if "all" in targets else targets
    for serial in serials:
        name = DEVICES.get(serial, serial)
        if action == "status":
            print(f"{name}: сеанс {'жив' if alive(serial) else 'не запущен'}")
        elif action == "start":
            ok = start(serial)
            print(f"{name}: сеанс {'жив' if ok else 'НЕ ЗАПУСТИЛСЯ'}")
        elif action == "stop":
            ok = stop(serial)
            print(f"{name}: остановлен" if ok else f"{name}: не удалось остановить")
    return 0


if __name__ == "__main__":
    sys.exit(main())
