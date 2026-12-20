#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if command -v apt-get >/dev/null; then
    sudo apt-get install python3 python3-gi gir1.2-gtk-4.0 python3-cryptography python3-qrcode \
        x11-utils libxtst6 ffmpeg pipewire-bin
fi
/usr/bin/python3 -c 'import sys, cryptography, qrcode, gi; assert sys.version_info >= (3,11), "Python 3.11 or newer is required"'
./install-shortcut.sh
exec /usr/bin/python3 desktop.py
