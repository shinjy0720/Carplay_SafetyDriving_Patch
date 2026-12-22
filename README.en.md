[한국어](README.md) · **English**

# MINI CarPlay safe-driving patch (CarPlay guidance voice patcher)

On BMW NBT EVO ID6 head units, **CarPlay navigation gives no voice when it runs without a destination (safe-driving mode)**. This app fixes it by changing one instruction (4 bytes) in the `Connectivity` executable (Android and Windows PC). From the phone or PC it connects to the head unit over SSH and goes through diagnose → back up → patch → verify → swap → reboot, and can restore the original.

Three ways to connect:

| Way | You need |
| --- | --- |
| Wired | USB-Ethernet adapter + OBD-ENET cable |
| **Wireless** | **Wi-Fi OBD (ENET) adapter** |
| Default network | type the head unit's IP |

> ⚠️ **Risk**: this changes a head-unit executable; a mistake can stop it from booting. Everything is at your own risk and may affect the car's warranty. The original method was confirmed on **one BMW F33 LCI, wired only**; **the Wi-Fi OBD adapter path has no record of a car test.** Opening SSH is not covered.

## Sources and licence

- The patch method: **PirouetteFlip**, [bmw-evo-id6-carplay-no-destination-voice](https://github.com/PirouetteFlip/bmw-evo-id6-carplay-no-destination-voice) — CC BY-NC-SA 4.0
- Screen flow inspired by: CarPlay safe-driving voice patcher v1.2.2 (CopyLeft)
- This project: [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/). Non-commercial use only, with attribution, and changed versions shared under the same terms.
- SSH library: [mwiede/jsch](https://github.com/mwiede/jsch) (BSD-style licence)

## Download

From [Releases](https://github.com/shinjy0720/Carplay_SafetyDriving_Patch/releases):

- **Android**: the APK in `app-android-v3.1.…`. The first time you have to allow "install unknown apps".
- **PC (Windows)**: the zip in `app-pc-v3.1.…` — unpack it into a writable folder and run the exe.

Once installed, the app tells you about the next version (see "App updates" below).
The same patch is also in the [MINI Custom App Installer](https://github.com/shinjy0720/MINI-Custom-App-Installer) (NBT Evo, 'CarPlay safe driving').
The app's screens are in Korean.

## How to use

1. **1 Connect**: tick the two checks, choose how to connect, enter the account and password and press **connect** (leave the IP empty to search).
2. **2 Diagnose**: Connectivity (about 7.5 MB) is copied to the phone to check its SHA-256 and the patch position. If it is the original, it is saved as a backup in the app folder. Use **export backup** to keep another copy, e.g. in Downloads.
3. **3 Patch**: choose whether to back up to USB, then **apply patch**.
4. **4 Finish**: **check patch status**, then reboot while parked (your usual tool's reboot command, or hold the volume button). Start CarPlay navigation without a destination and listen for the voice; also check music, calls and the factory navigation.
5. If something is wrong, restore from **restore / tools**: the in-car backup (`Connectivity.orig`), the app's backup, or a file you choose.

### Wireless (Wi-Fi OBD adapter)

- Plug the adapter into the OBD port, switch on the ignition (ACC), and **connect the phone to the adapter's Wi-Fi first**. If "no internet" appears, choose **stay connected**.
- The app binds its socket to the Wi-Fi network, so the connection does not go out over LTE/5G even with mobile data on.
- The search covers the phone's Wi-Fi range and `169.254.199.0/24`. If the adapter's manual gives the car-side range, add it under **extra search range** (e.g. `192.168.16.`).
- **Adapters differ in whether they pass the head unit's SSH (port 22) through.** If the search finds no host answering SSH, that adapter will not work; use a cable.
- While working, the screen is kept on, Wi-Fi power saving is held off (Wi-Fi lock) and a foreground service keeps the connection. Keep the phone in the car.

## Safety

- If the file is not the original confirmed by the source (SHA-256 `17a31d3c…6641d5f`), it warns and asks again. If the pattern is found more than once or not at all, it does not patch.
- The real file is not touched first: a copy in RAM (`/dev/shmem`) is patched, then **the whole copy is fetched to the phone and its SHA-256 compared**. If it differs, the patched file made on the phone is sent directly and checked again.
- If an existing `Connectivity.orig` differs from the current original (maybe a backup from older firmware), it is not overwritten and the app stops.
- The swap runs as **one script**. With `trap '' HUP` it finishes on the head unit even if the connection drops, and leaves its result code in `/dev/shmem/t_swap_rc`. After reconnecting, **check patch status** shows the result.
- After the swap the new file's full hash is checked; if it differs, `Connectivity.orig` is put back automatically.
- Before a reboot the live file is checked to be an intact original or patched file; otherwise the reboot is blocked.

## What was tested

- The patch idea and the bytes and offsets are the source's.
- The app's diagnose, patch, swap and restore logic was checked by automatic tests on a fake head-unit file tree (same paths, size and pattern): exactly 4 bytes change, `.orig` / USB backups match, the direct-send path when `print` is missing, stopping when another `.orig` exists, refusing an already patched file, restoring from `.orig` and from a phone file.
- **It was not tested on a real head unit or a real Wi-Fi OBD adapter.** A real SSH server's ciphers or shell may make connecting or commands fail. Then keep the log with **copy log**.

## Project layout

```
app/src/main/java/com/evo6/carplayvoice/
  core/Patch.java      patch constants, file analysis, parsing `sed -n l` output (no Android)
  core/HuShell.java    SSH commands, file get / put
  core/Engine.java     diagnose, patch, swap, restore steps
  NetTools.java        wired / Wi-Fi network choice, host search
  MainActivity.java    the screen
  KeepAliveService.java keeps the phone awake while working
desktop/                      Windows PC program (desktop/README.md)
.github/workflows/build.yml   APK build and release (build only on a pull request)
.github/workflows/desktop.yml PC build and release
```

### Building it yourself

- Put a signing key in the repo secrets (`SIGNING_KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`) to sign every build with the same key. Without it a temporary debug key is used, updates cannot be installed over it and no release is published.
- Making a key: `keytool -genkeypair -v -keystore release.jks -alias carplay -keyalg RSA -keysize 2048 -validity 10000`, then `base64 -w0 release.jks`. Never commit `release.jks`; keep it safe.

## App updates

Every push to main publishes public releases — Android `app-android-v3.1.<number>-<build>` (APK, only with the fixed signing key), PC `app-pc-v3.1.<number>-<build>` (Windows zip). Only the latest 3 of each are kept. They are public, so **no login** is needed.

- **Android**: on start the app checks and shows "update now" at the top. It downloads the APK, checks its SHA-256 and that it is a higher version of this app (package name, version code), then opens Android's installer. The first time, allow "install unknown apps" for this app. You can also check from the "↺ restore / tools" tab.
- **PC**: on start it checks and shows "update now". It downloads and checks the zip, unpacks it, and when the program closes a batch file copies the new files over and starts it again. Works only when run from the installed exe (unpack it into a writable folder).
- This works from the version that has it (older versions need one manual install).
