<#
Builds one signed release APK per Android version, from Android 10 to Android 17.

Each APK is the same app; what differs is the Android version it declares it was built for
(its "target"). Every one of them installs on Android 10 and newer.

Usage:
    .\build-all.ps1
    .\build-all.ps1 -Only 15,16,17
    .\build-all.ps1 -Version 1.2
    .\build-all.ps1 -SigningProps C:\keys\my-release.properties

Signing: a properties file with storeFile, storePassword, keyAlias and keyPassword. If none is
given, ..\keys\voltrace-release.properties is used when it exists. Failing that, the APKs are
signed with the Android debug key, which is fine for testing but not for publishing.
Output goes to the dist\ folder.
#>
param(
    [string[]]$Only = @(),
    [string]$Version = "",
    [string]$SigningProps = ""
)

$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

# Android version -> API level
$targets = [ordered]@{ "10" = 29; "11" = 30; "12" = 31; "13" = 33; "14" = 34; "15" = 35; "16" = 36; "17" = 37 }

if (-not $env:JAVA_HOME) {
    $localJdk = Join-Path $PSScriptRoot "..\tools\jdk"
    if (Test-Path $localJdk) { $env:JAVA_HOME = (Resolve-Path $localJdk).Path }
}
if (-not $SigningProps) { $SigningProps = Join-Path $PSScriptRoot "..\keys\voltrace-release.properties" }
if (Test-Path $SigningProps) {
    $SigningProps = (Resolve-Path $SigningProps).Path
    $signingArgs = @("-PsigningProps=$SigningProps")
    Write-Host "Signing with the release key described in $SigningProps"
} else {
    $debugKey = Join-Path $env:USERPROFILE ".android\debug.keystore"
    if (-not (Test-Path $debugKey)) { throw "No signing properties and no debug keystore found." }
    $signingArgs = @(
        "-Pandroid.injected.signing.store.file=$debugKey",
        "-Pandroid.injected.signing.store.password=android",
        "-Pandroid.injected.signing.key.alias=androiddebugkey",
        "-Pandroid.injected.signing.key.password=android"
    )
    Write-Host "No release key found: signing with the Android debug key (testing only)." -ForegroundColor Yellow
}

# Version: the -Version argument, or else the default written in app\build.gradle.kts.
$gradleFile = Get-Content (Join-Path $PSScriptRoot "app\build.gradle.kts") -Raw
$version = if ($Version) { $Version } elseif ($gradleFile -match '\?:\s*"([0-9][0-9.]*)"') { $Matches[1] } else { "dev" }
if ($version -notmatch '^[0-9]+(\.[0-9]+){0,2}$') { throw "Version must look like 1.2 or 1.2.3, got: $version" }

$dist = Join-Path $PSScriptRoot "dist"
New-Item -ItemType Directory -Force $dist | Out-Null
$built = @()
$failed = @()

foreach ($android in $targets.Keys) {
    if ($Only.Count -gt 0 -and $Only -notcontains $android) { continue }
    $api = $targets[$android]
    Write-Host "== Android $android (API $api) ==" -ForegroundColor Cyan
    & (Join-Path $PSScriptRoot "gradlew.bat") assembleRelease "-PtargetApi=$api" "-PappVersion=$version" `
        -x lintVitalRelease -x lintVitalAnalyzeRelease -x lintVitalReportRelease `
        @signingArgs --console=plain -q
    if ($LASTEXITCODE -ne 0) {
        Write-Host "Build for Android $android failed." -ForegroundColor Red
        $failed += $android
        continue
    }
    $out = Join-Path $dist "Voltrace-$version-android$android.apk"
    Copy-Item (Join-Path $PSScriptRoot "app\build\outputs\apk\release\app-release.apk") $out -Force
    $built += $out
}

Write-Host ""
foreach ($apk in $built) {
    $hash = (Get-FileHash $apk -Algorithm SHA256).Hash.ToLower()
    "{0}  {1:N1} MB  {2}" -f (Split-Path $apk -Leaf), ((Get-Item $apk).Length / 1MB), $hash
}
if ($failed.Count -gt 0) {
    Write-Host ("Failed: Android " + ($failed -join ", ")) -ForegroundColor Red
    exit 1
}
