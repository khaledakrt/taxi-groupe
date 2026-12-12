# Setup + build Taxi Groupe TN
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$jdk = Join-Path $root ".tools\jdk-17"
$sdk = Join-Path $root ".tools\android-sdk"

Write-Host "== Taxi Groupe setup ==" -ForegroundColor Cyan

if (-not (Test-Path "$jdk\bin\java.exe")) {
    Write-Host "JDK manquant: $jdk" -ForegroundColor Red
    exit 1
}
if (-not (Test-Path "$sdk\platforms\android-35\android.jar") -and -not (Test-Path "$sdk\platforms\android-35-2\android.jar")) {
    Write-Host "SDK Android incomplet dans .tools\android-sdk" -ForegroundColor Red
    exit 1
}

$sdkEsc = ($sdk -replace '\\', '\\')
$jdkEsc = ($jdk -replace '\\', '\\')
@"
sdk.dir=$sdkEsc
org.gradle.java.home=$jdkEsc
"@ | Set-Content -Path (Join-Path $root "local.properties") -Encoding ASCII

Write-Host "local.properties OK"
Write-Host "Mode DEMO: AppConfig.DEMO_MODE = true (pas besoin Firebase pour tester)"
Write-Host "Carte: OpenStreetMap (gratuit, sans carte bancaire)" -ForegroundColor Green
Write-Host "Admin web (hors app): cd admin-web ; .\serve.ps1" -ForegroundColor Cyan

$env:JAVA_HOME = $jdk
$env:ANDROID_HOME = $sdk
# Contourne PKIX / proxy SSL sous Windows
$env:GRADLE_OPTS = "-Djavax.net.ssl.trustStoreType=Windows-ROOT"
$env:Path = "$jdk\bin;$sdk\platform-tools;$env:Path"

Set-Location $root
if ($args -contains "build") {
    Write-Host "Building assembleDebug..." -ForegroundColor Cyan
    & .\gradlew.bat assembleDebug --no-daemon
    Write-Host "APK: $root\app\build\outputs\apk\debug\app-debug.apk" -ForegroundColor Green
} else {
    Write-Host "Pret. Lance:  .\setup.ps1 build" -ForegroundColor Green
    Write-Host "Ou ouvre le dossier dans Android Studio."
}
