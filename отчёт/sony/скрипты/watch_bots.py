#!/usr/bin/env python3
"""Дозор: боты на Sony и Xiaomi должны быть запущены всегда.

Вызывается планировщиком каждые пару минут. Если процесс умер (обрыв USB,
сбой) — перезапускает его. Перезапуск самой партии остаётся ручным: бот
ждёт новую партию и подхватывает её сам.

Режимы устройства (поле mode в DEVICES):
  player — ручной запуск «Общага — игрок» на телефоне без дозора;
  adb   — наш процесс obshaga-tower (максимальная точность, человеческий
          слой на Sony);
  probe — приложение «Башенка» local.towerprobe (захват экрана + жесты);
          дозор перезапускает его сеансы через probe_ctl.start.

Пауза дозора: создайте файл /tmp/opencode/bots-watch.pause (например, на
время пересборки/отладки) и удалите его после работ. Пауза по одному
устройству: /tmp/opencode/sony-watch.pause или /tmp/opencode/xiaomi-watch.pause.
"""
import os
import subprocess
import sys
import time
from datetime import datetime
from pathlib import Path

import probe_ctl

ROOT = Path(__file__).resolve().parent
ADB = Path(os.environ.get("ADB", Path.home() / "Android/Sdk/platform-tools/adb"))
NAME = "obshaga-tower"
REMOTE_LOG = f"/data/local/tmp/{NAME}.log"
PAUSE = Path("/tmp/opencode/bots-watch.pause")
WATCH_LOG = Path("/tmp/opencode/bots-watch.log")
DEVICES = [
    {"serial": "QV78072P8G", "name": "Sony", "goal": 1151735, "lead": 98,
     "mode": "probe"},
    {"serial": "yl4dwwvo7taeaiee", "name": "Xiaomi", "goal": 1201085, "lead": 96,
     "mode": "player"},
]


def log(message):
    line = f"{datetime.now():%Y-%m-%d %H:%M:%S} {message}"
    print(line, flush=True)
    try:
        with WATCH_LOG.open("a", encoding="utf-8") as out:
            out.write(line + "\n")
    except OSError:
        pass


def adb(serial, *args, timeout=20, check=True):
    result = subprocess.run([str(ADB), "-s", serial, *args],
                            capture_output=True, text=True, timeout=timeout)
    if check and result.returncode:
        raise RuntimeError(result.stderr.strip() or "adb error")
    return result


def online_serials():
    result = subprocess.run([str(ADB), "devices"], capture_output=True,
                            text=True, timeout=15)
    serials = set()
    for line in result.stdout.splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2 and parts[1] == "device":
            serials.add(parts[0])
    return serials


def pid(serial):
    return adb(serial, "shell", f"pidof {NAME} || true").stdout.strip()


def start_bot(device):
    env = dict(os.environ, ANDROID_SERIAL=device["serial"])
    result = subprocess.run([sys.executable, str(ROOT / "run_detached.py"),
                             "--no-follow", "--goal", str(device["goal"]),
                             "--lead", str(device["lead"])],
                            capture_output=True, text=True, timeout=180, env=env)
    if result.returncode:
        raise RuntimeError((result.stderr or result.stdout).strip())


def watch(device, online):
    serial, name = device["serial"], device["name"]
    if device.get("mode") == "player":
        return
    if Path(f"/tmp/opencode/{name.lower()}-watch.pause").exists():
        return  # устройство на ручном обслуживании (эксперимент, отладка)
    if serial not in online:
        return  # кабель отошёл: ждём подключения, ничего не трогаем
    if device.get("mode") == "probe":
        try:
            if probe_ctl.alive(serial):
                return  # сеанс приложения жив
            log(f"{name}: сеанс приложения не жив — перезапускаю.")
            if probe_ctl.start(serial):
                log(f"{name}: сеанс приложения снова жив.")
            else:
                log(f"{name}: не удалось запустить сеанс приложения "
                    "(партия не видна или нужна ручная помощь).")
        except (RuntimeError, subprocess.SubprocessError, OSError) as error:
            log(f"{name}: ошибка перезапуска приложения: {error}")
        return
    if pid(serial):
        return  # бот жив
    if probe_ctl.alive(serial):
        log(f"{name}: играет приложение Башенка — ADB-бот не запускаю (конфликт).")
        return
    tail = adb(serial, "shell", f"tail -6 {REMOTE_LOG} 2>/dev/null || true").stdout
    goal_mark = Path(f"/tmp/opencode/{name.lower()}-goal-reached")
    if "Цель достигнута" in tail:
        if not goal_mark.exists():
            goal_mark.touch()
            log(f"{name}: цель {device['goal']} достигнута — бот не перезапускается. "
                "Завершите партию вручную.")
        return
    goal_mark.unlink(missing_ok=True)
    log(f"{name}: бот не запущен — перезапускаю.")
    try:
        start_bot(device)
        time.sleep(5)
        if pid(serial):
            log(f"{name}: бот снова работает.")
            return
        # Самая частая причина мгновенной смерти — Telegram не на переднем плане.
        tail = adb(serial, "shell", f"tail -6 {REMOTE_LOG} 2>/dev/null || true").stdout
        if "На переднем плане нет Telegram" in tail:
            log(f"{name}: Telegram не на переднем плане — открываю его и пробую ещё раз.")
            adb(serial, "shell", "monkey -p org.telegram.messenger "
                                 "-c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true")
            time.sleep(4)
            start_bot(device)
            time.sleep(5)
            if pid(serial):
                log(f"{name}: бот снова работает (Telegram открыт).")
                return
        log(f"{name}: не удалось запустить бота. Журнал:\n{tail.strip()}")
    except (RuntimeError, subprocess.SubprocessError, OSError) as error:
        log(f"{name}: ошибка перезапуска: {error}")


def main():
    if PAUSE.exists():
        return
    online = online_serials()
    for device in DEVICES:
        watch(device, online)


if __name__ == "__main__":
    main()
