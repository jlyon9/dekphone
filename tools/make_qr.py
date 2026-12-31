#!/usr/bin/env python3
"""Makes docs/qr.png, the code a parent scans during phone setup.

    tools/make_qr.py APK           verify the APK and write the QR code
    tools/make_qr.py APK --check   also confirm the published download is this APK

The code points at the latest GitHub release, so it only changes if the app ID,
the signing key or the address changes. Needs the Python package "qrcode[pil]".
"""
import base64, hashlib, json, os, re, subprocess, sys, urllib.request
from pathlib import Path

URL = "https://github.com/jlyon9/dekphone/releases/latest/download/dek.apk"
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
    args = sys.argv[1:]
    check = "--check" in args
    args = [a for a in args if a != "--check"]
    if len(args) != 1:
        sys.exit(__doc__)
    apk = Path(args[0])
    checksum = cert_checksum(apk)
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    print("APK SHA-256:         ", digest)
    print("Certificate checksum:", checksum)

    if check:
        with urllib.request.urlopen(URL, timeout=60) as r:
            if hashlib.sha256(r.read()).hexdigest() != digest:
                sys.exit("The published file is not this APK")
        print("The published download matches")

    import qrcode
    payload = json.dumps({
        P + "DEVICE_ADMIN_COMPONENT_NAME": ADMIN,
        P + "DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION": URL,
        P + "DEVICE_ADMIN_SIGNATURE_CHECKSUM": checksum,
        P + "LEAVE_ALL_SYSTEM_APPS_ENABLED": True,
    }, separators=(",", ":"))
    out = Path(__file__).resolve().parent.parent / "docs/qr.png"
    qrcode.make(payload).save(out)
    print("Wrote", out)
    print(payload)


main()
