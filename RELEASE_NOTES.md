# Specter Android Simulator 1.2.0

- Upgrade from v1.1.0 requires uninstalling the old test APK before installing v1.2.0. The old signing key is unavailable, and uninstalling clears local app data.
- Added app settings for a GitHub firmware source link.
- The app uses the web A/B simulator's existing build service and reloads the selected revision.
- Saved firmware links are applied again when the app starts.
- ESP32-P4 firmware metadata selects the Specter 2 case in the simulator.
- Updated APK version to 1.2.0 and fixed Android SDK root discovery in the build script.
- Updated all project documentation and app UI strings to English.
- Verified: release APK signature and Android build. Previously verified: Android installation and USB key import in Specter Desktop.
- Not verified in this release: a complete USB PSBT-signing round trip.
