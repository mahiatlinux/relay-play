#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
if pkg-config --exists libavcodec libavdevice libavformat libswscale libavutil; then
    cc -Wall -O3 capture.c -o build/capture $(pkg-config --cflags --libs libavcodec libavdevice libavformat libswscale libavutil)
else
    # Ubuntu 26.04. Unpack the headers locally without changing system packages.
    mkdir -p build/sdk
    if [[ ! -f build/sdk/usr/include/x86_64-linux-gnu/libavdevice/avdevice.h ]];then
        (cd build/sdk && apt-get download libavcodec-dev libavutil-dev libavformat-dev libavdevice-dev libswscale-dev
        for pkg in *.deb;do dpkg-deb -x "$pkg" .;done)
    fi
    cc -Wall -O3 -Ibuild/sdk/usr/include/x86_64-linux-gnu capture.c -o build/capture \
        -l:libavcodec.so.62 -l:libavutil.so.60 -l:libavformat.so.62 -l:libavdevice.so.62 -l:libswscale.so.9
fi
