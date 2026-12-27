"""Проверка APK без установки на устройство."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import struct
import subprocess
import zipfile


def require(ok, message):
    if not ok:
        raise ValueError(message)


def verify(apk, sdk, release=False):
    tools = sdk / "build-tools" / "37.0.0"
    aapt = tools / ("aapt2.exe" if os.name == "nt" else "aapt2")
    java = Path(os.environ["JAVA_HOME"]) / "bin" / ("java.exe" if os.name == "nt" else "java")
    subprocess.run([java, "-jar", tools / "lib/apksigner.jar", "verify", apk], check=True)

    def dump(*args):
        return subprocess.check_output([aapt, "dump", *args], encoding="utf-8", errors="replace")

    badging = dump("badging", apk)
    manifest = dump("xmltree", apk, "--file", "AndroidManifest.xml")
    package = "dev.devfinds.steamcontainers.tv" + ("" if release else ".debug")
    if release:
        require("application-debuggable" not in badging, "Включена отладка")
    gradle = (Path(__file__).resolve().parents[1] / "android/app/build.gradle").read_text(encoding="utf-8")
    version, = re.findall(r'versionName\s+"([0-9.]+)"', gradle)
    code, = re.findall(r'versionCode\s*=\s*(\d+)', gradle)
    for marker in (f"package: name='{package}'", f"versionCode='{code}'", f"versionName='{version}'",
                   "application-label:'Steam Containers TV'", "minSdkVersion:'21'",
                   "leanback-launchable-activity: name='com.limelight.PcView'"):
        require(marker in badging, f"В APK нет ожидаемой записи {marker}")
    authorities = re.findall(r':authorities\([^)]+\)="([^"]+)"', manifest)
    require("android.permission.REQUEST_INSTALL_PACKAGES" in manifest, "Нет разрешения для установщика")
    require(f"poster.{package}" in authorities and f"{package}.updates" in authorities
            and all(package in a for a in authorities),
            f"Проверьте адреса поставщиков данных {authorities}")
    resources = dump("resources", apk)
    for attr, resource in (("banner", "drawable/sc_banner"), ("icon", "mipmap/sc_launcher")):
        match = re.search(rf':{attr}\([^)]+\)=@(0x[0-9a-fA-F]+)', manifest)
        require(match and re.search(rf'resource {match[1]} [^\n]*{resource}\b', resources),
                f"В манифесте не указан {resource}")
    with zipfile.ZipFile(apk) as archive:
        require(archive.testzip() is None, "Ошибка контрольной суммы ZIP")
        for abi in ("arm64-v8a", "armeabi-v7a", "x86", "x86_64"):
            with archive.open(f"lib/{abi}/libmoonlight-core.so") as lib:
                require(lib.read(4) == b"\x7fELF", f"Ошибка библиотеки {abi}")
        # В Release оптимизатор сокращает имена файлов внутри APK.
        path = re.search(r"drawable/sc_banner\s+\([^)]*\) \(file\) (res/[^\s]+\.png)", resources)
        require(path is not None, "В таблице ресурсов не найден файл баннера")
        banner = path.group(1)
        require(struct.unpack(">II", archive.read(banner)[16:24]) == (320, 180),
                "Неверный размер баннера ТВ")
    print(f"{apk.name}  {package}  SHA-256 {hashlib.sha256(apk.read_bytes()).hexdigest()}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--sdk", type=Path, default=os.environ.get("ANDROID_HOME"))
    parser.add_argument("--release", action="store_true")
    args = parser.parse_args()
    if not args.sdk or not os.environ.get("JAVA_HOME"):
        parser.error("Задайте JAVA_HOME и ANDROID_HOME либо передайте --sdk")
    verify(args.apk, args.sdk, args.release)
