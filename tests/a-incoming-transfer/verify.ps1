$ErrorActionPreference='Stop'
$project=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..')).Path
$app=Join-Path $project 'apps\简应用\制作文件'
$output=Join-Path $project 'work\A-incoming-transfer'
New-Item -ItemType Directory -Path (Join-Path $output 'classes') -Force | Out-Null
$jdk=Join-Path $app 'tools\jdk\jdk-17.0.20.1+1\bin'
$source=Join-Path $app 'app\src\main\java\cn\jianapp'
$core=Join-Path $source 'IncomingTransfer.java'
& (Join-Path $jdk 'javac.exe') '-encoding' 'UTF-8' '--release' '17' '-d' (Join-Path $output 'classes') $core (Join-Path $source 'IncomingNativeMove.java') (Join-Path $PSScriptRoot 'IncomingTransferTests.java')
if($LASTEXITCODE -ne 0){throw 'Core compile failed'}
& (Join-Path $jdk 'java.exe') '-cp' (Join-Path $output 'classes') 'IncomingTransferTests' | Tee-Object -FilePath (Join-Path $output 'core-tests.txt')
if($LASTEXITCODE -ne 0){throw 'Core tests failed'}
$classpath=@((Join-Path $app 'tools\sdk\platforms\android-35\android.jar'),(Join-Path $app 'common\build\intermediates\compile_library_classes_jar\debug\bundleLibCompileToJarDebug\classes.jar'),(Join-Path $app 'app\build\intermediates\javac\debug\compileDebugJavaWithJavac\classes'),(Join-Path $project 'shared\android-ui\build\intermediates\compile_library_classes_jar\debug\bundleLibCompileToJarDebug\classes.jar')) -join ';'
$sources=@($core,(Join-Path $source 'IncomingNativeMove.java'),(Join-Path $source 'IncomingDocumentTransfer.java'),(Join-Path $source 'IncomingDocumentMove.java'),(Join-Path $source 'IncomingFileActivity.java'))
& (Join-Path $jdk 'javac.exe') '-encoding' 'UTF-8' '--release' '17' '-cp' $classpath '-d' (Join-Path $output 'classes') @sources *>&1 | Tee-Object -FilePath (Join-Path $output 'android-compile.txt')
if($LASTEXITCODE -ne 0){throw 'Android targeted compile failed'}
'PASS SDK35 Incoming Activity and production transfer helpers (no Gradle/ADB/device execution)' | Tee-Object -FilePath (Join-Path $output 'android-compile.txt') -Append
$device=@(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'device\cn\jianapp') -File -Filter '*.java' | ForEach-Object FullName)
& (Join-Path $jdk 'javac.exe') '-encoding' 'UTF-8' '--release' '17' '-cp' ($classpath+';'+(Join-Path $output 'classes')) '-d' (Join-Path $output 'classes') @device *>&1 | Tee-Object -FilePath (Join-Path $output 'device-source-compile.txt')
if($LASTEXITCODE -ne 0){throw 'Device fixture source compile failed'}
'PASS SDK35 real DocumentsProvider fixture and runner source (not device execution)' | Tee-Object -FilePath (Join-Path $output 'device-source-compile.txt') -Append
$sources | ForEach-Object {Get-FileHash -LiteralPath $_ -Algorithm SHA256} | Select-Object Path,Hash | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $output 'source-sha256.json') -Encoding utf8
