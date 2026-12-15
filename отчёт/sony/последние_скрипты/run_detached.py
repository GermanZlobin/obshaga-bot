#!/usr/bin/env python3
"""Запустить бота отдельным процессом на телефоне и следить за журналом.

Бот выживает при обрыве USB, потому что работает как независимый процесс
(setsid + nohup) с выводом в файл на телефоне. По USB только читаем журнал.
"""
import os
import argparse
import subprocess
import sys
import time
from pathlib import Path

SDK = Path(os.environ.get("ANDROID_HOME", Path.home() / "Android/Sdk"))
ADB = Path(os.environ.get("ADB", SDK / "platform-tools/adb"))
JAR = Path(__file__).resolve().parent / ".cache/obshaga.jar"


def adb(*args, timeout=12, check=True):
    serial = os.environ.get("ANDROID_SERIAL")
    selector = ["-s", serial] if serial else ["-d"]
    result = subprocess.run([str(ADB), *selector, *args], capture_output=True,
                            text=True, timeout=timeout)
    if check and result.returncode:
        raise RuntimeError(result.stderr.strip() or "adb error")
    return result


ROOT = JAR.parents[1]
NAME = "obshaga-tower"
REMOTE = f"/data/local/tmp/{NAME}.jar"
LOG = f"/data/local/tmp/{NAME}.log"


def running():
    return bool(adb("shell", f"pidof {NAME} || true").stdout.strip())


def monitor():
    seen = 0
    disconnected = False
    while True:
        try:
            active = running()
            text = adb("shell", f"tail -n +{seen+1} {LOG}").stdout
        except (RuntimeError, subprocess.TimeoutExpired):
            if not disconnected:
                print("[usb] Жду подключения для чтения журнала…", flush=True)
            disconnected = True
            time.sleep(3)
            continue
        disconnected = False
        for line in text.splitlines(keepends=True):
            if active and not line.endswith("\n"):
                break
            print(line.rstrip()[:120], flush=True)
            seen += 1
        if not active:
            print("[done] Процесс завершён.")
            return
        time.sleep(3)


def launch(args):
    if not JAR.exists() or any(src.stat().st_mtime > JAR.stat().st_mtime
                               for src in [ROOT / "build.sh", *ROOT.glob("*.java")]):
        subprocess.run([ROOT / "build.sh"], check=True)
    adb("push", str(JAR), REMOTE)
    adb("shell", f"CLASSPATH={REMOTE} setsid nohup app_process / --nice-name={NAME} "
                 f"Tower {' '.join(args)} </dev/null >{LOG} 2>&1 &")
    time.sleep(1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--stop", action="store_true")
    mode.add_argument("--follow", action="store_true")
    mode.add_argument("--no-follow", action="store_true",
                      help="запустить и выйти, не читая журнал (для дозора)")
    parser.add_argument("--goal", type=int)
    parser.add_argument("--taps", type=int)
    parser.add_argument("--lead", type=int)
    opts = parser.parse_args()
    args = []
    for key, low, high in [("goal", 1, 9999999), ("taps", 1, 2147483647), ("lead", 35, 180)]:
        value = getattr(opts, key)
        if value is not None:
            if opts.stop or opts.follow or not low <= value <= high:
                parser.error(f"--{key}: только при запуске, диапазон {low}–{high}")
            args.extend([f"--{key}", str(value)])
    if opts.stop:
        if running():
            adb("shell", f"kill $(pidof {NAME})")
            print("Отправлена команда остановки.")
        else:
            print("Бот не запущен.")
        return
    if opts.follow:
        adb("shell", f"test -f {LOG}")
        return monitor()
    if running():
        sys.exit("Бот уже запущен. Используйте --follow или --stop.")
    if not opts.goal and not opts.taps:
        args.extend(["--taps", "3000"])
    launch(args)
    if opts.no_follow:
        print("Бот запущен.")
        return
    monitor()


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("Монитор отключён. Для остановки на телефоне: python3 run_detached.py --stop")
    except (RuntimeError, subprocess.SubprocessError, OSError) as error:
        sys.exit(str(error))
