#requires -Version 5.1
<#
  一次性准备 Windows 开发环境（可重复执行，已存在则跳过）。
  - JDK 21 (Temurin)  -> D:\Develop\Android\jdk21      （AGP/Gradle 需要 17~21，本机系统 JDK 是 26，Gradle 不支持）
  - Android SDK       -> D:\Develop\Android\sdk
      cmdline-tools / platform-tools / platforms;android-35 / build-tools / ndk / cmake
  用法:  powershell -ExecutionPolicy Bypass -File tools\setup-windows.ps1
#>
param(
    [string]$Root = 'D:\Develop\Android'
)

# 注意：不能设成 Stop。curl/sdkmanager 往 stderr 打进度信息，PS 5.1 会把它当成
# ErrorRecord，配合 Stop 会在下载中途直接终止脚本。这里统一用 Continue + 显式检查。
$ErrorActionPreference = 'Continue'
$ProgressPreference    = 'SilentlyContinue'

New-Item -ItemType Directory -Force -Path $Root | Out-Null
New-Item -ItemType Directory -Force -Path "$Root\logs" | Out-Null
$log = "$Root\logs\setup.log"

function Log([string]$m) {
    $line = "{0} {1}" -f (Get-Date).ToString('HH:mm:ss'), $m
    Write-Host $line
    Add-Content -Path $log -Value $line -Encoding utf8
}

function Download([string[]]$urls, [string]$out) {
    if (Test-Path $out) { Log "exists: $out"; return }
    foreach ($u in $urls) {
        Log "download: $u"
        & curl.exe -fsSL --retry 5 --retry-delay 2 --retry-all-errors --connect-timeout 20 -o $out $u
        if ($LASTEXITCODE -eq 0 -and (Test-Path $out) -and (Get-Item $out).Length -gt 1MB) { Log "  ok: $([math]::Round((Get-Item $out).Length/1MB,1)) MB"; return }
        Log "  failed (curl exit $LASTEXITCODE), trying next"
        Remove-Item $out -Force -ErrorAction SilentlyContinue
    }
    throw "download failed for all urls: $out"
}

# ---------- 1. JDK 21 ----------
$jdk = "$Root\jdk21"
if (-not (Test-Path "$jdk\bin\javac.exe")) {
    # 中国大陆网络直连 api.adoptium.net 常被 reset，优先用清华镜像，失败再回落官方/MS
    Download @(
        'https://mirrors.tuna.tsinghua.edu.cn/Adoptium/21/jdk/x64/windows/OpenJDK21U-jdk_x64_windows_hotspot_21.0.13.1_2.zip',
        'https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jdk/hotspot/normal/eclipse',
        'https://aka.ms/download-jdk/microsoft-jdk-21-windows-x64.zip'
    ) "$Root\jdk21.zip"
    Log 'extract JDK 21'
    if (Test-Path "$Root\jdk21.tmp") { Remove-Item -Recurse -Force "$Root\jdk21.tmp" }
    Expand-Archive "$Root\jdk21.zip" -DestinationPath "$Root\jdk21.tmp" -Force
    $inner = Get-ChildItem "$Root\jdk21.tmp" -Directory | Select-Object -First 1
    Move-Item $inner.FullName $jdk
    Remove-Item -Recurse -Force "$Root\jdk21.tmp"
}
$jdkVer = (& "$jdk\bin\java.exe" -version 2>&1 | Select-Object -First 1)
Log "JDK: $jdkVer"

# ---------- 2. Android cmdline-tools ----------
$sdk = "$Root\sdk"
$sdkManager = "$sdk\cmdline-tools\latest\bin\sdkmanager.bat"
if (-not (Test-Path $sdkManager)) {
    Download 'https://dl.google.com/android/repository/commandlinetools-win-17093898_latest.zip' "$Root\cmdline-tools.zip"
    Log 'extract cmdline-tools'
    if (Test-Path "$Root\cmdline-tools.tmp") { Remove-Item -Recurse -Force "$Root\cmdline-tools.tmp" }
    Expand-Archive "$Root\cmdline-tools.zip" -DestinationPath "$Root\cmdline-tools.tmp" -Force
    New-Item -ItemType Directory -Force -Path "$sdk\cmdline-tools" | Out-Null
    Move-Item "$Root\cmdline-tools.tmp\cmdline-tools" "$sdk\cmdline-tools\latest"
    Remove-Item -Recurse -Force "$Root\cmdline-tools.tmp"
}
if (-not (Test-Path $sdkManager)) { throw "sdkmanager not found: $sdkManager" }

# ---------- 3. SDK packages ----------
$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$env:PATH"

Log 'accept licenses'
1..60 | ForEach-Object { 'y' } | & $sdkManager --sdk_root="$sdk" --licenses 2>&1 | Out-Null

$packages = @(
    'platform-tools',
    'platforms;android-35',
    'platforms;android-36',
    'build-tools;35.0.0',
    'build-tools;36.0.0',
    'cmake;3.22.1'
)
# 关键：包名里有分号，直接作为命令行参数会被 cmd.exe 拆开（"Package platforms not found"）。
# sdkmanager 支持 --package_file，一行一个包名，绕开引号问题。
$pkgFile = "$Root\sdk-packages.txt"
$packages | Set-Content -Path $pkgFile -Encoding ASCII
Log "install packages from $pkgFile"
& $sdkManager --sdk_root="$sdk" "--package_file=$pkgFile" 2>&1 |
    Select-Object -Last 6 | ForEach-Object { Log "  $_" }

# NDK：先查可用版本，再装最新的 27.x（版本号写死容易过时）
Log 'query ndk versions'
$list = & $sdkManager --sdk_root="$sdk" --list 2>&1
$ndkVers = $list | Select-String -Pattern '^\s*ndk;(\d+\.\d+\.\d+)' | ForEach-Object {
    $_.Matches[0].Groups[1].Value
} | Sort-Object -Unique
if ($ndkVers) {
    $pick = ($ndkVers | Where-Object { $_ -like '27.*' } | Select-Object -Last 1)
    if (-not $pick) { $pick = ($ndkVers | Select-Object -Last 1) }
    Log "install ndk;$pick"
    "ndk;$pick" | Set-Content -Path $pkgFile -Encoding ASCII
    & $sdkManager --sdk_root="$sdk" "--package_file=$pkgFile" 2>&1 |
        Select-Object -Last 4 | ForEach-Object { Log "  $_" }
} else {
    Log 'no ndk found in sdkmanager --list'
}

Log 'DONE'
Log "JAVA_HOME=$jdk"
Log "ANDROID_SDK_ROOT=$sdk"
Get-ChildItem "$sdk\ndk" -Directory -ErrorAction SilentlyContinue | ForEach-Object { Log ("ndk dir: " + $_.Name) }
