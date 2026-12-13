# Specter DIY Android-Simulator

Android-Begleit-App für den ESP32-P4-Simulator von [Specter DIY](https://github.com/sandman21vs/specter-diy/). Sie zeigt die laufende Firmware im Handy und verbindet sie mit Android-NFC, ausgewählten PSBT-Dateien und einem USB-Tethering-Bridge für Specter Desktop.

**[APK herunterladen](https://github.com/schnuartz-ai/specter-diy-android-simulator/releases/latest/download/specter-simulator-android.apk)** · [Alle Releases](https://github.com/schnuartz-ai/specter-diy-android-simulator/releases)

> **Tailnet-Testbuild:** Die APK lädt die A/B-Vorschau von einem privaten Tailnet-Host. Der Download ist öffentlich, die Vorschau bleibt privat. Ohne Tailscale-Zugang zum Host lädt die App keine Firmware. Für eine öffentliche Live-Version muss `ORIGIN` in `android-nfc/ReaderActivity.java` auf den öffentlichen Host geändert und die APK neu gebaut werden.

## Schnellstart

1. Installiere [Tailscale für Android](https://play.google.com/store/apps/details?id=com.tailscale.ipn), melde das Handy in einem Tailnet mit Zugriff auf den Vorschau-PC an und lasse die VPN-Verbindung aktiv.
2. Lade die APK über den Link oben herunter. Öffne sie und erlaube Android bei Bedarf einmalig die Installation aus dieser Downloadquelle.
3. Starte **Specter Simulator**. Die App öffnet die ESP32-P4-Vorschau. Bleibt die Seite leer, prüfe zuerst Tailscale und ob der private Vorschau-Host läuft.
4. Nutze ausschließlich Testschlüssel und Test-PSBTs. **Gib niemals eine echte Wiederherstellungsphrase ein.** Das ist ein Simulator, keine Hardware-Wallet und keine Sicherheitsprüfung.

## NFC-Java-Card

1. Aktiviere NFC in den Android-Einstellungen.
2. Aktiviere im Firmware-Display **Device settings → Communication → NFC card reader**.
3. Tippe in der App auf **NFC einschalten** und halte eine unterstützte Specter-Java-Card mit ISO-DEP/APDU an die NFC-Antenne des Handys.

Die App nutzt den nativen Android-NFC-Leser; eine Web-NFC-Berechtigungsabfrage ist dafür nicht nötig. Unterstützt wird der Specter-MemoryCard-APDU-Ablauf. Ein beliebiger NDEF-Ring oder jede beliebige Java-Card ist damit nicht automatisch kompatibel.

## PSBT von einer microSD-Karte

1. Öffne in der App **SD und Kabel → PSBT von SD-Karte öffnen**.
2. Wähle im Android-Dateidialog die PSBT-Datei auf der microSD-Karte aus. Bei Handys ohne SD-Steckplatz funktioniert ein USB-C-Kartenleser.
3. Öffne die Datei im Specter-Simulator, prüfe die Transaktion und signiere sie nur mit einem Testschlüssel.
4. Öffne **SD und Kabel → PSBT auf SD-Karte speichern**, wähle die Datei und speichere die signierte PSBT auf der microSD-Karte.

Android gibt der App nur Zugriff auf die Dateien, die du im Dateidialog auswählst. Die Dateigröße ist auf 1 MiB begrenzt.

## Kabelverbindung zu Specter Desktop (Windows)

Für die Verbindung werden USB-Tethering am Handy und die Bridge auf dem PC gebraucht. Android-USB-Accessory-Modus wird nicht verwendet.

1. Verbinde Handy und PC mit einem Datenkabel und aktiviere auf dem Handy **USB-Tethering**.
2. Lade `Specter-USB-Bridge.exe` aus dem [aktuellen Release](https://github.com/schnuartz-ai/specter-diy-android-simulator/releases/latest) herunter. Ermittle mit `ipconfig` die IPv4-Adresse des USB-Tethering-Adapters am PC.
3. Starte in PowerShell im Download-Ordner `.\Specter-USB-Bridge.exe <IPv4-Adresse>`. Das Programm zeigt einen einmaligen Verbindungscode an. Teile diesen Code nicht.
4. Aktiviere im Firmware-Display **Device settings → Communication → USB communication** und öffne danach in der App **SD und Kabel → Kabelverbindung herstellen**. Trage dort PC-Adresse und Code ein.
5. In Specter Desktop **Add device → Specter-DIY → Get via USB** wählen. Importiere nur Testschlüssel. Für einen PSBT-Test muss die Transaktion am Handy geprüft und bestätigt werden.

Die Bridge lauscht für das Handy auf der privaten USB-Tethering-Adresse und stellt Specter Desktops lokalen HWI-Port `127.0.0.1:8789` bereit. Mit `Ctrl+C` wird sie beendet.

**Teststatus dieses Releases:** Die APK wurde auf Android installiert und Specter Desktop konnte die öffentlichen Geräteschlüssel per USB einlesen. Ein vollständiger PSBT-Signatur-Rundlauf wurde in diesem Release-Lauf nicht abgeschlossen; die Kabelsignatur bleibt daher experimentell. Keine echten Schlüssel oder Guthaben verwenden.

## Fehlerbehebung

- **Vorschau nicht erreichbar:** Tailscale-VPN aktivieren und prüfen, ob der private Vorschau-Host läuft.
- **Kabel getrennt:** USB-Tethering aktivieren, die Adresse des richtigen USB-Adapters verwenden und den aktuell angezeigten Code erneut eingeben. Die App während des Vorgangs geöffnet lassen.
- **Kein NFC-Leser:** Das Handy muss NFC-Hardware haben; NFC muss in Android eingeschaltet sein.
- **SD-Datei wird nicht gefunden:** Im Android-Dateidialog den Speicherort neu auswählen. Nur `.psbt`-Dateien bis 1 MiB werden importiert.

## Quellcode

- `android-nfc/ReaderActivity.java`, `CableConnection.java`: Android-App und lokale Transportschicht.
- `android-nfc/nfc-page.js`: Host-Seitenintegration für NFC, SD und USB im A/B-Simulator.
- `android-nfc/usb-bridge.go`: Quellcode der Windows-Bridge.
- `android-nfc/build.ps1`: APK- und Bridge-Buildskript.

Die APK enthält keinen Simulator-Firmware-Build; sie lädt die laufende Vorschau vom konfigurierten Tailnet-Host. Die Web-Simulator-Implementierung liegt im [try-clavastack-Projekt](https://github.com/schnuartz-ai/try-clavastack).


