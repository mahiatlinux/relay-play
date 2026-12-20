# Relay

Stream the game supported by **VODKA and similar Xbox launchers** from your PC to Android.

Relay sends the game window and audio over your local network and sends touch or controller input back to the PC. The launcher needs to support keyboard and mouse controls.

**Android is the only mobile client.** The game, launcher and saves stay on your Windows or Linux PC. Relay includes no games or launchers. It is independent of Microsoft, Xbox and VODKA.

![Relay on Android with a paired PC, Connect button and seven quick control layouts](docs/screenshots/connected.png)

[Download Relay](https://github.com/mahiatlinux/relay-play/releases/latest) · [Pair your phone](#pair-your-phone) · [Controls](#controls) · [Picture and speed](#picture-and-speed)

## Get started

Download **two files** from the [latest release](https://github.com/mahiatlinux/relay-play/releases/latest). Choose the host for your PC and the Android APK.

| Device | Download | First launch |
| --- | --- | --- |
| Windows 11 x64 | `Relay-…-windows-x64.zip` | Extract the whole ZIP. Open **Relay Host.exe** and keep the window open. Select **Get FFmpeg** if prompted. |
| Linux x64 | `Relay-…-linux-x64.tar.gz` | Extract the archive somewhere permanent. In the Relay folder run `./install-linux.sh`. Open **Relay Host** from Applications next time. |
| Android 10 or later | `Relay-…-android.apk` | Open the APK on your phone, allow installation from that source if prompted, then open **Relay**. |

### Pair your phone

1. Connect both devices to the same local network. The PC can use Ethernet. On Windows, allow Relay on your private network when prompted.
2. Launch the game on your PC and enable keyboard controls in the launcher. Keep the game window visible.
3. In **Relay Host**, choose your game under **Stream window**. Click **Refresh** if you just launched it. On Android, tap **Scan QR code** and allow camera access. If you already have a saved PC, tap **Pair another PC** first.
4. Scan the square in Relay Host. Put the game in the foreground and lift your fingers once to enable input. Pairing, layout selection and play all use landscape orientation.

| On the PC | On Android |
| :---: | :---: |
| <img src="docs/screenshots/relay-host.png" width="310" alt="Relay Host on Linux with the window picker and QR code"> | <img src="docs/screenshots/pair.png" width="580" alt="The Android pairing screen with Scan QR code selected as the main action"> |

Scan the code on your own PC. The screenshots show example PC details and an inactive QR code. Each real code works once and expires in five minutes. Click **New code** to replace it.

<details>
<summary><strong>Pair without a camera</strong></summary>

On the PC, expand **Enter a code instead** below the QR code. On Android, tap **Enter code manually**. Enter the displayed PC address and all 32 characters, then tap **Pair and play**. Keep the pairing code private.

| Find the code on your PC | Enter it on your phone |
| :---: | :---: |
| <img src="docs/screenshots/relay-manual.png" width="310" alt="Relay Host showing an inactive example pairing code"> | <img src="docs/screenshots/pair-manual.png" width="580" alt="Android manual pairing with fields for the PC address and pairing code"> |

</details>

**Next time**, start the host and game, then tap **Connect** on the phone. One phone can play at a time. Disconnecting leaves the game running. On Linux, closing the pairing window leaves the host running until you choose **Stop host** or sign out.

## Choose what to stream

The **Stream window** menu on your PC lists visible windows by title and application. Choose the actual game window, even if you launched it from another program. **Refresh** updates the list. The picker includes windows at least 320 × 180 pixels. Linux supports X11 and XWayland windows only.

- Select a different window during play to switch video, audio and input. The phone reconnects automatically. **Pause sharing** stops the stream while keeping the pairing.
- Relay remembers your selection locally. If you close the selected window, restore or reopen the game, then select it again. Windows from the same app can share audio because audio is captured by process.
- **Automatic** follows VODKA by default. Set `RELAY_GAME_EXE` for a different automatic target. A manually selected window takes precedence.
- Only the chosen app name is shown on the paired phone's home screen. The full list stays on the host. Keep private content out of the selected window.

## Controls

Tap one of the seven layouts under **Quick controls**. The gear button opens **Stream settings** for connection, quality, picture and audio. In game, **swipe the layout name** to switch immediately or **tap it** to choose any of the seven layouts. Android Back opens the session panel. Pick any layout there to resume immediately. Changing layouts and opening settings leave the game running. Use the Menu button to pause in games that support it.

| Switch layouts during play | Adjust touch controls |
| :---: | :---: |
| ![Session with all seven layouts, movement editing and the option to hide buttons](docs/screenshots/session.png) | ![Touch settings for size, opacity, look speed, haptics and live statistics](docs/screenshots/touch.png) |

| Layout | How to play |
| --- | --- |
| On foot | Left stick moves. Push past the top edge for sprint. Swipe open space to look. Hold the crosshair to aim or the bullet to fire. Both support dragging. Wheel and shield send LB and RB. The right buttons send jump, run, reload, enter, crouch and look behind. |
| Drive | Steer left and right. Hold the tall pedal for gas, wide pedal for reverse or brake, and circled P for handbrake. Lights, horn, aim, fire, view behind and exit are separate. |
| Flight | Stick controls throttle and roll. Top buttons yaw. Dive and Climb adjust pitch. Gear, exit, aim and fire are separate. |
| Gamepad | Both sticks, D-pad, ABXY, both stick clicks, triggers, bumpers, View and Menu. Check and cross send Enter and Backspace for menus. An Android gamepad can also send these controls in any layout. |
| Extra keys | Throw, switch shoulder, dive, focus, previous and next weapon, run, use, aim, fire, confirm and back. |
| Triggers | Hold half LT or half RT, then adjust with the corresponding minus and plus. Hold Alt with the pressure keys for interactions that require it. |
| PC tools | F5 on-foot override, F6 cursor lock, F7 camera, F8 auto-center, F9 performance, F10 settings, aim sensitivity, Delete, Enter, Backspace and Tab. |

Use **Move controls** to reposition buttons per layout. You can also adjust button size, opacity, haptics and swipe sensitivity. When controls are hidden, tap the top center or use Android Back to restore them.

The [action map](android/assets/controls.txt) translates the controls to keyboard and mouse input. Sticks use directional keys, triggers use button presses, and swiping sends relative mouse movement. Launcher bindings can change how these actions behave. Keyboard and mouse input pauses when the game loses focus.

## Picture and speed

| Stream settings | Quality presets |
| :---: | :---: |
| ![Stream settings on the home screen](docs/screenshots/settings.png) | ![Quality options from 540p at 30 fps through 1080p at 60 fps](docs/screenshots/quality.png) |

During play, use Android Back and tap **Stream** to [change settings without ending the session](docs/screenshots/session-stream.png). The frame rate and timing in these screenshots come from one Wi-Fi session and will vary by setup.

- **Fit entire game** preserves the image, with bars where the phone and game have different proportions. **Zoom to fill screen** crops the edges to fill a wider screen.
- The default target is 1080p at 60 fps and 18 Mbps. Actual frame rate depends on the PC, network and phone. For stutter, try 720p at 60 fps, a wired PC and 5 or 6 GHz Wi-Fi near your access point. Use **Stats** to see decoder output rate and timing.
- The host tries available H.264 hardware encoders, including NVIDIA NVENC, AMD AMF, Intel Quick Sync, Linux VAAPI and Vulkan Video. It moves on if a backend fails and falls back to CPU encoding with x264. Available options depend on FFmpeg, hardware and drivers.
- Wi-Fi video uses encrypted UDP with loss recovery. If UDP is unavailable, video falls back to the TLS connection used by audio and input. The optional Linux NVENC helper also responds to packet loss with refresh frames and bitrate adjustments.
- For a wired connection, use an authorized Android debugging connection, run `adb reverse tcp:47964 tcp:47964`, then select **USB first** on the phone. Repeat the command after reconnecting the cable.

## Host requirements

**Windows** uses [Windows Graphics Capture](https://ffmpeg.org/ffmpeg-filters.html#gfxcapture) or [GDI window capture](https://ffmpeg.org/ffmpeg-devices.html#gdigrab), with [process loopback audio](https://learn.microsoft.com/en-us/samples/microsoft/windows-classic-samples/applicationloopbackaudio-sample/). The host looks for `ffmpeg.exe` beside the EXE, in its local app data or on PATH. **Get FFmpeg** downloads a separate [Gyan Windows build](https://www.gyan.dev/ffmpeg/builds/) and verifies the archive against the bundled SHA-256 digest. For offline setup, place a compatible FFmpeg binary beside Relay Host.exe. Logs are in `%LOCALAPPDATA%\Relay\host.log`.

**Linux** targets an X11 or XWayland game window with PipeWire stereo audio and a systemd user session. The installer uses apt on Debian and Ubuntu. On other distributions install Python 3.11+, PyGObject with GTK 4, python-qrcode, cryptography, FFmpeg with x11grab, xwininfo, xprop, libXtst, pw-dump, pw-record and pw-link first. The optional native helper uses Ubuntu 24.04 FFmpeg libraries. If versions differ, the CLI handles streaming. Run `./build-host.sh` with a C compiler, pkg-config and FFmpeg development headers to rebuild it locally. Run `./relay status` for service logs and `./relay stop` to stop the host.

**Launcher settings** use `RELAY_GAME_EXE` for the automatic target executable or Linux X11 window instance. Set `RELAY_BINDINGS` to an absolute path to a VODKA-style `bindings.ini` for custom assignments. For VODKA, Linux also looks for `../xbox-fun-game/bindings.ini`. A different launcher may need its own keyboard configuration or audio routing. A native Xbox console connection and iOS are unsupported.

## Connection help

| Symptom | What to do |
| --- | --- |
| QR code disappeared | Choose **New code**, or use **Connect** if this phone already paired. |
| PC appears offline | Check the address and network, disable guest isolation and allow TCP and UDP port 47964 on the private LAN. Restart the host and pair again if the PC address changed. |
| Waiting for game | Restore the game window and click **Refresh** in Relay Host. Choose the game window, then focus it. |
| Controls are inactive | Focus the game, release held touches and try again. On Windows, run both apps at the same privilege level. |
| Video works without audio | Unmute Relay, start game audio and reconnect. Check that the target process is producing sound. Linux matches the selected process to stereo PipeWire outputs. If another process owns the audio, the stream may be silent. |

Use a trusted LAN and keep port 47964 off the public internet. Pairing saves a certificate fingerprint and device token. To revoke all phones, stop Relay Host and remove `device.key` and any pending `pair` file from `%LOCALAPPDATA%\Relay` or `~/.config/relay-play`. Restart and pair again.

## Build and release

- **Android** uses JDK 21, Android SDK platform 36, build-tools 36.0.0, curl and zip. Run `./build.sh` to produce a development APK. The script verifies the ZXing dependency. Development and release builds use separate app IDs and save their own pairings.
- **Windows** uses Python 3.13 and Visual Studio C++ Build Tools with the Windows SDK. Install `requirements.txt` and PyInstaller 6, then run `./windows/package.ps1 -Version 1.4.0` in PowerShell.
- **Linux** uses `./package-linux.sh 1.4.0` with the build dependencies listed above.
- **GitHub Actions** builds all three files and SHA-256 checksums. Run [Release](https://github.com/mahiatlinux/relay-play/actions/workflows/release.yml) on main with a version such as `1.4.0`. Select the draft option to stage the files in Releases. Pushing a tag such as `v1.4.1` also prepares a draft. Publishing is manual.
- Signed builds require `ANDROID_KEYSTORE_B64` (a base64-encoded PKCS#12 keystore with one key) and `ANDROID_STORE_PASSWORD` in repository secrets. Keep an offline backup of the signing key and password for updates. Versions use numeric major, minor and patch components, with minor and patch limited to 0–99.

## License

Relay is available under the [MIT License](LICENSE). Third-party components retain their own licenses. The APK includes [notices](android/assets/licenses) for Manrope, Feather, the adapted Masha interface components and ZXing. FFmpeg is installed separately.

The encoder and transport decisions draw on [NVIDIA’s interactive streaming guidance](https://docs.nvidia.com/video-technologies/video-codec-sdk/13.1/ffmpeg-with-nvidia-gpu/), [Sunshine’s error correction settings](https://docs.lizardbyte.dev/projects/sunshine/master/md_docs_2configuration.html), [Moonlight’s frame pacing notes](https://github.com/moonlight-stream/moonlight-docs/wiki/Frequently-Asked-Questions), [its frame recovery logic](https://github.com/moonlight-stream/moonlight-common-c/blob/master/src/ControlStream.c) and [Android’s low latency decoder mode](https://developer.android.com/reference/android/media/MediaFormat#KEY_LOW_LATENCY).
