# Bumps the patch version, pushes master, runs the release workflow and publishes the draft.
#
# Usage:  powershell -File scripts/release.ps1
#         powershell -File scripts/release.ps1 -Message "album screen"
#
# Needs: gh logged in with repo + workflow scopes, and the GitHub CLI on PATH.

param(
    [string]$Message = "",
    [string]$Repo = "danielprestes808-star/TeleVault",
    [switch]$SkipWait
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$versions = "gradle/libs.versions.toml"
$content = Get-Content $versions -Raw
$current = [regex]::Match($content, 'appVersion = "([^"]+)"').Groups[1].Value
$code = [int][regex]::Match($content, 'appVersionCode = "([^"]+)"').Groups[1].Value

$parts = $current.Split(".")
$parts[$parts.Length - 1] = [string]([int]$parts[$parts.Length - 1] + 1)
$next = $parts -join "."

$content = $content -replace 'appVersion = "[^"]+"', "appVersion = `"$next`""
$content = $content -replace 'appVersionCode = "[^"]+"', "appVersionCode = `"$($code + 1)`""
Set-Content -Path $versions -Value $content -NoNewline

if ([string]::IsNullOrWhiteSpace($Message)) { $Message = "Release $next" }

git add -A
git -c user.name="Daniel Prestes" -c user.email="danielprestes808@gmail.com" commit -m "$Message" | Out-Null
git push origin master
Write-Host "Pushed $next ($($code + 1)) to origin/master"

gh workflow run release.yml -R $Repo -f ref=master -f attach_to_release=true
Start-Sleep -Seconds 20
$run = gh run list -R $Repo --workflow=release.yml --limit 1 --json databaseId -q '.[0].databaseId'
Write-Host "Release run $run started"

if (-not $SkipWait) {
    gh run watch $run -R $Repo --exit-status | Out-Null
    gh release edit "v$next" -R $Repo --draft=false --latest
    Write-Host "Published https://github.com/$Repo/releases/tag/v$next"
}
