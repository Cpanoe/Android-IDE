# Create a draft GitHub release, upload the APK asset, then publish it.
# Keep this file ASCII-only (Windows PowerShell 5.1 reads BOM-less UTF-8 as ANSI).
param(
    [string]$Repo = "Cpanoe/Android-IDE",
    [string]$BodyFile = ".tmp-release.json",
    [string]$AssetPath = "app/build/outputs/apk/debug/app-debug.apk",
    [string]$AssetName = "Android-IDE-v0.1.0-arm64.apk"
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    $cred = ("protocol=https`nhost=github.com`n`n" | git credential fill) -split "`n"
    $token = ($cred | Where-Object { $_ -like 'password=*' }) -replace '^password=', ''
    if (-not $token) { throw "no GitHub credential from 'git credential fill'" }

    $headers = @{
        Authorization = 'token ' + $token
        'User-Agent'  = 'Android-IDE-release'
        Accept        = 'application/vnd.github+json'
    }

    # 1) drop an existing draft with the same tag (idempotent re-run)
    $existing = curl.exe -sSL -H "Authorization: token $token" -H "User-Agent: Android-IDE-release" "https://api.github.com/repos/$Repo/releases" 2>$null | ConvertFrom-Json
    foreach ($rel in $existing) {
        if ($rel.tag_name -eq 'v0.1.0' -and $rel.draft -eq $true) {
            Write-Host "delete old draft release $($rel.id)"
            curl.exe -sS -X DELETE -H "Authorization: token $token" -H "User-Agent: Android-IDE-release" "https://api.github.com/repos/$Repo/releases/$($rel.id)" | Out-Null
        }
    }

    # 2) create draft release (body read as UTF-8 explicitly)
    $body = [System.IO.File]::ReadAllText((Join-Path $root $BodyFile), [System.Text.Encoding]::UTF8)
    $tmpJson = Join-Path $env:TEMP 'release-payload.json'
    [System.IO.File]::WriteAllText($tmpJson, $body, (New-Object System.Text.UTF8Encoding($false)))

    $created = curl.exe -sS -X POST -H "Authorization: token $token" -H "User-Agent: Android-IDE-release" -H "Content-Type: application/json; charset=utf-8" --data-binary "@$tmpJson" "https://api.github.com/repos/$Repo/releases" 2>$null | ConvertFrom-Json
    if (-not $created.id) { throw "create release failed: $($created | ConvertTo-Json -Depth 4)" }
    Write-Host "release id=$($created.id) draft=$($created.draft)"

    # 3) upload asset (strip the {?name,label} template)
    $uploadUrl = ($created.upload_url -replace '\{\?name,label\}', '') + '?name=' + [uri]::EscapeDataString($AssetName)
    $size = (Get-Item (Join-Path $root $AssetPath)).Length
    Write-Host "upload $size bytes to $uploadUrl"
    $uploaded = curl.exe -sS -X POST -H "Authorization: token $token" -H "User-Agent: Android-IDE-release" -H "Content-Type: application/octet-stream" --data-binary "@$AssetPath" --max-time 3000 $uploadUrl 2>$null | ConvertFrom-Json
    if (-not $uploaded.id) { throw "asset upload failed: $($uploaded | ConvertTo-Json -Depth 4)" }
    Write-Host "asset id=$($uploaded.id) size=$($uploaded.size) state=$($uploaded.state)"

    # 4) publish
    $published = curl.exe -sS -X PATCH -H "Authorization: token $token" -H "User-Agent: Android-IDE-release" -H "Content-Type: application/json" --data-binary '{\"draft\":false}' "https://api.github.com/repos/$Repo/releases/$($created.id)" 2>$null | ConvertFrom-Json
    Write-Host "published draft=$($published.draft) url=$($published.html_url)"
}
finally {
    Pop-Location
}
