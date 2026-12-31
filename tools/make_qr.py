#!/usr/bin/env python3
"""Makes the QR codes for Dek.

    tools/make_qr.py APK               docs/qr.png, sets up a phone with the latest release
    tools/make_qr.py APK --tag v0.1.0  out/setup-qr.png and out/download-qr.png for that release

Add --check to confirm that the published download is the same APK.
Needs the Python package "qrcode[pil]".
"""
import argparse, base64, hashlib, json, os, re, subprocess, sys, urllib.request
from pathlib import Path

URL = "https://github.com/jlyon9/dekphone/releases/latest/download/dek.apk"
TAG_URL = "https://github.com/jlyon9/dekphone/releases/download/{}/dek.apk"
ROOT = Path(__file__).resolve().parent.parent
ADMIN = "io.github.jlyon9.dekphone/io.github.jlyon9.dekphone.AdminReceiver"
P = "android.app.extra.PROVISIONING_"


def cert_checksum(apk):
    sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / "Android/Sdk"))
    out = subprocess.run(
        [sdk / "build-tools/35.0.0/apksigner", "verify", "--print-certs", apk],
        check=True, capture_output=True, text=True).stdout
    certs = set(re.findall(r"certificate SHA-256 digest: ([0-9a-f]{64})", out))
    if len(certs) != 1:
        sys.exit(f"Expected one signing certificate, found {len(certs)}")
    return base64.urlsafe_b64encode(bytes.fromhex(certs.pop())).decode().rstrip("=")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--tag")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    apk = args.apk
    url = TAG_URL.format(args.tag) if args.tag else URL
    out = ROOT / ("out/setup-qr.png" if args.tag else "docs/qr.png")

    checksum = cert_checksum(apk)
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    print("APK SHA-256:         ", digest)
    print("Certificate checksum:", checksum)

    if args.check:
        with urllib.request.urlopen(url, timeout=60) as r:
            if hashlib.sha256(r.read()).hexdigest() != digest:
                sys.exit("The published file is not this APK")
        print("The published download matches")

    import qrcode
    payload = json.dumps({
        P + "DEVICE_ADMIN_COMPONENT_NAME": ADMIN,
        P + "DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION": url,
        P + "DEVICE_ADMIN_SIGNATURE_CHECKSUM": checksum,
        P + "LEAVE_ALL_SYSTEM_APPS_ENABLED": True,
    }, separators=(",", ":"))
    out.parent.mkdir(exist_ok=True)
    qrcode.make(payload).save(out)
    print("Wrote", out)
    if args.tag:
        qrcode.make(url).save(out.with_name("download-qr.png"))
        print("Wrote", out.with_name("download-qr.png"))
    print(payload)


main()
