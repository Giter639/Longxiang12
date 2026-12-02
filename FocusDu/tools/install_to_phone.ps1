# 真机更新 D 版包（X37）：拉最新 main -> 构建 release 签名 APK -> 装到已连接手机 -> 启动
# 用法：双击仓库根目录「更新真机.bat」，或在 PowerShell 里执行本脚本
# 前置：手机已开 USB 调试并连接；本机 FocusDu/keystore/ 有签名材料（与 CI 一致）

$ErrorActionPreference = "Continue"

function Resolve-SdkRoot {
    # 注意：单个结果会被 PowerShell 解包成字符串，此时 [0] 取到的是首字符而非路径
    # （踩过坑：得到 "C" 而不是 "C:\Users\..."），所以统一用 List 收集
    $raw = @()
    if ($env:ANDROID_SDK_ROOT) { $raw += $env:ANDROID_SDK_ROOT }
    if ($env:ANDROID_HOME) { $raw += $env:ANDROID_HOME }
    $raw += (Join-Path $env:LOCALAPPDATA "Android\Sdk")

    foreach ($root in $raw) {
        if (Test-Path (Join-Path $root "platform-tools\adb.exe")) { return [string]$root }
    }
    throw "Android SDK not found. Set ANDROID_SDK_ROOT."
}

function Get-PhoneSerial([string]$adb) {
    $lines = & $adb devices
    $phones = @()
    foreach ($line in $lines) {
        if ($line -match "^(\S+)\s+device$" -and $line -notmatch "emulator-") {
            $phones += $Matches[1]
        }
    }
    if ($phones.Count -eq 0) { throw "No phone connected. Enable USB debugging and reconnect." }
    if ($phones.Count -gt 1) { throw "Multiple phones connected: $($phones -join ', '). Keep only one." }
    return $phones[0]
}

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
$projectRoot = Join-Path $repoRoot "FocusDu"
$gradlew = Join-Path $projectRoot "gradlew.bat"
$apk = Join-Path $projectRoot "app\build\outputs\apk\release\app-release.apk"
$activity = "com.focusdu.app/.MainActivity"

$sdkRoot = Resolve-SdkRoot
$adb = Join-Path $sdkRoot "platform-tools\adb.exe"
if (-not (Test-Path -LiteralPath $gradlew)) { throw "gradlew not found: $gradlew" }

$keystoreProps = Join-Path $projectRoot "keystore\keystore.properties"
if (-not (Test-Path -LiteralPath $keystoreProps)) {
    throw "Missing FocusDu\keystore\keystore.properties - release signing materials required."
}

Write-Host "[1/4] Pulling latest main..."
Push-Location $repoRoot
try {
    & git pull --ff-only origin main
    if ($LASTEXITCODE -ne 0) { Write-Host "WARN: git pull failed (offline?) - building current working tree." }
} finally { Pop-Location }

Write-Host "[2/4] Building release APK..."
Push-Location $projectRoot
try {
    & $gradlew ":app:assembleRelease" "--no-daemon"
    $buildExitCode = $LASTEXITCODE
} finally { Pop-Location }
if ($buildExitCode -ne 0 -or -not (Test-Path -LiteralPath $apk)) { throw "Release APK build failed." }

$serial = Get-PhoneSerial $adb
Write-Host "[3/4] Installing to phone $serial (tap Allow on the phone if prompted)..."
& $adb -s $serial install -r $apk
if ($LASTEXITCODE -ne 0) { throw "Install failed. If signature mismatch, uninstall old com.focusdu.app first (one time only)." }

Write-Host "[4/4] Launching..."
& $adb -s $serial shell am start -W -n $activity | Out-Null

$ver = (& $adb -s $serial shell dumpsys package com.focusdu.app | Select-String "versionName=").ToString().Trim()
Write-Host "Done. $ver"