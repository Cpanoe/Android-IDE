# 单 APK 终局验证脚本
#
# 目的：一条命令验证「工具链全部随 APK 分发、完全离线可用」。
# 步骤：打包（带三件套）→ 安装 → 清空设备上的 usr → 从 APK 内置归档安装
#       → 冒烟检查 python / clang / javac 是否落地 → 提示人工点几下。
#
# 依赖：MuMu 模拟器已启动（默认 127.0.0.1:7555）、已装好 JDK/SDK（tools/setup-windows.ps1）。
#
# 用法：
#   .\tools\verify-single-apk.ps1                     # 用 .tmp\toolchains-all 里已有的归档
#   .\tools\verify-single-apk.ps1 -ToolchainDir D:\x  # 指定归档目录
#   .\tools\verify-single-apk.ps1 -SkipBuild          # 复用已构建的 APK

param(
    [string]$ToolchainDir = ".tmp\toolchains-all",
    [string]$Device = "127.0.0.1:7555",
    [string]$Package = "com.cpanoe.androidide",
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Continue'

$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

$JdkHome = 'D:\Develop\Android\jdk21'
$SdkHome = 'D:\Develop\Android\sdk'
$Adb = Join-Path $SdkHome 'platform-tools\adb.exe'
if (-not (Test-Path $Adb)) { throw "找不到 adb：$Adb" }

function Step($text) { Write-Host "==> $text" -ForegroundColor Cyan }

Step "连接设备 $Device"
& $Adb connect $Device | Out-Null
$devices = & $Adb devices
if (-not ($devices -match [regex]::Escape($Device))) {
    throw "设备未就绪：请先启动 MuMu 模拟器（adb connect $Device）"
}

Step "检查归档"
$archives = Get-ChildItem -Path $ToolchainDir -Filter 'prefix-*.tar.gz' -ErrorAction SilentlyContinue
if (-not $archives) { throw "归档目录里没有 prefix-*.tar.gz：$ToolchainDir（先跑 .\tools\fetch-toolchains.ps1）" }
$archives | ForEach-Object { "    $($_.Name) $([math]::Round($_.Length/1MB,1)) MB" }

if (-not $SkipBuild) {
    Step "构建单 APK（-PbundledToolchain）"
    $env:JAVA_HOME = $JdkHome
    $env:ANDROID_HOME = $SdkHome
    $out = & .\gradlew.bat :app:assembleDebug "-PbundledToolchain=$ToolchainDir" --console=plain 2>&1 | Out-String
    if ($out -notmatch 'BUILD SUCCESSFUL') { throw "构建失败：`n$out" }
    $apk = Join-Path $RepoRoot 'app\build\outputs\apk\debug\app-debug.apk'
    "    APK $([math]::Round((Get-Item $apk).Length/1MB,1)) MB"
}

$apkPath = Join-Path $RepoRoot 'app\build\outputs\apk\debug\app-debug.apk'
Step "安装 APK"
& $Adb -s $Device install -r -t $apkPath | Select-Object -Last 1
& $Adb -s $Device shell am force-stop $Package

Step "清空设备上的 usr（模拟全新安装）"
& $Adb -s $Device shell "run-as $Package sh -c 'rm -rf files/usr.bak; [ -d files/usr ] && mv files/usr files/usr.bak; mkdir -p files/usr'"
& $Adb -s $Device shell "run-as $Package ls files"

Step "启动 App（工具链页应显示三项「未安装」）"
& $Adb -s $Device shell am start -n "$Package/.MainActivity" | Out-Null
Start-Sleep -Seconds 4

Write-Host @"

接下来需要人工操作（App 内，约 6 分钟）：
  1. 右上 ⋮ → 工具链管理
  2. 依次点 Python 3 / OpenJDK 21 / Clang LLDB 的「下载安装」
     —— 日志里应出现「使用 APK 内置工具链 toolchain/prefix-*.targz」，全程不联网
  3. 装完后回项目页：C 项目点 ▶ 应输出 Hello；PyDemo 应显示波浪线诊断、可下断点调试

按回车后我会检查落地情况……
"@ -ForegroundColor Yellow
Read-Host | Out-Null

Step "检查落地"
foreach ($probe in @(
        'files/usr/bin/python3',
        'files/usr/bin/clang',
        'files/usr/lib/jvm/java-21-openjdk/bin/javac'
    )) {
    $r = & $Adb -s $Device shell "run-as $Package ls -l $probe 2>/dev/null"
    if ($r) { "    [OK] $probe" } else { "    [MISS] $probe" }
}

Step "完"
