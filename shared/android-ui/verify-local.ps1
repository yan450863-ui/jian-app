# SPDX-License-Identifier: Apache-2.0
# Isolated SDK resource / Java check only; does not invoke Gradle, adb, or an emulator.
param(
    [Parameter(Mandatory = $true)][string]$SdkRoot,
    [Parameter(Mandatory = $true)][string]$JdkRoot,
    [string]$BuildToolsVersion = '35.0.0'
)
$ErrorActionPreference = 'Stop'
$moduleRoot = $PSScriptRoot
$androidJar = Join-Path $SdkRoot 'platforms\android-35\android.jar'
$aaptPath = Join-Path $SdkRoot "build-tools\$BuildToolsVersion\aapt2.exe"
$javacPath = Join-Path $JdkRoot 'bin\javac.exe'
foreach ($toolPath in @($androidJar, $aaptPath, $javacPath)) {
    if (-not (Test-Path -LiteralPath $toolPath -PathType Leaf)) { throw "Missing tool: $toolPath" }
}
$checkRoot = Join-Path $moduleRoot 'work\verification'
New-Item -ItemType Directory -Path $checkRoot,(Join-Path $checkRoot 'generated'),(Join-Path $checkRoot 'classes') -Force | Out-Null
$report = [Collections.Generic.List[string]]::new()
Push-Location -LiteralPath $moduleRoot
try {
    # Android's Windows resource tools can fail on non-ASCII absolute arguments.
    # Use relative module inputs; keep the installed SDK/JDK paths supplied by caller.
    [IO.File]::WriteAllText((Join-Path $checkRoot 'AndroidManifest.xml'),
            '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="cn.jianui" />',
            [Text.UTF8Encoding]::new($false))
    & $aaptPath compile --dir 'src/main/res' -o 'work/verification/resources.zip'
    if ($LASTEXITCODE -ne 0) { throw 'AAPT2 compile failed' }
    $report.Add('PASS: AAPT2 resource compile (SDK build-tools ' + $BuildToolsVersion + ')')
    & $aaptPath link -I $androidJar --manifest 'work/verification/AndroidManifest.xml' --java 'work/verification/generated' --min-sdk-version 26 --target-sdk-version 35 -o 'work/verification/resources.apk' 'work/verification/resources.zip'
    if ($LASTEXITCODE -ne 0) { throw 'AAPT2 link failed' }
    $report.Add('PASS: AAPT2 resource link, minSdk 26 / targetSdk 35')
    $javaInputs = @('src/main/java/cn/jianui/JianUi.java', 'src/main/java/cn/jianui/JianIcons.java',
            'work/verification/generated/cn/jianui/R.java', 'examples/UiExampleActivity.java')
    & $javacPath -encoding UTF-8 -source 17 -target 17 -Xlint:all -classpath $androidJar -d 'work/verification/classes' @javaInputs
    if ($LASTEXITCODE -ne 0) { throw 'Java compile failed' }
    $report.Add('PASS: Java 17 compile against SDK 35, including generated R and example Activity')

    $baselineRoot = [IO.Path]::GetFullPath((Join-Path $moduleRoot '..\..\apps\简应用\制作文件'))
    $icons = @(Get-ChildItem -LiteralPath 'src\main\res\drawable' -Filter 'jian_ui_ic_*.xml')
    foreach ($icon in $icons) {
        $baseline = Join-Path $baselineRoot ('app\src\main\res\drawable\' + $icon.Name.Replace('jian_ui_ic_', 'ic_ui_'))
        if ((Get-FileHash -LiteralPath $icon.FullName).Hash -ne (Get-FileHash -LiteralPath $baseline).Hash) {
            throw ('Baseline icon differs: ' + $icon.Name)
        }
    }
    $oldLicense = Join-Path $baselineRoot 'common\src\main\assets\licenses\lucide\LICENSE.txt'
    $newLicense = Join-Path $moduleRoot 'src\main\assets\licenses\jian-ui\lucide\LICENSE.txt'
    if ((Get-FileHash -LiteralPath $oldLicense).Hash -ne (Get-FileHash -LiteralPath $newLicense).Hash) {
        throw 'Lucide license differs from baseline'
    }
    $report.Add('PASS: ' + $icons.Count + ' vectors and Lucide license match baseline SHA256')
    $java = (Get-Content -LiteralPath 'src\main\java\cn\jianui\JianUi.java' -Raw) +
            (Get-Content -LiteralPath 'src\main\java\cn\jianui\JianIcons.java' -Raw)
    if ($java -match 'cn\.jianapp|import androidx\.|import com\.google\.android\.material\.') {
        throw 'Unexpected host or external UI dependency'
    }
    $report.Add('PASS: no host cn.jianapp / AndroidX / Material imports')
    $report.Add('NOT RUN: Gradle, D8/R8, APK integration, emulator, device, visual or TalkBack validation')
    $report | Set-Content -LiteralPath (Join-Path $checkRoot 'result.txt') -Encoding UTF8
    $report
} finally {
    Pop-Location
}
