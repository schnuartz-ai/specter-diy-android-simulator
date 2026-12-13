
param(
    [Parameter(Mandatory)][string]$Sdk,
    [Parameter(Mandatory)][string]$KeyStore
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$platform = Join-Path $Sdk 'android-35/android.jar'
$tools = Join-Path $Sdk 'android-15'
$output = Join-Path $root '.browser-work/android-nfc'
$classes = Join-Path $output 'classes'
$dex = Join-Path $output 'dex'
New-Item -ItemType Directory -Force $output,$classes,$dex | Out-Null
Push-Location $output
try {
    javac -encoding UTF-8 --release 8 -classpath $platform -d $classes (Get-ChildItem $PSScriptRoot -Filter '*.java').FullName
    if ($LASTEXITCODE) { throw 'javac failed' }
    & "$tools/d8.bat" --lib $platform --min-api 23 --output $dex (Get-ChildItem $classes -Filter '*.class' -Recurse).FullName
    if ($LASTEXITCODE) { throw 'd8 failed' }
    & "$tools/aapt2.exe" link -I $platform --manifest "$PSScriptRoot/AndroidManifest.xml" -o base.apk
    if ($LASTEXITCODE) { throw 'aapt2 failed' }
    @'
from zipfile import ZipFile
with ZipFile("base.apk") as base, ZipFile("unsigned.apk", "w") as out:
    for item in base.infolist():
        out.writestr(item, base.read(item))
    out.write("dex/classes.dex", "classes.dex")
'@ | python -
    if ($LASTEXITCODE) { throw 'DEX packaging failed' }
    & "$tools/zipalign.exe" -f 4 unsigned.apk aligned.apk
    if ($LASTEXITCODE) { throw 'zipalign failed' }
    & "$tools/apksigner.bat" sign --ks $KeyStore --ks-pass env:SPECTER_ANDROID_STORE_PASS --out specter-nfc.apk aligned.apk
    if ($LASTEXITCODE) { throw 'APK signing failed' }
    & "$tools/apksigner.bat" verify --verbose specter-nfc.apk
    if ($LASTEXITCODE) { throw 'APK signature verification failed' }
    go build -trimpath -o Specter-USB-Bridge.exe "$PSScriptRoot/usb-bridge.go"
    if ($LASTEXITCODE) { throw 'Windows bridge build failed' }
} finally {
    Pop-Location
}

