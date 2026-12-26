# SPDX-License-Identifier: Apache-2.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Apk,
    [Parameter(Mandatory)][string]$Feed,
    [Parameter(Mandatory)][string]$Checksum,
    [string]$BuildTools
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if (!$BuildTools) {
    $sdkRoot = Join-Path $PSScriptRoot 'tools\sdk'
    if (!(Test-Path -LiteralPath $sdkRoot)) { $sdkRoot = $env:ANDROID_HOME }
    if (!$sdkRoot) { $sdkRoot = $env:ANDROID_SDK_ROOT }
    $BuildTools = Join-Path $sdkRoot 'build-tools\35.0.0'
}
$binary = Get-Item -LiteralPath $Apk
$manifest = Get-Content -LiteralPath $Feed -Encoding UTF8 -Raw | ConvertFrom-Json
$version = $manifest.versionName
$code = $manifest.versionCode
if (($manifest.schema -isnot [int] -and $manifest.schema -isnot [long]) -or $manifest.schema -cne 1 -or
    $version -isnot [string] -or $version -cnotmatch '^[0-9]{1,8}(\.[0-9]{1,8}){1,3}$' -or
    $manifest.tag -cne "app-v$version" -or $binary.Name -cne "jian-app-$version.apk" -or
    ($code -isnot [int] -and $code -isnot [long]) -or $code -lt 1 -or $code -gt [int]::MaxValue) {
    throw 'Invalid Jian App feed, tag or APK name.'
}
$digest = (Get-FileHash -LiteralPath $binary.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
if (($manifest.apk.size -isnot [int] -and $manifest.apk.size -isnot [long]) -or $binary.Length -lt 1 -or
    $binary.Length -gt 48MB -or $binary.Length -ne $manifest.apk.size -or $digest -ine $manifest.apk.sha256) {
    throw 'APK size or SHA-256 does not match the update feed.'
}
# Accept both build-release.ps1 output and the three-line public release format.
$lines = @(Get-Content -LiteralPath $Checksum -Encoding UTF8)
$simple = $lines.Count -eq 1 -and $lines[0] -ceq "$digest  $($binary.Name)"
$published = $lines.Count -eq 3 -and $lines[0] -ceq "SHA-256  $digest" -and
    $lines[1] -ceq "Size  $($binary.Length)" -and $lines[2] -ceq "File  $($binary.Name)"
if (!$simple -and !$published) { throw 'Checksum attachment does not match the final APK.' }

$badging = & (Join-Path $BuildTools 'aapt2.exe') dump badging $binary.FullName
if ($LASTEXITCODE -ne 0 -or $badging[0] -cnotmatch "^package: name='cn\.jianapp\.offline' versionCode='([0-9]+)' versionName='([^']+)'" -or
    $Matches[1] -cne "$code" -or $Matches[2] -cne $version) {
    throw 'APK package or version differs from the update feed.'
}
$signerOutput = & (Join-Path $BuildTools 'apksigner.bat') verify --print-certs $binary.FullName
if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
$certs = @($signerOutput | ForEach-Object { if ($_ -match '^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$') { $Matches[1] } })
if ($certs.Count -ne 1 -or $certs[0] -ine '7733d5dc51949ba56fb4981bc493dabffbe2043450113b34d19c2ba94a933910') {
    throw 'Unexpected Jian App signing certificate.'
}
Write-Output "Verified $($binary.Name) code $code, $($binary.Length) bytes, SHA-256 $digest, release signature OK."
