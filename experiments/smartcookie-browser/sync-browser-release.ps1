#Requires -Version 7.2
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidatePattern('^[0-9]{1,8}(\.[0-9]{1,8}){1,3}$')][string]$Version,
    [string]$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path,
    [string]$Incoming,
    [switch]$VerifyOnline
)

$ErrorActionPreference = 'Stop'
if (!$Incoming) { $Incoming = [IO.Path]::GetFullPath((Join-Path $ProjectRoot '../网站/jian/incoming/browser')) }
$folder = Join-Path $ProjectRoot "应用版本/简浏览器_$Version"
$record = Join-Path $ProjectRoot "work/public-browser-$Version"
$receipt = Get-Content -Raw -LiteralPath "$record/published.json" | ConvertFrom-Json
$tag = "browser-v$Version"
$github = 'https://github.com/yan450863-ui/jian-app/releases'
$releaseUrl = "$github/tag/$tag"
$apk = "jian-browser-$Version-arm64.apk"
$notes = "RELEASE_NOTES_BROWSER_$Version.md"
$feedPath = "$record/browser.json"
$feed = Get-Content -Raw -LiteralPath $feedPath | ConvertFrom-Json
$asset = $feed.assets.'arm64-v8a'
$code = $feed.versionCode
if ($receipt.Tag -cne $tag -or !$receipt.PublishedAt -or $receipt.Url -cne $releaseUrl -or
    $feed.schema -ne 1 -or $feed.versionName -cne $Version -or $code -isnot [long] -or $code -lt 1 -or
    $asset.size -lt 1 -or $asset.size -gt 350MB -or $asset.sha256 -cnotmatch '^[0-9a-f]{64}$') {
    throw '缺少匹配的正式发行记录或 ARM64 清单。'
}
foreach ($name in @($apk, $notes, 'SHA256.txt')) {
    $item = Get-Item -LiteralPath "$folder/$name"
    $remote = @($receipt.Assets | Where-Object name -CEQ $name)
    $digest = (Get-FileHash -LiteralPath $item.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($remote.Count -ne 1 -or $remote[0].browser_download_url -cne "$github/download/$tag/$name" -or
        $remote[0].size -ne $item.Length -or $remote[0].digest -cne "sha256:$digest") { throw "正式发行附件不匹配 $name" }
    if ($name -ceq $apk -and ($asset.sha256 -cne $digest -or $asset.size -ne $item.Length)) { throw '清单与安装包不符。' }
}

function Assert-BrowserFeed([string]$Address) {
    $online = Invoke-RestMethod -Uri $Address -MaximumRedirection 0 -TimeoutSec 15
    $arm = $online.assets.'arm64-v8a'
    if ($online.schema -ne 1 -or $online.versionCode -ne $code -or $online.versionName -cne $Version -or
        $arm.size -ne $asset.size -or $arm.sha256 -ine $asset.sha256) { throw "线上清单不同步 $Address" }
}
Assert-BrowserFeed 'https://raw.githubusercontent.com/yan450863-ui/jian-app/main/updates/browser.json'
if ($VerifyOnline) {
    Assert-BrowserFeed 'https://jian.sugardot.top/updates/browser.json'
    $check = Join-Path $record ("site-{0}.apk" -f [guid]::NewGuid())
    try {
        Invoke-WebRequest 'https://jian.sugardot.top/download/browser' -OutFile $check -TimeoutSec 240 -MaximumRedirection 5
        if ((Get-Item -LiteralPath $check).Length -ne $asset.size -or
            (Get-FileHash -LiteralPath $check -Algorithm SHA256).Hash -ine $asset.sha256) { throw '官网下载结果与正式 APK 不符。' }
        Write-Output "官网清单和完整安装包已核对，GitHub 清单一致。$Version / $code"
    } finally {
        if (Test-Path -LiteralPath $check -PathType Leaf) { Remove-Item -LiteralPath $check }
    }
    return
}

$tools = Join-Path $PSScriptRoot 'tools/sdk/build-tools/37.0.0'
$previousJava = $env:JAVA_HOME
Push-Location -LiteralPath $folder
try {
    $env:JAVA_HOME = Join-Path $PSScriptRoot 'tools/jdk'
    $cert = & "$tools/apksigner.bat" verify --print-certs $apk
    $signers = @($cert | Select-String 'certificate SHA-256 digest: ([0-9a-fA-F]{64})')
    if ($LASTEXITCODE -ne 0 -or $signers.Count -ne 1 -or
        $signers[0].Matches[0].Groups[1].Value -ine '7733d5dc51949ba56fb4981bc493dabffbe2043450113b34d19c2ba94a933910') { throw '发行签名不匹配。' }
    $info = & "$tools/aapt.exe" dump badging $apk
    $identity = "package: name='cn.jianbrowser.smartcookielab' versionCode='$code' versionName='$Version' "
    if ($LASTEXITCODE -ne 0 -or !$info[0].StartsWith($identity) -or $info -cnotcontains "native-code: 'arm64-v8a'") { throw '安装包身份、版本或架构不匹配。' }
} finally {
    Pop-Location
    $env:JAVA_HOME = $previousJava
}

$install = Get-Content -LiteralPath "$folder/安装说明.md" -Raw
if (!$install.Contains($Version) -or !$install.Contains($apk) -or $install -notmatch '[\u4e00-\u9fff]') { throw '请先准备本版中文安装说明。' }
$readme = @"
# 简浏览器 $Version 正式版

版本号 $Version，versionCode $code，ARM64。[$apk]($apk) 共 $($asset.size) 字节。

SHA-256 ``$($asset.sha256)``

[GitHub 发行页]($releaseUrl) · [更新清单](browser.json) · [中文更新说明]($notes) · [安装说明](安装说明.md)
"@
[IO.Directory]::CreateDirectory($Incoming) | Out-Null
if (Test-Path -LiteralPath "$Incoming/browser.json") {
    $current = Get-Content -LiteralPath "$Incoming/browser.json" -Raw | ConvertFrom-Json
    if ($current.versionCode -gt $code -or ($current.versionCode -eq $code -and
        ($current.versionName -cne $Version -or $current.assets.'arm64-v8a'.sha256 -ine $asset.sha256))) { throw '接收目录已有更新版本或同版本不同内容。' }
}
foreach ($name in @($apk, $notes, 'SHA256.txt', '安装说明.md')) {
    $target = Join-Path $Incoming $name
    if ((Test-Path -LiteralPath $target) -and (Get-FileHash -LiteralPath $target).Hash -eq (Get-FileHash -LiteralPath "$folder/$name").Hash) { continue }
    if ($name -eq $apk -and (Test-Path -LiteralPath $target)) { throw '已有同名不同摘要的安装包。' }
    [IO.File]::Copy("$folder/$name", $target, $true)
}
if ((Get-FileHash -LiteralPath "$Incoming/$apk").Hash -ine $asset.sha256) { throw '交付包摘要不匹配。' }
[IO.File]::WriteAllText("$Incoming/README.md", $readme)
# 先放齐公开文件，最后让接收端看到新清单。
[IO.File]::Copy($feedPath, "$Incoming/browser.json", $true)
Write-Output "已交付 $Version / $code 到 $Incoming。官网部署后使用 -VerifyOnline 核对。"
