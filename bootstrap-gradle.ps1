$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$version = '8.9'
$cache = Join-Path $env:LOCALAPPDATA 'N0ctivexCam-build'
$dist = Join-Path $cache "gradle-$version"
$gradle = Join-Path $dist 'bin\gradle.bat'
if (!(Test-Path $gradle)) {
  New-Item -ItemType Directory -Force $cache | Out-Null
  $url = "https://services.gradle.org/distributions/gradle-$version-bin.zip"
  $zip = Join-Path $cache "gradle-$version-bin.zip"
  Invoke-WebRequest $url -OutFile $zip
  $expected = (Invoke-RestMethod "$url.sha256").Trim().ToLowerInvariant()
  if ((Get-FileHash $zip -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) { throw 'Checksum SHA256 de Gradle incorrecto' }
  Expand-Archive $zip $cache -Force
  Remove-Item $zip
}
if (!$env:ANDROID_HOME -and (Test-Path "$env:LOCALAPPDATA\Android\Sdk")) { $env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk" }
if (!$env:JAVA_HOME -and (Test-Path 'C:\Program Files\Android\Android Studio\jbr')) { $env:JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' }
& $gradle --no-daemon wrapper --gradle-version $version --distribution-type bin
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& .\gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
exit $LASTEXITCODE
