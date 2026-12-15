#!/usr/bin/env python3
"""Пересборка унифицированного APK «Башенка» (local.towerprobe).

База — проверенная сборка 2.0.30 (s10e): предиктивная симуляция сброса,
ScheduledTap с микроскопической задержкой, CSV-диагностика и видео.
Единственное отличие от оригинала — допуск профиля захвата в
CaptureProfile.supportsSize: 0.025 -> 0.05. STANDARD-профиль (ratio
0.473611) тогда принимает и Xiaomi (1080/2340 = 0.4615), и Sony
(1096/2560 = 0.4281). Вся остальная логика побайтово одинакова на обоих
телефонах: захват масштабируется к канонической ширине 1080
(VideoGeometry.captureSize), жесты считаются по реальному размеру экрана
(MainActivity.captureBounds), физика не зависит от разрешения.

Патчится только литерал const-wide внутри supportsSize (опознаётся по
предшествующей инструкции move-result-wide v3). Остальные два литерала
0.025 в dex — физические пороги TrialController, их не трогаем.
После патча пересчитываются SHA-1 и Adler32 заголовка dex, APK
пересобирается без старых подписей, выравнивается и подписывается нашим
ключом (unified.keystore; при отсутствии создаётся).

Запуск:
    python3 build_unified_apk.py [путь_к_оригинальному_apk]
Результат: tower-unified-2.0.30.apk рядом со скриптом.
Установка на телефон (подпись отличается от авторской, поэтому сначала
удалить старое приложение):
    adb uninstall local.towerprobe
    adb install -g tower-unified-2.0.30.apk
"""
import hashlib
import shutil
import struct
import subprocess
import sys
import zipfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent
BUILD_TOOLS = Path.home() / "Android/Sdk/build-tools/36.0.0"
DEFAULT_SRC = Path.home() / (
    ".var/app/org.telegram.desktop/data/TelegramDesktop/tdata/temp_data/"
    "tower-android-s10e-v2.0.30.apk")
OUT = ROOT / "tower-unified-2.0.30.apk"
KEYSTORE = ROOT / "unified.keystore"
PASS = "unified123"


def patch_dex(dex: bytes) -> bytes:
    old = struct.pack("<d", 0.025)
    new = struct.pack("<d", 0.05)
    # move-result-wide v3 (0b03) + const-wide v0 (1800) + литерал 0.025
    marker = bytes.fromhex("0b031800") + old
    hits = []
    i = dex.find(marker)
    while i >= 0:
        hits.append(i + 4)
        i = dex.find(marker, i + 1)
    if len(hits) != 1:
        raise SystemExit(f"ожидался один литерал supportsSize, найдено {len(hits)}")
    off = hits[0]
    dex = dex[:off] + new + dex[off + 8:]
    dex = dex[:12] + hashlib.sha1(dex[32:]).digest() + dex[32:]
    checksum = zlib.adler32(dex[12:]) & 0xFFFFFFFF
    return dex[:8] + struct.pack("<I", checksum) + dex[12:]


def main():
    src = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_SRC
    work = ROOT / "build-unified.tmp"
    work.mkdir(exist_ok=True)
    with zipfile.ZipFile(src) as z:
        dex = patch_dex(z.read("classes.dex"))
        unsigned = work / "unsigned.apk"
        with zipfile.ZipFile(unsigned, "w", zipfile.ZIP_DEFLATED) as out:
            for item in z.infolist():
                n = item.filename
                if n.startswith("META-INF/") and (
                        n.endswith((".SF", ".RSA", ".DSA", ".EC"))
                        or n == "META-INF/MANIFEST.MF"):
                    continue
                out.writestr(item, dex if n == "classes.dex" else z.read(n))
    aligned = work / "aligned.apk"
    subprocess.run([str(BUILD_TOOLS / "zipalign"), "-p", "-f", "4",
                    str(unsigned), str(aligned)], check=True)
    if not KEYSTORE.exists():
        subprocess.run(["keytool", "-genkeypair", "-keystore", str(KEYSTORE),
                        "-alias", "unified", "-keyalg", "RSA", "-keysize", "2048",
                        "-validity", "10000", "-storepass", PASS, "-keypass", PASS,
                        "-dname", "CN=UniRus Lab, OU=competition, O=local, C=RU"],
                       check=True, capture_output=True)
    subprocess.run([str(BUILD_TOOLS / "apksigner"), "sign",
                    "--ks", str(KEYSTORE), "--ks-pass", f"pass:{PASS}",
                    "--key-pass", f"pass:{PASS}",
                    "--v1-signing-enabled", "true", "--v2-signing-enabled", "true",
                    "--v3-signing-enabled", "true",
                    "--out", str(OUT), str(aligned)], check=True)
    shutil.rmtree(work)
    print(f"готово: {OUT}")


if __name__ == "__main__":
    main()
