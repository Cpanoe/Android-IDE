# 从 GitHub Release 拉取编译好的工具链归档，供「离线导入」或「打进 APK」使用。
#
# 用法：
#   .\tools\fetch-toolchains.ps1                          # 拉到 .tmp\toolchains
#   .\tools\fetch-toolchains.ps1 -OutDir D:\ide-toolchains
#   .\tools\fetch-toolchains.ps1 -Components python,java    # 只拉这两组
#
# 拉下来之后有两种用法：
#   1) 离线导入：adb push 到 /data/local/tmp，再 `run-as ... cat > files/toolchain-import/`，
#      然后在 App 的「工具链」页点「导入」（见 docs/06 第 5 节）。
#   2) 打进 APK：.\gradlew.bat :app:assembleDebug -PbundledToolchain=<OutDir>
param(
    [string]$OutDir = "$PSScriptRoot\..\.tmp\toolchains",
    [string[]]$Components = @("python", "java", "llvm"),
    [string]$ReleaseTag = "toolchain",
    [string]$Repo = "Cpanoe/Android-IDE"
)

$ErrorActionPreference = 'Continue'
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

# GitHub 直连经常超时，官方地址之后依次尝试国内加速镜像。
$mirrors = @(
    "https://github.com/$Repo/releases/download/$ReleaseTag",
    "https://ghfast.top/https://github.com/$Repo/releases/download/$ReleaseTag",
    "https://ghproxy.net/https://github.com/$Repo/releases/download/$ReleaseTag"
)

function Get-Asset([string]$name, [string]$target) {
    if ((Test-Path $target) -and ((Get-Item $target).Length -gt 1MB)) {
        Write-Host "已存在，跳过：$name（$([math]::Round((Get-Item $target).Length/1MB,1)) MB）"
        return $true
    }
    foreach ($base in $mirrors) {
        $url = "$base/$name"
        Write-Host "下载 $name <- $base"
        & curl.exe -fsSL --connect-timeout 20 --max-time 3600 -o $target $url
        if ($LASTEXITCODE -eq 0 -and (Test-Path $target) -and ((Get-Item $target).Length -gt 1MB)) {
            Write-Host ("  完成：{0:N1} MB" -f ((Get-Item $target).Length / 1MB))
            return $true
        }
        Write-Host "  失败（exit=$LASTEXITCODE），换下一个镜像"
    }
    return $false
}

$failed = @()
foreach ($component in $Components) {
    $archive = "prefix-$component.tar.gz"
    if (-not (Get-Asset $archive (Join-Path $OutDir $archive))) {
        $failed += $archive
        continue
    }
    # manifest 只是元信息，拉不到不影响解压使用。
    Get-Asset "manifest-$component.json" (Join-Path $OutDir "manifest-$component.json") | Out-Null
}

Write-Host ""
Write-Host "输出目录：$OutDir"
Get-ChildItem $OutDir | Sort-Object Name | ForEach-Object {
    Write-Host ("  {0,-32} {1,8:N1} MB" -f $_.Name, ($_.Length / 1MB))
}
if ($failed.Count -gt 0) {
    Write-Host "以下归档没拉到：$($failed -join ', ')" -ForegroundColor Yellow
    exit 1
}
Write-Host "全部就绪。打进 APK：.\gradlew.bat :app:assembleDebug -PbundledToolchain=`"$OutDir`"" -ForegroundColor Green
