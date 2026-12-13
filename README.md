# Specter DIY Android Simulator

Android companion app for the [Specter DIY ESP32-P4 simulator](https://github.com/sandman21vs/specter-diy/). It runs the simulator in a WebView and connects Android NFC cards, selected PSBT files, and a USB-tethered bridge for Specter Desktop.

**[Download the latest APK](https://github.com/schnuartz-ai/specter-diy-android-simulator/releases/latest/download/specter-simulator-android.apk)** · [All releases](https://github.com/schnuartz-ai/specter-diy-android-simulator/releases)

> **Upgrade from v1.1.0:** v1.2.0 uses a new Android signing key because the test release's original private key is unavailable. Android cannot install it over v1.1.0. Uninstall v1.1.0 first, then install v1.2.0; uninstalling clears that app's local settings and WebView data.

> **Tailnet preview build:** The APK loads its simulator page from a private Tailnet host. The APK download is public, but the firmware preview is not. The phone needs Tailscale access to that host. A public app release will need a public simulator host configured in `android-nfc/ReaderActivity.java`.

## Install and start

1. Install [Tailscale for Android](https://play.google.com/store/apps/details?id=com.tailscale.ipn), sign in to a Tailnet that can reach the preview PC, and leave the VPN connected.
2. Download the APK from the link above. Open it and allow installation from that download source if Android asks.
3. Open **Specter Simulator**. The app loads the ESP32-P4 preview. If it stays blank, check the Tailscale connection and make sure the private preview host is running.
4. Use test keys and test transactions only. **Never enter a real recovery phrase.** This is a simulator, not secure hardware or a security audit.

## Choose and build firmware

1. Tap **Settings** in the app toolbar.
2. Paste a GitHub repository, branch, pull request, or commit URL. The default source is the [Specter DIY ESP32-P4 branch](https://github.com/sandman21vs/specter-diy/tree/esp32-p4-port).
3. Tap **Save and build**. The app submits the link to the same build service used by the web A/B simulator, then loads that build on Specter A. A saved link is reused the next time the app starts. Use **Use ESP32-P4 default** to clear the saved link and load the default again.

The build service accepts approved Specter DIY and Specter Playground repositories, with repository, `/tree/<branch>`, `/pull/<number>`, and `/commit/<full-SHA>` links. Builds require a connection to the configured preview host and can take several minutes.

The case is selected from the firmware build manifest. A build marked `board: esp32p4` shows the Specter 2 case; other builds use the Specter Shield case. Do not edit the case in the app.

## Use an NFC Java Card

1. Turn on NFC in Android settings.
2. On the firmware display, enable **Device settings → Communication → NFC card reader**.
3. Tap **NFC einschalten** in the app and hold a supported Specter Java Card with ISO-DEP/APDU support against the phone's NFC antenna.

The app uses Android's native NFC reader, so it does not need a browser Web NFC permission prompt. The simulator supports the Specter MemoryCard APDU flow. This does not make every NDEF ring or Java Card applet compatible.

## Use a microSD card for PSBTs

1. Open **SD & USB → Open PSBT from SD card** in the app.
2. Select a PSBT file on the microSD card in Android's document picker. If the phone has no card slot, use a USB-C card reader.
3. Open the file in the Specter simulator, review the transaction, and sign only with a test key.
4. Open **SD & USB → Save PSBT to SD card**, select the signed PSBT, and save it to the microSD card.

Android grants the app access only to files selected in the document picker. PSBT files are limited to 1 MiB.

## Connect Specter Desktop over USB (Windows)

USB tethering and the PC bridge are required. Android USB accessory mode is not used.

1. Connect the phone to the PC with a data cable and enable **USB tethering** on the phone.
2. Download `Specter-USB-Bridge.exe` from the [latest release](https://github.com/schnuartz-ai/specter-diy-android-simulator/releases/latest). Run `ipconfig` and find the IPv4 address of the PC's USB tethering adapter.
3. In PowerShell, run `.\Specter-USB-Bridge.exe 192.168.42.1` from the download folder. Replace the example address with the PC's USB tethering address. The bridge prints a one-time pairing code. Do not share that code.
4. On the firmware display, enable **Device settings → Communication → USB communication**. Then open **SD & USB → Connect USB cable** in the Android app and enter the PC address and code.
5. In Specter Desktop, choose **Add device → Specter-DIY → Get via USB**. Import test keys only. Review and approve any PSBT on the phone.

The bridge accepts the phone on the private USB-tethering address and exposes Specter Desktop's local HWI port at `127.0.0.1:8789`. Press `Ctrl+C` to stop the bridge.

**Release 1.2.0 test status:** Android installation and USB key import in Specter Desktop were verified. A complete USB PSBT-signing round trip was not completed for this release. Treat cable signing as experimental; never use real keys or funds.

## Troubleshooting

- **The simulator preview is blank:** Connect Tailscale and check that the private preview host is running.
- **The GitHub build is rejected:** Use an approved Specter fork and a clean GitHub repository, branch, pull-request, or full commit URL.
- **USB disconnects:** Enable USB tethering, use the PC's USB-adapter address, enter the current one-time code, and keep the app open.
- **The phone cannot read the card:** The phone must have NFC hardware and NFC must be enabled in Android settings.
- **A PSBT is not listed:** Select it again in Android's document picker. Only `.psbt` files up to 1 MiB are supported.

## Source code and builds

- `android-nfc/ReaderActivity.java` and `CableConnection.java`: Android app and local transport.
- `android-nfc/nfc-page.js`: web host integration for NFC, SD, and USB.
- `android-nfc/usb-bridge.go`: source for the Windows USB bridge.
- `android-nfc/build.ps1`: Android APK and bridge build script.

The APK does not contain a firmware build. It loads the selected build from the configured preview host. The WebAssembly simulator and its build service are in the [try-clavastack repository](https://github.com/schnuartz-ai/try-clavastack).

Release signing keys must never be committed to this repository. Back up the private release keystore securely; all Android updates must use the same signing key.
