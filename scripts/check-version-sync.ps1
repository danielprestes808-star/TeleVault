# Fails when the version in libs.versions.toml, the latest published release and the
# checked-out tag disagree, which is how a build gets shipped without an update prompt.
#
# Usage: powershell -File scripts/check-version-sync.ps1
#        powershell -File scripts/check-version-sync.ps1 -Repo owner/name

param(
    [string]$Repo = "danielprestes808-star/TeleVault",
    [switch]$AllowAhead
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$toml = Get-Content "gradle/libs.versions.toml" -Raw
$version = [regex]::Match($toml, 'appVersion = "([^"]+)"').Groups[1].Value
$code = [regex]::Match($toml, 'appVersionCode = "([^"]+)"').Groups[1].Value
if ([string]::IsNullOrWhiteSpace($version)) {
    Write-Error "appVersion not found in gradle/libs.versions.toml"
    exit 1
}

$problems = New-Object System.Collections.Generic.List[string]

$latest = $null
try {
    $latest = gh api "repos/$Repo/releases/latest" -q '.tag_name' 2>$null
} catch {
    Write-Host "Could not read the latest release of $Repo; skipping that check."
}

if ($latest) {
    $latestVersion = $latest -replace '^v', ''
    Write-Host "libs.versions.toml = $version ($code), latest release = $latestVersion"
    if ($latestVersion -ne $version) {
        $cmp = [version]($version -replace '[^0-9.].*$', '')
        $pub = [version]($latestVersion -replace '[^0-9.].*$', '')
        if ($pub -gt $cmp) {
            $problems.Add("Published release $latestVersion is ahead of the working copy $version")
        } elseif (-not $AllowAhead) {
            $problems.Add("Version $version is not published yet (latest is $latestVersion)")
        }
    }
}

$tag = $null
try {
    $tag = (git describe --tags --exact-match 2>$null)
} catch {
    $tag = $null
}
if ($tag) {
    $tagVersion = $tag -replace '^v', ''
    if ($tagVersion -ne $version) {
        $problems.Add("Checked-out tag $tag does not match appVersion $version")
    }
}

$dirty = (git status --porcelain)
if ($dirty) {
    Write-Host "Working tree has uncommitted changes; they are not in any release."
}

if ($problems.Count -gt 0) {
    $problems | ForEach-Object { Write-Host "FAIL: $_" }
    exit 1
}

Write-Host "OK: version $version ($code) is consistent."
