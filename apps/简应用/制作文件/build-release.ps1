[CmdletBinding()]
param(
    [switch]$Offline,
    [string]$OutputRoot,
    [ValidateLength(0, 2000)][string]$ReleaseNotes = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$project = [IO.Path]::GetFullPath($PSScriptRoot)
$workspace = [IO.Path]::GetFullPath((Join-Path $project '..\..\..'))
foreach ($key in @('KEYSTORE', 'STORE_PASSWORD', 'KEY_ALIAS', 'KEY_PASSWORD')) {
    $variable = "JIAN_ECOSYSTEM_$key"
    if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($variable, 'Process'))) {
        throw "Load the shared signing credentials before building. Missing: $variable"
    }
}

$localTools = Join-Path $project 'tools\Use-LocalTools.ps1'
if (Test-Path -LiteralPath $localTools -PathType Leaf) { . $localTools }
$bundledGradle = Join-Path $project 'tools\gradle-8.10.2\bin\gradle.bat'
$gradle = if (Test-Path -LiteralPath $bundledGradle -PathType Leaf) { $bundledGradle } else { (Get-Command gradle -ErrorAction Stop).Source }
$gradleArgs = @('-p', $project, ':app:assembleRelease', '--no-daemon', '--no-configuration-cache', '--console=plain')
if ($Offline) { $gradleArgs += '--offline' }
& $gradle @gradleArgs
if ($LASTEXITCODE -ne 0) { throw 'Jian App release build failed.' }

$apkDir = Join-Path $project 'app\build\outputs\apk\release'
$metadata = Get-Content -LiteralPath (Join-Path $apkDir 'output-metadata.json') -Raw -Encoding UTF8 | ConvertFrom-Json
if (@($metadata.elements).Count -ne 1 -or $metadata.applicationId -cne 'cn.jianapp.offline') { throw 'Expected one Jian App APK.' }
$element = $metadata.elements[0]
$apk = Join-Path $apkDir $element.outputFile
$sdk = $env:ANDROID_HOME
if ([string]::IsNullOrWhiteSpace($sdk)) { $sdk = $env:ANDROID_SDK_ROOT }
if ([string]::IsNullOrWhiteSpace($sdk)) { throw 'Set ANDROID_HOME or ANDROID_SDK_ROOT to the Android SDK path.' }
$apksigner = Join-Path $sdk 'build-tools\35.0.0\apksigner.bat'
$signers = & $apksigner verify --print-certs $apk
if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
$cert = @($signers | ForEach-Object { if ($_ -match '^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$') { $Matches[1] } })
if ($cert.Count -ne 1 -or $cert[0] -ine '7733d5dc51949ba56fb4981bc493dabffbe2043450113b34d19c2ba94a933910') {
    throw 'APK does not match the certificate of the published SugarDot 2.7.0 APK.'
}

if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
    $OutputRoot = Join-Path $workspace "应用版本\简应用_$($element.versionName)"
}
$OutputRoot = [IO.Path]::GetFullPath($OutputRoot)
if (Test-Path -LiteralPath $OutputRoot) { throw "Output already exists: $OutputRoot" }
[IO.Directory]::CreateDirectory($OutputRoot) | Out-Null
$name = "jian-app-$($element.versionName).apk"
$destination = Join-Path $OutputRoot $name
Copy-Item -LiteralPath $apk -Destination $destination
$hash = (Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash.ToLowerInvariant()
"$hash  $name" | Set-Content -LiteralPath (Join-Path $OutputRoot 'SHA256.txt') -Encoding ascii
[ordered]@{
    apk = $name
    packageName = $metadata.applicationId
    versionCode = $element.versionCode
    versionName = $element.versionName
    size = (Get-Item -LiteralPath $destination).Length
    sha256 = $hash
    signerSha256 = $cert[0]
} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $OutputRoot 'build.json') -Encoding utf8
$feedPath = Join-Path $OutputRoot 'app.json'
$feedBody = [ordered]@{
    schema = 1
    versionName = $element.versionName
    versionCode = $element.versionCode
    tag = "app-v$($element.versionName)"
    notes = $ReleaseNotes
    apk = [ordered]@{ size = (Get-Item -LiteralPath $destination).Length; sha256 = $hash }
    patches = @()
} | ConvertTo-Json -Depth 4
[IO.File]::WriteAllText($feedPath, $feedBody, [Text.UTF8Encoding]::new($false))
& (Join-Path $project 'verify-app-release.ps1') -Apk $destination -Feed $feedPath `
    -Checksum (Join-Path $OutputRoot 'SHA256.txt') -BuildTools (Join-Path $sdk 'build-tools\35.0.0') | Out-Host
Write-Output $destination
