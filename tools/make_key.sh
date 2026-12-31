#!/usr/bin/env bash
# Creates a signing key in ~/.config/dekphone, unless there already is one.
# Back up that folder. You need the same key to publish updates.
set -euo pipefail
umask 077
dir="$HOME/.config/dekphone"
[ -e "$dir/release.p12" ] && { echo "Key already exists in $dir"; exit 0; }
mkdir -p "$dir"
python3 -c 'import secrets; print(secrets.token_hex(24))' > "$dir/pass.txt"
keytool -genkeypair -storetype PKCS12 -keystore "$dir/release.p12" -alias release \
  -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=dek" -storepass:file "$dir/pass.txt"
echo "Key created in $dir"
