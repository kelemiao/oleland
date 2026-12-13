# Starts the local test server alone, in a console window of its own, on the port written in
# run-selftest/server/server.properties. For the scenario "release" (../README.md) and for trying the
# mod by hand: server commands can be typed into that window.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File start-server.ps1 [-JavaExe <java.exe>] [-ServerJar <jar>]
#
# The server directory, its world and its settings are those of run-selftest.ps1; that launcher writes
# the settings, and accepts the EULA for a server on 127.0.0.1 only. If the settings are not there yet,
# run-selftest.ps1 -ServerOnly once. Stop the server before a self-test: both use the same directory.
param(
    [string]$JavaExe = '',
    [string]$ServerJar = ''
)
Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
$minecraftVersion = '1.21.11'
$serverDir = Join-Path (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent) 'run-selftest\server'
$properties = Join-Path $serverDir 'server.properties'
if (-not (Test-Path -LiteralPath $properties)) { throw "no $properties : run selftest\run-selftest.ps1 -ServerOnly once; it writes the file" }
if (-not (Test-Path -LiteralPath (Join-Path $serverDir 'eula.txt'))) { throw "no eula.txt in $serverDir : run selftest\run-selftest.ps1 -ServerOnly once" }
$port = [int]((Select-String -LiteralPath $properties -Pattern '^server-port=(\d+)').Matches[0].Groups[1].Value)
# Only a listener counts: the other end of an earlier connection may still be in TIME_WAIT on this port.
if ((netstat -ano | Select-String -Pattern ("127\.0\.0\.1:{0}\s+.*LISTENING" -f $port) | Measure-Object).Count -ne 0) { throw "something listens on port $port already" }

if (-not $JavaExe) {
    # The same Java 21 the launcher looks for.
    $candidates = @()
    if ($env:JAVA_HOME) { $candidates += (Join-Path $env:JAVA_HOME 'bin\java.exe') }
    foreach ($vendorRoot in @("$env:ProgramFiles\Java", "$env:ProgramFiles\Eclipse Adoptium", "$env:ProgramFiles\Microsoft", "$env:ProgramFiles\Temurin")) {
        if (Test-Path -LiteralPath $vendorRoot) {
            $candidates += Get-ChildItem -Path $vendorRoot -Directory -Filter 'jdk-21*' | ForEach-Object { Join-Path $_.FullName 'bin\java.exe' }
        }
    }
    foreach ($candidate in $candidates) {
        if (-not (Test-Path -LiteralPath $candidate -PathType Leaf)) { continue }
        $releaseFile = Join-Path (Split-Path (Split-Path $candidate -Parent) -Parent) 'release'
        if ((Test-Path -LiteralPath $releaseFile) -and (Select-String -LiteralPath $releaseFile -Pattern '^JAVA_VERSION="21\.' -Quiet)) {
            $JavaExe = $candidate
            break
        }
    }
    if (-not $JavaExe) { throw 'No Java 21 runtime was found. Pass -JavaExe <path to java.exe>.' }
}
if (-not $ServerJar) {
    $ServerJar = Join-Path $env:USERPROFILE ".gradle\caches\fabric-loom\$minecraftVersion\minecraft-server.jar"
}
$server = Start-Process -FilePath $JavaExe `
    -ArgumentList '-Xms512M', '-Xmx1G', '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8', '-jar', "`"$ServerJar`"", '--nogui' `
    -WorkingDirectory $serverDir -PassThru
"the test server is starting on 127.0.0.1`:$port (id $($server.Id)); its console is the window that opened"
