# Push local commits to GitHub through the REST API when github.com:443 is blocked
# but api.github.com is reachable. The diff base..HEAD is squashed into ONE commit.
# Usage: powershell -File tools/push-via-api.ps1 -Base <sha>
# NOTE: keep this file ASCII-only. Windows PowerShell 5.1 reads BOM-less UTF-8 as ANSI,
# which corrupts CJK comments and breaks parsing.
param(
    [Parameter(Mandatory = $true)][string]$Base,
    [string]$Repo = "Cpanoe/Android-IDE",
    [string]$Branch = "main",
    [string]$Message = ""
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
        'User-Agent'  = 'Android-IDE-build-agent'
        Accept        = 'application/vnd.github+json'
    }
    $api = "https://api.github.com/repos/$Repo"

    # /git/commits requires the full 40-char sha; accept short ones on the command line.
    $Base = (git rev-parse $Base).Trim()

    # Windows PowerShell 5.1 sends -Body strings as ISO-8859-1, turning CJK paths/content
    # into '?'. Always encode the JSON ourselves and send UTF-8 bytes.
    function Invoke-GitHubPost([string]$url, $payload) {
        $json = $payload | ConvertTo-Json -Depth 8 -Compress
        $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
        return Invoke-RestMethod -Uri $url -Headers $headers -Method Post -Body $bytes -ContentType 'application/json; charset=utf-8'
    }

    $baseInfo = Invoke-RestMethod -Uri "$api/git/commits/$Base" -Headers $headers -Method Get
    $baseTree = $baseInfo.tree.sha
    Write-Host "base commit $Base tree $baseTree"

    $diff = git -c core.quotepath=false diff --name-status $Base HEAD
    $entries = @()
    foreach ($line in $diff) {
        if (-not $line) { continue }
        $parts = $line -split "`t"
        $status = $parts[0]
        $path = $parts[1]
        if ($status -eq 'D') {
            $entries += @{ path = $path; mode = '100644'; type = 'blob'; sha = $null }
            Write-Host "  delete $path"
            continue
        }
        $bytes = [System.IO.File]::ReadAllBytes((Join-Path $root $path))
        $blob = Invoke-GitHubPost "$api/git/blobs" @{ content = [Convert]::ToBase64String($bytes); encoding = 'base64' }
        $entries += @{ path = $path; mode = '100644'; type = 'blob'; sha = $blob.sha }
        Write-Host ("  {0} {1} -> {2}" -f $status, $path, $blob.sha.Substring(0, 7))
    }

    if ($entries.Count -eq 0) { Write-Host "nothing to push" ; exit 0 }

    $tree = Invoke-GitHubPost "$api/git/trees" @{ base_tree = $baseTree; tree = $entries }
    Write-Host "new tree $($tree.sha)"

    if (-not $Message) {
        $subjects = git log --reverse --format='%s' "$Base..HEAD"
        $Message = "squash: push commits blocked by network`n`n" + ($subjects -join "`n")
    }
    $commit = Invoke-GitHubPost "$api/git/commits" @{ message = $Message; tree = $tree.sha; parents = @($Base) }
    Write-Host "new commit $($commit.sha)"

    $refJson = @{ sha = $commit.sha; force = $false } | ConvertTo-Json -Compress
    Invoke-RestMethod -Uri "$api/git/refs/heads/$Branch" -Headers $headers -Method Patch `
        -Body ([System.Text.Encoding]::UTF8.GetBytes($refJson)) -ContentType 'application/json; charset=utf-8' | Out-Null
    Write-Host "refs/heads/$Branch -> $($commit.sha)"

    # Verify through the API (the mirrors can be stale and must not be trusted).
    $head = Invoke-RestMethod -Uri "$api/git/ref/heads/$Branch" -Headers $headers -Method Get
    if ($head.object.sha -ne $commit.sha) {
        throw "remote $Branch is $($head.object.sha), expected $($commit.sha)"
    }
    Write-Host "upstream now: $($head.object.sha)"
    # Keep the local branch in step with what we just wrote through the API (same tree, different sha).
    git update-ref "refs/heads/$Branch" $commit.sha
    Write-Host "local $Branch -> $($commit.sha)"
}
finally {
    Pop-Location
}
