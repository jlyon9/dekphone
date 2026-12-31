#!/usr/bin/env bash
# Creates your release signing key outside the repo. Never overwrites an existing one.
# Back up the whole folder. Without it you can't publish updates, and the QR code stops working.
set -euo pipefail
umask 077
dir="$HOME/.config/dekphone"
[ -e "$dir/release.p12" ] && { echo "Key already exists in $dir"; exit 0; }
mkdir -p "$dir"
python3 -c 'import secrets; print(secrets.token_hex(24))' > "$dir/pass.txt"
keytool -genkeypair -storetype PKCS12 -keystore "$dir/release.p12" -alias release \
  -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=dek" -storepass:file "$dir/pass.txt"
echo "Key created in $dir"
