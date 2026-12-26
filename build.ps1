param(
    [string]$Sdk,
    [string]$Jdk = $env:JAVA_HOME
)

$ErrorActionPreference = 'Stop'
if (-not $Sdk) {
    $Sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT,
        "$env:LOCALAPPDATA\Android\Sdk", 'F:\AndroidBuild\android-sdk') |
        Where-Object { $_ -and (Test-Path -LiteralPath "$_\platforms\android-36\android.jar") -and
            (Test-Path -LiteralPath "$_\build-tools\36.0.0\aapt2.exe") } |
        Select-Object -First 1
}
if (-not $Sdk) { throw 'Set -Sdk to an Android SDK with Platform 36 and Build Tools 36.0.0.' }
if (-not $Jdk) { throw 'Set JAVA_HOME or provide -Jdk pointing to JDK 17 or later.' }

$env:JAVA_HOME = $Jdk
$bin = Join-Path $Jdk 'bin'
$sdkTools = Join-Path $Sdk 'build-tools\36.0.0'
$androidJar = Join-Path $Sdk 'platforms\android-36\android.jar'
$source = Join-Path $PSScriptRoot 'app\src\main'
$build = Join-Path $PSScriptRoot 'build'
$work = Join-Path $build ('work-' + [guid]::NewGuid().ToString('N'))
$classes = Join-Path $work 'classes'
$dex = Join-Path $work 'dex'
$gen = Join-Path $work 'gen'
New-Item -ItemType Directory -Path $classes, $dex, $gen -Force | Out-Null

function Invoke-BuildCommand {
    param([string]$Program, [string[]]$Arguments)
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed with exit code $LASTEXITCODE" }
}

$unsigned = Join-Path $work 'unsigned.apk'
$aligned = Join-Path $work 'aligned.apk'
$signed = Join-Path $work 'signed.apk'
$apk = Join-Path $build 'video-downloader.apk'
$keystore = Join-Path $build 'local-signing.p12'

try {
    # The native build tools on Windows can fail on absolute paths containing non-ASCII characters.
    Push-Location -LiteralPath $work
    try {
        Invoke-BuildCommand "$sdkTools\aapt2.exe" @('compile', '--dir', '..\..\app\src\main\res',
            '-o', 'resources.zip')
        Invoke-BuildCommand "$sdkTools\aapt2.exe" @('link', '-I', $androidJar, '--manifest',
            '..\..\app\src\main\AndroidManifest.xml', '--java', 'gen', '-o', 'unsigned.apk', 'resources.zip')
    } finally {
        Pop-Location
    }
    $sources = @(Get-ChildItem -LiteralPath "$source\java" -Filter '*.java' -Recurse |
        ForEach-Object FullName) + @(Get-ChildItem -LiteralPath $gen -Filter '*.java' -Recurse |
        ForEach-Object FullName)
    Invoke-BuildCommand "$bin\javac.exe" (@('--release', '11', '-encoding', 'UTF-8',
        '-classpath', $androidJar, '-d', $classes) + $sources)
    Invoke-BuildCommand "$bin\jar.exe" @('--create', '--file', "$work\classes.jar", '-C', $classes, '.')
    Invoke-BuildCommand "$sdkTools\d8.bat" @('--min-api', '29', '--lib', $androidJar,
        '--output', $dex, "$work\classes.jar")
    Invoke-BuildCommand "$bin\jar.exe" @('--update', '--file', $unsigned, '-C', $dex, 'classes.dex')
    Push-Location -LiteralPath $work
    try {
        Invoke-BuildCommand "$sdkTools\zipalign.exe" @('-f', '4', 'unsigned.apk', 'aligned.apk')
    } finally {
        Pop-Location
    }
    if (-not (Test-Path -LiteralPath $keystore)) {
        Invoke-BuildCommand "$bin\keytool.exe" @('-genkeypair', '-keystore', $keystore,
            '-alias', 'local-build', '-storetype', 'PKCS12', '-storepass', 'android',
            '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000', '-dname', 'CN=Local Android Build')
    }
    Invoke-BuildCommand "$sdkTools\apksigner.bat" @('sign', '--ks', $keystore,
        '--ks-key-alias', 'local-build', '--ks-pass', 'pass:android', '--out', $signed, $aligned)
    Invoke-BuildCommand "$sdkTools\apksigner.bat" @('verify', '--verbose', $signed)
    Move-Item -LiteralPath $signed -Destination $apk -Force
    Write-Output $apk
} finally {
    $verifiedBuild = (Resolve-Path -LiteralPath $build).ProviderPath
    $verifiedWork = (Resolve-Path -LiteralPath $work).ProviderPath
    if ($verifiedWork.StartsWith($verifiedBuild + '\work-', [StringComparison]::OrdinalIgnoreCase)) {
        Remove-Item -LiteralPath $verifiedWork -Recurse -Force
    }
}
