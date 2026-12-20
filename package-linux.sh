#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${1:?Provide a version}"
python3 -m py_compile host.py controls.py encoders.py wireless.py desktop.py
./build-host.sh
mkdir -p dist
package=$(mktemp -d)
trap 'rm -rf "$package"' EXIT
dest="$package/Relay"
mkdir -p "$dest"/{android/assets,build}
cp README.md LICENSE relay relay.svg install-linux.sh install-shortcut.sh host.py desktop.py \
    controls.py sources.py encoders.py wireless.py capture.c build-host.sh "$dest/"
cp android/assets/controls.txt "$dest/android/assets/"
cp build/capture "$dest/build/"
tar -C "$package" -czf "dist/Relay-$1-linux-x64.tar.gz" Relay
