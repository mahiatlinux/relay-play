#!/bin/bash
set -eu
cd "$(dirname "$0")"
mkdir -p "$HOME/.local/share/applications"
cat > "$HOME/.local/share/applications/io.masher.RelayHost.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=Relay Host
Comment=Pair your phone and stream your game
Exec=/usr/bin/python3 "$PWD/desktop.py"
Icon=$PWD/relay.svg
Terminal=false
Categories=Game;
StartupNotify=true
EOF
