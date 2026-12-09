# 用 NDK 工具链把 tools/hello-probe.c 交叉编译成 arm64 可执行文件，
# 输出到 app/src/main/assets/probe/hello（会被打进 APK 的 assets）。
#
# 为什么不用 -static：实测 Android 12 的 bionic 拒绝加载静态 PIE 程序，
#   报 "executable's TLS segment is underaligned: alignment is 8 (skew 0), needs to be at least 64 for ARM64 Bionic"。
# 动态链接版本可以正常加载（/system/bin/linker64 + /system/lib64/libc.so）。
#
# 用法：powershell -ExecutionPolicy Bypass -File tools\build-probe.ps1
param(
    [string]$NdkVersion = "27.2.12479018",
    [string]$SdkDir = "D:\Develop\Android\sdk"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$clang = Join-Path $SdkDir "ndk\$NdkVersion\toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android26-clang.cmd"
if (-not (Test-Path $clang)) {
    throw "找不到 NDK clang：$clang（先执行 android.exe sdk install 'ndk;$NdkVersion'）"
}

$outDir = Join-Path $root "app\src\main\assets\probe"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$out = Join-Path $outDir "hello"

$src = Join-Path $PSScriptRoot "hello-probe.c"
& $clang -O2 -fPIE -o $out $src
if ($LASTEXITCODE -ne 0) { throw "编译失败（exit $LASTEXITCODE）" }

$size = (Get-Item $out).Length
Write-Host "已生成 $out（$size 字节）"
