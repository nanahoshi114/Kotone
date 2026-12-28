#!/usr/bin/env python3
"""Build or install the isolated Kotone QA 1.8 app. Never target the daily package."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parent
OUTPUT = ROOT / "build/qa18"
APK = OUTPUT / "Kotone-QA-1.8.apk"
STAMP = OUTPUT / "build.sha256"
QA = "com.nanahoshi.audioplayer.qa18"
LABEL = "Kotone QA 1.8"
INPUTS = ("app/src/main", "gradle", "gradlew", "gradle.properties",
          "build.gradle.kts", "settings.gradle.kts", "app/build.gradle.kts")


def sdk_path():
    local = ROOT / "local.properties"
    if local.is_file():
        for line in local.read_text().splitlines():
            if line.startswith("sdk.dir="):
                return Path(line.split("=", 1)[1])
    return Path(os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
                or Path.home() / "Library/Android/sdk")


def output(*args):
    return subprocess.check_output(args, text=True).strip()


def fingerprint(root):
    digest = hashlib.sha256()
    for name in INPUTS:
        path = root / name
        for f in sorted(path.rglob("*")) if path.is_dir() else [path]:
            if f.is_file():
                digest.update(str(f.relative_to(root)).encode() + b"\0")
                digest.update(hashlib.sha256(f.read_bytes()).digest())
    return digest.hexdigest()


def replace_once(path, original, replacement):
    text = path.read_text()
    if text.count(original) != 1:
        sys.exit(f"QA 配置不匹配，已停止：{path.name}")
    path.write_text(text.replace(original, replacement))


def verify(apk, sdk):
    tools = sorted((sdk / "build-tools").glob("*/aapt"))
    if not tools:
        sys.exit("找不到 aapt，请检查 Android SDK Build-Tools。")
    info = output(tools[-1], "dump", "badging", apk)
    if not (info.startswith(f"package: name='{QA}' ")
            and f"application-label:'{LABEL}'" in info.splitlines()
            and "application-debuggable" in info.splitlines()):
        sys.exit("拒绝安装：不是独立的 Kotone QA 1.8 调试包。")
    return hashlib.sha256(apk.read_bytes()).hexdigest()


def build(sdk, source_hash):
    print("正在从当前源码的独立副本构建 QA 包…", flush=True)
    OUTPUT.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=OUTPUT) as tmp:
        work = Path(tmp)
        for name in INPUTS:
            src = ROOT / name
            (shutil.copytree if src.is_dir() else shutil.copy2)(src, work / name)
        if fingerprint(work) != source_hash:
            sys.exit("复制期间源码发生变化，请重新运行。")
        (work / "local.properties").write_text(f"sdk.dir={sdk}\n")
        replace_once(work / "app/build.gradle.kts",
                     'applicationId = "com.nanahoshi.audioplayer"', f'applicationId = "{QA}"')
        replace_once(work / "app/src/main/res/values/strings.xml",
                     '<string name="app_name">Kotone</string>',
                     f'<string name="app_name">{LABEL}</string>')
        subprocess.run(["./gradlew", ":app:assembleDebug", "--no-configuration-cache",
                        "--offline", "--max-workers=2",
                        "-Dorg.gradle.jvmargs=-Xmx4096m -Dfile.encoding=UTF-8"],
                       cwd=work, check=True)
        built = work / "app/build/outputs/apk/debug/app-debug.apk"
        checksum = verify(built, sdk)
        built.replace(APK)
        STAMP.write_text(f"{source_hash} {checksum}\n")


def install(sdk, checksum):
    adb = sdk / "platform-tools/adb"
    # Ask adb itself to select a single USB transport, then pin its serial.
    try:
        serial = output(adb, "-d", "get-serialno")
    except subprocess.CalledProcessError:
        sys.exit("请用 USB 仅连接一台手机，解锁并允许 USB 调试，然后重试。")
    if not serial or serial == "unknown":
        sys.exit("无法确定 USB 设备，未安装。")
    target = [adb, "-s", serial]
    if output(*target, "shell", "getprop", "ro.product.model") != "RMX5010":
        sys.exit("目标不是 RMX5010，未安装。")
    print(f"将安装或更新 {LABEL}（{QA}），保留原 QA 数据，不覆盖日常版。")
    if input("确认安装到 RMX5010？[y/N] ").strip().lower() != "y":
        print("已取消。")
        return
    if hashlib.sha256(APK.read_bytes()).hexdigest() != checksum:
        sys.exit("安装包发生变化，未安装。")
    subprocess.run([*target, "install", "-r", "--user", "current", APK], check=True)
    print(f"安装完成。请在手机上打开「{LABEL}」进行验收。")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--build-only", action="store_true", help="仅重新构建，不访问设备")
    mode.add_argument("--check", action="store_true", help="仅校验本地安装包，不访问设备")
    args = parser.parse_args()
    sdk = sdk_path()
    source_hash = fingerprint(ROOT)
    stamp = STAMP.read_text().split() if STAMP.exists() else []
    if not APK.is_file() or len(stamp) != 2 or stamp[0] != source_hash or args.build_only:
        if args.check:
            sys.exit("没有与当前源码匹配的 QA 包，请先运行 --build-only。")
        build(sdk, source_hash)
        stamp = STAMP.read_text().split()
    checksum = verify(APK, sdk)
    if stamp != [source_hash, checksum]:
        sys.exit("安装包校验失败，请使用 --build-only 重新构建。")
    print(f"{APK}\n{QA}\nSHA-256: {checksum}")
    if not (args.build_only or args.check):
        install(sdk, checksum)


if __name__ == "__main__":
    try:
        main()
    except (KeyboardInterrupt, EOFError):
        sys.exit("已中断。")
    except (OSError, subprocess.CalledProcessError) as error:
        sys.exit(f"执行失败：{error}。请检查上面的错误；不要卸载日常版本。")
