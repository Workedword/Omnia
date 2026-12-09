# Incremental update build for the Omnia television APK.
# See docs/BUILD-UPDATE.md for the reasoning. Summary: one worktree per branch, never switch
# branches here, never delete app/build/generated, and use -Cold only when a rebuild is unavoidable.

param(
    [string]$Abi = 'armeabi-v7a',
    [int]$BuildNumber = 0,
    [string]$VersionName = '',
    [switch]$Cold
)

$ErrorActionPreference = 'Stop'
# The script lives at the repo root, but tolerate being run from a subfolder too.
$root = if (Test-Path (Join-Path $PSScriptRoot 'gradlew.bat')) { $PSScriptRoot } else { Split-Path -Parent $PSScriptRoot }
Set-Location $root

function Stop-IfBuilding {
    $busy = Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction SilentlyContinue |
        Where-Object { $_.CommandLine -match 'GradleDaemon|gradlew|kotlin' }
    if ($busy) {
        throw "A Gradle or Kotlin JVM is already running (pid $($busy.ProcessId -join ',')). Let it finish: two builds at once is what exhausts memory."
    }
}

Stop-IfBuilding

$jdk = 'C:\Users\rajm7\Documents\Codex\2026-10-28\ca\nexa-firestick-debug\windows-build\jdk-17.0.21.0.2+1'
if (Test-Path $jdk) { $env:JAVA_HOME = $jdk }
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$goBin = 'C:\Users\rajm7\AppData\Local\Temp\opencode\go1.27.3\go\bin'
if (Test-Path $goBin) { $env:PATH = "$goBin;$env:PATH" }

# Signing: a real release key when one is configured outside the repository, otherwise the
# public Android debug defaults so a local test build still works.
$releaseKeystore = 'C:\dev\omnia-signing\omnia-release.jks'
$releasePasswordFile = 'C:\dev\omnia-signing\omnia-release.password.txt'
if (-not $env:NUVIO_RELEASE_STORE_FILE -and (Test-Path $releaseKeystore) -and (Test-Path $releasePasswordFile)) {
    $env:NUVIO_RELEASE_STORE_FILE = $releaseKeystore
    $env:NUVIO_RELEASE_KEY_ALIAS = 'omnia'
    $env:NUVIO_RELEASE_STORE_PASSWORD = (Get-Content $releasePasswordFile -Raw).Trim()
    $env:NUVIO_RELEASE_KEY_PASSWORD = $env:NUVIO_RELEASE_STORE_PASSWORD
    Write-Host "Signing with the Omnia release key (outside the repository)." -ForegroundColor Cyan
} else {
    $env:NUVIO_RELEASE_STORE_FILE = Join-Path $env:USERPROFILE '.android\debug.keystore'
    $env:NUVIO_RELEASE_KEY_ALIAS = 'androiddebugkey'
    $env:NUVIO_RELEASE_STORE_PASSWORD = 'android'
    $env:NUVIO_RELEASE_KEY_PASSWORD = 'android'
}

$args = @(':app:assembleFullDebug', "-Pandroid.injected.build.abi=$Abi", '-x', 'lintVitalFullDebug')
if ($BuildNumber -gt 0) { $args += "-PlivetvBuildNumber=$BuildNumber" }
if ($VersionName) { $args += "-PlivetvVersionName=$VersionName" }

# A version change invalidates resource and manifest outputs, which is enough extra work to OOM a
# 4096m build (measured: "Java heap space" at 11m36s). Treat a version bump as the cold case.
$versioned = ($BuildNumber -gt 0 -or $VersionName)
if ($versioned -and -not $Cold) {
    Write-Host "Version bump requested: using the 6144m heap for this build, because a version change forces rework that 4096m cannot finish." -ForegroundColor Yellow
    $Cold = $true
}
if ($Cold) { $args += '-Dorg.gradle.jvmargs=-Xmx6144m -XX:MaxMetaspaceSize=1024m' }

Write-Host "Building $Abi$(if($Cold){' cold, 6144m'}else{' incrementally'})..." -ForegroundColor Cyan
$started = Get-Date
& .\gradlew.bat @args --console=plain
if ($LASTEXITCODE -ne 0) { throw "Build failed with exit code $LASTEXITCODE." }
$took = [int]((Get-Date) - $started).TotalSeconds

$apk = Get-ChildItem 'app\build' -Recurse -Filter "app-full-$Abi-debug.apk" -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $apk) { throw "Build succeeded but no $Abi APK was found under app\build." }

$dist = Join-Path $root 'dist'
New-Item -ItemType Directory -Force -Path $dist | Out-Null
$version = if ($VersionName) { $VersionName } else { '0.4.0' }
if ($BuildNumber -gt 0) { $version = "$version+b$BuildNumber" }
$name = "omnia-$version-$Abi.apk"
$target = Join-Path $dist $name
Copy-Item $apk.FullName $target -Force
$hash = (Get-FileHash $target -Algorithm SHA256).Hash.ToLower()
"$hash  $name" | Out-File -Encoding ascii (Join-Path $dist 'SHA256SUMS.txt')

Write-Host "`nBuilt in ${took}s" -ForegroundColor Green
Write-Host "  artifact: dist\$name"
Write-Host "  bytes:    $((Get-Item $target).Length)"
Write-Host "  sha256:   $hash"
Write-Host "`nNow verify it before handing it over:"
Write-Host "  aapt2 dump badging   - package, label on every locale, native-code $Abi only"
Write-Host "  apksigner verify     - exit 0, signer CN=Android Debug"
Write-Host "  mtime after the last commit, and only one real APK in dist/"
