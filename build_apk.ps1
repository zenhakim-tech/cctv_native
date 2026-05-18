# ============================================================
#  Build APK – CCTV Native
#  Jalankan: klik kanan > "Run with PowerShell"
#  atau: PowerShell -ExecutionPolicy Bypass -File build_apk.ps1
# ============================================================

$projectDir = $PSScriptRoot
$apkOut     = "$projectDir\app\build\outputs\apk\debug\app-debug.apk"
$apkDest    = "$projectDir\CCTVNative-debug.apk"

Write-Host ""
Write-Host "======================================" -ForegroundColor Cyan
Write-Host "  CCTV Native - Build APK Debug" -ForegroundColor Cyan
Write-Host "======================================" -ForegroundColor Cyan
Write-Host ""

# --- Auto-detect Java 17 ---
$javaHome = $null

# 1. Android Studio bundled JBR (paling reliable)
$studioBase = "$env:PROGRAMFILES\Android\Android Studio"
if (Test-Path "$studioBase\jbr\bin\java.exe") {
    $javaHome = "$studioBase\jbr"
    Write-Host "[OK] Pakai Java dari Android Studio: $javaHome" -ForegroundColor Green
}
# 2. Fallback: JAVA_HOME dari environment
elseif ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    $javaHome = $env:JAVA_HOME
    Write-Host "[OK] Pakai JAVA_HOME: $javaHome" -ForegroundColor Green
}
# 3. Fallback: cari di Program Files
else {
    $candidates = Get-ChildItem "$env:PROGRAMFILES\Java" -ErrorAction SilentlyContinue |
                  Where-Object { $_.Name -match "jdk-17|jdk17" }
    if ($candidates) {
        $javaHome = $candidates[0].FullName
        Write-Host "[OK] Pakai JDK: $javaHome" -ForegroundColor Green
    }
}

if (-not $javaHome) {
    Write-Host "[!] Java 17 tidak ditemukan otomatis." -ForegroundColor Yellow
    Write-Host "    Buka proyek di Android Studio dan pakai Build > Build APK." -ForegroundColor Yellow
    Write-Host ""
    pause
    exit 1
}

$env:JAVA_HOME = $javaHome
$env:PATH = "$javaHome\bin;$env:PATH"

# --- Jalankan Gradle ---
Write-Host ""
Write-Host "Memulai build..." -ForegroundColor Cyan
Set-Location $projectDir

$gradlew = "$projectDir\gradlew.bat"
& $gradlew assembleDebug --no-daemon 2>&1

if ($LASTEXITCODE -ne 0) {
    Write-Host ""
    Write-Host "[GAGAL] Build error. Cek output di atas." -ForegroundColor Red
    Write-Host "Tip: Buka di Android Studio untuk melihat error lebih jelas." -ForegroundColor Yellow
    pause
    exit 1
}

# --- Salin APK ke root proyek ---
if (Test-Path $apkOut) {
    Copy-Item $apkOut $apkDest -Force
    Write-Host ""
    Write-Host "======================================" -ForegroundColor Green
    Write-Host "  BUILD BERHASIL!" -ForegroundColor Green
    Write-Host "======================================" -ForegroundColor Green
    Write-Host ""
    Write-Host "  APK tersimpan di:" -ForegroundColor White
    Write-Host "  $apkDest" -ForegroundColor Yellow
    Write-Host ""
    # Buka folder di Explorer
    explorer.exe /select,"$apkDest"
} else {
    Write-Host "[!] APK tidak ditemukan di $apkOut" -ForegroundColor Red
}

pause
