
param(
    [Parameter(Mandatory)][string]$Sdk,
    [Parameter(Mandatory)][string]$KeyStore
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$sdkRoot = (Resolve-Path -LiteralPath $Sdk).Path
$platforms = Join-Path $sdkRoot 'platforms'
$buildTools = Join-Path $sdkRoot 'build-tools'
if (Test-Path -LiteralPath $platforms) {
    $platformDir = Get-ChildItem -LiteralPath $platforms -Directory |
        Where-Object { $_.Name -match '^android-\d+$' } |
        Sort-Object { [int]($_.Name -replace '^android-', '') } -Descending |
        Select-Object -First 1
    if (-not $platformDir) { throw "No Android SDK platform found under $platforms" }
    $platform = Join-Path $platformDir.FullName 'android.jar'
} else {
    $platform = Join-Path $sdkRoot 'android-35/android.jar'
    $buildTools = Join-Path $sdkRoot 'android-15'
}
if (Test-Path -LiteralPath (Join-Path $sdkRoot 'build-tools')) {
    $toolsDir = Get-ChildItem -LiteralPath $buildTools -Directory |
        Sort-Object { [version]$_.Name } -Descending |
        Select-Object -First 1
    if (-not $toolsDir) { throw "No Android build-tools found under $buildTools" }
    $tools = $toolsDir.FullName
} else {
    $tools = $buildTools
}
if (-not (Test-Path -LiteralPath $platform)) { throw "Android platform not found: $platform" }
$output = Join-Path $root '.browser-work/android-nfc'
$classes = Join-Path $output 'classes'
$dex = Join-Path $output 'dex'
New-Item -ItemType Directory -Force $output,$classes,$dex | Out-Null
Push-Location $output
try {
    javac -encoding UTF-8 --release 8 -classpath $platform -d $classes (Get-ChildItem $PSScriptRoot -Filter '*.java').FullName
    if ($LASTEXITCODE) { throw 'javac failed' }
    & (Join-Path $tools 'd8.bat') --lib $platform --min-api 23 --output $dex (Get-ChildItem $classes -Filter '*.class' -Recurse).FullName
    if ($LASTEXITCODE) { throw 'd8 failed' }
    & (Join-Path $tools 'aapt2.exe') link -I $platform --manifest "$PSScriptRoot/AndroidManifest.xml" -o base.apk
    if ($LASTEXITCODE) { throw 'aapt2 failed' }
    @'
from zipfile import ZipFile
with ZipFile("base.apk") as base, ZipFile("unsigned.apk", "w") as out:
    for item in base.infolist():
        out.writestr(item, base.read(item))
    out.write("dex/classes.dex", "classes.dex")
'@ | python -
    if ($LASTEXITCODE) { throw 'DEX packaging failed' }
    & (Join-Path $tools 'zipalign.exe') -f 4 unsigned.apk aligned.apk
    if ($LASTEXITCODE) { throw 'zipalign failed' }
    & (Join-Path $tools 'apksigner.bat') sign --ks $KeyStore --ks-pass env:SPECTER_ANDROID_STORE_PASS --out specter-nfc.apk aligned.apk
    if ($LASTEXITCODE) { throw 'APK signing failed' }
    & (Join-Path $tools 'apksigner.bat') verify --verbose specter-nfc.apk
    if ($LASTEXITCODE) { throw 'APK signature verification failed' }
    Copy-Item -LiteralPath 'specter-nfc.apk' -Destination 'specter-simulator-android.apk' -Force
    go build -trimpath -o Specter-USB-Bridge.exe "$PSScriptRoot/usb-bridge.go"
    if ($LASTEXITCODE) { throw 'Windows bridge build failed' }
} finally {
    Pop-Location
}

