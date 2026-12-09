#!/usr/bin/env pwsh
# Verify the app + toolchains on a real device / emulator.
#
# IMPORTANT: keep this file ASCII-only. Windows PowerShell 5.1 reads UTF-8
# without BOM as ANSI, and any non-ASCII byte inside a string or comment can
# break the parser ("The Try statement is missing its Catch or Finally block").
#
# Usage:
#   .\tools\verify-on-device.ps1                        # default emulator-5558
#   .\tools\verify-on-device.ps1 -Serial 127.0.0.1:7555
#   .\tools\verify-on-device.ps1 -SkipInstall
#
# It does three things:
#   1. adb connect + install the debug APK
#   2. push toolchain archives into the app's private dir (files/toolchain-import)
#   3. print version checks for every toolchain binary that is already extracted
#
# Step 3 only works after the archives were imported inside the app
# (Toolchain screen -> import). Importing is intentionally manual: the app
# performs the extraction so that TarGzExtractor, symlinks and chmod are
# exercised exactly like in production.

[CmdletBinding()]
param(
    [string]$Serial = 'emulator-5558',
    [string]$ConnectAddress = '127.0.0.1:7555',
    [string]$Apk = 'app\build\outputs\apk\debug\app-debug.apk',
    [string]$ToolchainDir = '.tmp\toolchains',
    [string]$Package = 'com.cpanoe.androidide',
    [switch]$SkipInstall
)

$ErrorActionPreference = 'Stop'
$adb = 'D:\Develop\Android\sdk\platform-tools\adb.exe'
if ($env:ANDROID_HOME) {
    $candidate = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
    if (Test-Path $candidate) { $adb = $candidate }
}
if (-not (Test-Path $adb)) { throw "adb not found. Set ANDROID_HOME first." }

function Invoke-Adb {
    # NOTE: do not name this parameter $Args - that is an automatic variable.
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$Arguments)
    $out = & $adb -s $Serial @Arguments 2>&1
    return ($out | Out-String).Trim()
}

Write-Host "== 1. connect ==" -ForegroundColor Cyan
if ($ConnectAddress) {
    & $adb connect $ConnectAddress | Out-Null
}
$devices = (& $adb devices | Out-String)
if ($devices -notmatch [regex]::Escape($Serial)) {
    Write-Host "device $Serial not found. devices:" -ForegroundColor Red
    Write-Host $devices
    exit 1
}
Write-Host (Invoke-Adb shell getprop ro.build.version.sdk)
Write-Host (Invoke-Adb shell getprop ro.product.cpu.abilist)

if (-not $SkipInstall) {
    Write-Host "== 2. install ==" -ForegroundColor Cyan
    if (-not (Test-Path $Apk)) { throw "APK not found: $Apk (build it first)" }
    $sizeMb = [math]::Round((Get-Item $Apk).Length / 1MB, 1)
    Write-Host "installing $Apk ($sizeMb MB)"
    Write-Host (Invoke-Adb install -r $Apk)
    Invoke-Adb shell am force-stop $Package | Out-Null
    Invoke-Adb shell am start -n "$Package/.MainActivity" | Out-Null
}

Write-Host "== 3. push toolchain archives ==" -ForegroundColor Cyan
if (Test-Path $ToolchainDir) {
    $archives = Get-ChildItem $ToolchainDir -Filter 'prefix-*' -File -ErrorAction SilentlyContinue
    if (-not $archives) { Write-Host "no prefix-* archive in $ToolchainDir" }
    foreach ($file in $archives) {
        $name = $file.Name
        $remote = "/data/local/tmp/$name"
        Write-Host "pushing $name ($([math]::Round($file.Length / 1MB, 1)) MB)"
        & $adb -s $Serial push $file.FullName $remote | Out-Null
        # adbd runs as root, the app runs as u0_aXX: piping is the only reliable way
        Invoke-Adb shell "cat $remote | run-as $Package sh -c 'mkdir -p files/toolchain-import && cat > files/toolchain-import/$name'" | Out-Null
        Invoke-Adb shell "rm -f $remote" | Out-Null
        Write-Host "  -> files/toolchain-import/$name"
    }
    Write-Host "now open the app -> Toolchain screen -> import each archive" -ForegroundColor Yellow
} else {
    Write-Host "no such dir: $ToolchainDir (run tools\fetch-toolchains.ps1 first)" -ForegroundColor Yellow
}

Write-Host "== 4. version checks ==" -ForegroundColor Cyan
$checks = @(
    @{ Name = 'python3'; Path = 'files/usr/bin/python3'; Args = '--version' },
    @{ Name = 'clang'; Path = 'files/usr/bin/clang'; Args = '--version' },
    @{ Name = 'clangd'; Path = 'files/usr/bin/clangd'; Args = '--version' },
    @{ Name = 'lldb'; Path = 'files/usr/bin/lldb'; Args = '--version' },
    @{ Name = 'javac'; Path = 'files/usr/opt/openjdk/bin/javac'; Args = '-version' },
    @{ Name = 'java'; Path = 'files/usr/opt/openjdk/bin/java'; Args = '-version' }
)
foreach ($check in $checks) {
    $exists = Invoke-Adb shell "run-as $Package sh -c 'test -x ${check.Path} && echo yes || echo no'"
    if ($exists.Trim() -ne 'yes') {
        Write-Host ("{0,-8} MISSING ({1})" -f $check.Name, $check.Path) -ForegroundColor DarkGray
        continue
    }
    $prefix = 'files/usr'
    # $PWD must stay literal for the device shell, so escape it for PowerShell.
    $cmd = "run-as $Package sh -c 'cd /data/user/0/$Package 2>/dev/null; " +
        "export PREFIX=`$PWD/$prefix HOME=`$PWD/$prefix/home TMPDIR=`$PWD/$prefix/tmp " +
        "LD_LIBRARY_PATH=`$PWD/$prefix/lib; $($check.Path) $($check.Args) 2>&1 | head -3'"
    Write-Host ("{0,-8} OK" -f $check.Name) -ForegroundColor Green
    Write-Host ("         " + (Invoke-Adb shell $cmd))
}

Write-Host ""
Write-Host "next: open a project in the app and press run; check the console output" -ForegroundColor Cyan
