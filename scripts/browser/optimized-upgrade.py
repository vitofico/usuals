"""Offline R8 smoke test for device-ci's fresh, dedicated hosted emulator."""
import hashlib
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET


PACKAGE = "io.theficos.usuals"
SERIAL = "emulator-5554"
APK = Path("app/build/outputs/apk/release/app-release-unsigned.apk")


def run(*args):
    return subprocess.check_output(args, timeout=90, text=True).strip()


def adb(*args):
    return run("adb", "-s", SERIAL, *args)


def shell(*args):
    return adb("shell", *args)


def launch():
    shell("am", "start", "-W", "-n", PACKAGE + "/.MainActivity")


def locate(label, tap=False):
    end = time.monotonic() + 40
    while time.monotonic() < end:
        # Keep UI dumps off disk and out of the report.
        text = adb("exec-out", "uiautomator", "dump", "/dev/tty")
        if "<hierarchy" in text and "</hierarchy>" in text:
            tree = ET.fromstring(text[text.index("<hierarchy"):text.index("</hierarchy>") + len("</hierarchy>")])
            for node in tree.iter("node"):
                if node.get("package") != PACKAGE or node.get("enabled") != "true":
                    continue
                if label not in (node.get("text"), node.get("content-desc")):
                    continue
                x, y, right, bottom = map(int, re.findall(r"\d+", node.attrib["bounds"]))
                if right > x and bottom > y:
                    if tap:
                        shell("input", "tap", str((x + right) // 2), str((y + bottom) // 2))
                    return
        time.sleep(0.35)
    raise RuntimeError(f"Missing expected control {label}")


def main():
    if (os.getenv("GITHUB_ACTIONS"), os.getenv("RUNNER_ENVIRONMENT"), os.getenv("RUNNER_OS"),
            os.getenv("ADB_SERIAL")) != ("true", "github-hosted", "Linux", SERIAL):
        raise SystemExit("Requires the disposable device-ci hosted emulator")
    if shell("getprop", "ro.kernel.qemu") != "1" or shell("pm", "list", "packages", PACKAGE):
        raise SystemExit("Expected an empty emulator")
    shell("cmd", "connectivity", "airplane-mode", "enable")
    shell("svc", "wifi", "disable")
    if shell("settings", "get", "global", "airplane_mode_on") != "1":
        raise SystemExit("Offline mode unavailable")

    sdk = Path(os.environ["ANDROID_HOME"]) / "build-tools"
    signer = max(p for p in sdk.glob("*/apksigner") if re.fullmatch(r"[0-9]+[.][0-9]+[.][0-9]+", p.parent.name))
    with tempfile.TemporaryDirectory(dir=os.environ["RUNNER_TEMP"]) as temporary:
        root = Path(temporary)
        # One disposable Android debug identity for these two otherwise unsigned APKs.
        key = root / "debug.jks"
        run("keytool", "-genkeypair", "-noprompt", "-keystore", key, "-alias", "androiddebugkey",
            "-storepass", "android", "-keypass", "android", "-keyalg", "RSA", "-validity", "2",
            "-dname", "CN=Android Debug,O=Android,C=US")
        for stage, source in [("base", Path("qa-base") / APK), ("candidate", APK)]:
            digest = hashlib.sha256(source.read_bytes()).hexdigest()
            print(f"{stage} unsigned SHA-256 {digest}", flush=True)
            signed = root / (stage + ".apk")
            run(signer, "sign", "--ks", key, "--ks-pass", "pass:android", "--out", signed, source)
            run(signer, "verify", signed)
            if "Success" not in adb("install", "-r", signed):
                raise SystemExit(f"Could not install {stage}")
            launch()
            if stage == "base":
                locate("Start my list", tap=True)
                locate("Add items", tap=True)
                locate("Items to add", tap=True)
                shell("input", "text", "Milk")
                locate("Add", tap=True)
                # The first tap above the keyboard dismisses capture.
                locate("Milk", tap=True)
                locate("Add items")
                locate("Milk", tap=True)
            locate("Finish shop (1)")
            shell("am", "force-stop", PACKAGE)
        launch()
        locate("Finish shop (1)", tap=True)
        locate("Saved 1 item as a shop.")
        locate("Undo", tap=True)
        locate("Finish shop (1)")
        locate("1 checked off", tap=True)
        locate("Milk")
        print("Offline optimized upgrade, restart, finish and undo passed.")


if __name__ == "__main__":
    main()
