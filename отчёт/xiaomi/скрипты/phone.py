"""USB screen stream and optional touch input via the scrcpy 5.1 protocol."""

import hashlib
import os
from pathlib import Path
import secrets
import shutil
import socket
import struct
import subprocess
import time
from contextlib import contextmanager, ExitStack
from urllib.request import urlopen

import av


VERSION = "5.1"
SHA256 = "7adb82c9634e015df3b34d7eef44a2a0fde4cd2a5d302a886e438e47f15c1739"
SERVER = f"scrcpy-server-v{VERSION}"


def server_file():
    path = Path(__file__).parent / ".cache" / SERVER
    if not path.exists():
        path.parent.mkdir(exist_ok=True)
        url = f"https://github.com/Genymobile/scrcpy/releases/download/v{VERSION}/{SERVER}"
        with urlopen(url, timeout=20) as response:
            data = response.read(2_000_000)
        if hashlib.sha256(data).hexdigest() != SHA256:
            raise RuntimeError("Не совпала контрольная сумма загруженного scrcpy.")
        path.write_bytes(data)
    if hashlib.sha256(path.read_bytes()).hexdigest() != SHA256:
        raise RuntimeError(f"Повреждён {path}. Удалите его и повторите запуск.")
    return path


def adb_command():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    adb = shutil.which("adb") or Path(sdk or Path.home() / "Android/Sdk") / "platform-tools/adb"
    if not Path(adb).is_file():
        raise RuntimeError("Установите Android SDK Platform-Tools и добавьте adb в PATH.")
    serial = os.environ.get("ANDROID_SERIAL")
    return [str(adb), "-s", serial] if serial else [str(adb), "-d"]


def adb(*args, check=True):
    result = subprocess.run([*adb_command(), *args], capture_output=True, timeout=8)
    if check and result.returncode:
        raise RuntimeError(result.stderr.decode(errors="replace").strip() or "Ошибка ADB")
    return result.stdout.decode(errors="replace").strip()


def foreground():
    # Only return the focused application's package, never window contents.
    focus = adb("shell", "dumpsys window displays | grep 'mCurrentFocus='", check=False)
    for word in focus.split():
        if "/" in word:
            return word.split("/", 1)[0]
    return ""


def read_exact(stream, size):
    data = stream.read(size)
    if len(data) != size:
        raise ConnectionError("Видеопоток с телефона прерван.")
    return data


def frames(stream):
    """Yield (capture time in seconds, RGB image), one decoded image per PTS."""
    if read_exact(stream, 4) != b"h264":
        raise RuntimeError("Телефон не запустил H.264.")
    decoder = av.CodecContext.create("h264", "r")
    decoder.thread_count = 1
    config = b""
    size = None
    while True:
        header, length = struct.unpack(">QI", read_exact(stream, 12))
        if header >> 63:
            if size is not None:
                raise RuntimeError("Изменились параметры экрана. Запустите заново.")
            size = (header & 0xFFFFFFFF, length)
            continue
        if not 0 < length <= 16_000_000:
            raise RuntimeError("Некорректный размер видеопакета.")
        payload = read_exact(stream, length)
        if header & (1 << 62):
            config = payload
            continue
        packet = av.Packet(config + payload)
        config = b""
        packet.pts = header & ((1 << 61) - 1)
        for frame in decoder.decode(packet):
            if (frame.width, frame.height) != size:
                raise RuntimeError("Изменился размер кадра.")
            yield frame.pts / 1e6, frame.to_ndarray(format="rgb24")


def tap(control, width, height, x, y, duration):
    if control is None or not (0 < x < width and 0 < y < height):
        raise ValueError("Касание недоступно.")

    def send(action, pressure):
        control.sendall(struct.pack(">BBqiiHHHII", 2, action, -2, x, y,
                                    width, height, pressure, 0, 0))

    send(0, 65535)
    try:
        time.sleep(duration)
    finally:
        send(1, 0)


def stop_process(process):
    try:
        process.wait(timeout=1)
    except subprocess.TimeoutExpired:
        process.terminate()
        process.wait(timeout=2)


@contextmanager
def mirror(*, control=False):
    """One private ADB reverse tunnel. No audio, clipboard or persistent install."""
    scid = f"{secrets.randbits(31):08x}"
    remote = f"/data/local/tmp/obshaga-{scid}.jar"
    endpoint = f"localabstract:scrcpy_{scid}"
    with ExitStack() as stack:
        listener = stack.enter_context(socket.socket())
        listener.bind(("127.0.0.1", 0))
        listener.listen(2)
        listener.settimeout(10)
        adb("push", str(server_file()), remote)
        stack.callback(adb, "shell", "rm", "-f", remote, check=False)
        adb("reverse", endpoint, f"tcp:{listener.getsockname()[1]}")
        stack.callback(adb, "reverse", "--remove", endpoint, check=False)
        process = subprocess.Popen([
            *adb_command(), "shell", f"CLASSPATH={remote}", "app_process", "/",
            "com.genymobile.scrcpy.Server", VERSION, f"scid={scid}",
            "audio=false", "power_on=false", "clipboard_autosync=false",
            "send_device_meta=false", "cleanup=false", "log_level=warn",
            "max_size=1280", "max_fps=60", f"control={str(control).lower()}",
        ])
        stack.callback(stop_process, process)
        video = stack.enter_context(listener.accept()[0])
        video.settimeout(4)
        touch = None
        if control:
            touch = stack.enter_context(listener.accept()[0])
            touch.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            touch.settimeout(1)
        stream = stack.enter_context(video.makefile("rb"))
        yield frames(stream), touch
