# Runs the self-test scenario "release" in a copy of a game installation (made by prepare-game.sh),
# started by hand the way a launcher would: the remapped release jar with the self-test in it, under
# the given Java, joining the local test server. Stops only the client it started itself, by the id
# Start-Process gave it.
#
# The jar is built with the self-test in it:
#
#   ./gradlew :1.21.11:build -Poleland.selftest=release
#
# and the local test server must be running on the port written in run-selftest/server/server.properties
# (start-server.ps1 starts it). A Minecraft window appears on the desktop.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File launch.ps1 -Dest <copy> -Jar <jar> -Run <number>
#       [-Java <java.exe>] [-Xmx 2G] [-TimeoutSeconds 480] [-NoProxy] [-JvmArgsFile <file>]
#
# -JvmArgsFile holds one JVM argument a line, passed on after -Xmx: the settings a player's launcher
# would give (its LatestLaunch.bat has them), to run the jar under the same ones.
param(
    [Parameter(Mandatory = $true)][string]$Dest,
    [Parameter(Mandatory = $true)][string]$Jar,
    [Parameter(Mandatory = $true)][int]$Run,
    [string]$Java = '',
    [string]$Xmx = '2G',
    [int]$TimeoutSeconds = 480,
    [switch]$NoProxy,
    [string]$JvmArgsFile = '',
    [ValidateSet('release', 'realservux')][string]$Scenario = 'release',
    [switch]$RequireCleanExit,
    [string]$AssetsDir = '',
    [string]$ServerProperties = ''
)
Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
$repo = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$game = Join-Path $Dest 'game'
$mods = Join-Path $game 'mods'
$versions = @(Get-ChildItem -LiteralPath (Join-Path $Dest 'versions') -Directory)
if ($versions.Count -ne 1) { throw "expected one version under $Dest\versions, found $($versions.Count)" }
$version = $versions[0].Name
$versionJson = Get-Content -LiteralPath (Join-Path $versions[0].FullName "$version.json") -Raw | ConvertFrom-Json
$assetIndex = $versionJson.assetIndex.id
if (!$AssetsDir) { $AssetsDir = Join-Path $Dest 'assets' }
if (-not $Java) {
    # The Java the player's own launcher runs the game with; failing that, whatever is on the PATH.
    $launchers = Join-Path $env:APPDATA '.minecraft\runtime\java-runtime-epsilon\bin\java.exe'
    $Java = if (Test-Path -LiteralPath $launchers) { $launchers } else { 'java.exe' }
}
New-Item -ItemType Directory -Force -Path $mods, (Join-Path $Dest 'results') | Out-Null
Get-ChildItem -LiteralPath $mods -Filter 'oleland-*.jar' | ForEach-Object { Remove-Item -LiteralPath $_.FullName }
Copy-Item -LiteralPath $Jar -Destination $mods

$properties = if ($ServerProperties) { $ServerProperties } else { Join-Path $repo 'run-selftest\server\server.properties' }
if (-not (Test-Path -LiteralPath $properties)) { throw "no $properties : run selftest\run-selftest.ps1 -ServerOnly once; it writes the file" }
$port = [int]((Select-String -LiteralPath $properties -Pattern '^server-port=(\d+)').Matches[0].Groups[1].Value)
# Only a listener counts: the other end of an earlier connection may still be in TIME_WAIT on this port.
$listening = (netstat -ano | Select-String -Pattern ("127\.0\.0\.1:{0}\s+.*LISTENING" -f $port) | Measure-Object).Count
if ($listening -eq 0) { throw "nothing listens on port $port : the local test server is not running (start-server.ps1)" }

$result = Join-Path $Dest ("results\result-{0}.txt" -f $Run)
$status = Join-Path $Dest ("results\status-{0}.txt" -f $Run)
$argFile = Join-Path $Dest ("results\jvm-args-{0}.txt" -f $Run)
foreach ($stale in @($result, $status)) { if (Test-Path -LiteralPath $stale) { Remove-Item -LiteralPath $stale } }
@("scenario=$Scenario", "port=$port", "result=$result", "status=$status", "timeoutSeconds=$TimeoutSeconds") |
    Set-Content -LiteralPath (Join-Path $game 'oleland-selftest.properties') -Encoding Ascii

function Full([string]$path) { return ($path -replace '\\', '/') }
$cp = [IO.File]::ReadAllText((Join-Path $Dest 'classpath.txt'))
$jvm = @(
    "-Xmx$Xmx", '-XX:HeapDumpPath=MojangTricksIntelDriversForPerformance_javaw.exe_minecraft.exe.heapdump',
    ('"-Djava.library.path=' + (Full (Join-Path $Dest 'natives')) + '"'),
    ('"-Djna.tmpdir=' + (Full (Join-Path $Dest 'natives')) + '"'),
    ('"-Dorg.lwjgl.system.SharedLibraryExtractPath=' + (Full (Join-Path $Dest 'natives')) + '"'),
    ('"-Dio.netty.native.workdir=' + (Full (Join-Path $Dest 'natives')) + '"'),
    '-Dminecraft.launcher.brand=oleland-release-test', '-Dminecraft.launcher.version=1',
    '-Dlog4j2.formatMsgNoLookups=true', '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8'
)
if ($JvmArgsFile) {
    $jvm += @(Get-Content -LiteralPath $JvmArgsFile | ForEach-Object { $_.Trim() } | Where-Object { $_ -and -not $_.StartsWith('#') })
}
if (-not $NoProxy) {
    # What other mods would fetch for themselves is not wanted from a test: HTTP goes nowhere.
    $jvm += @('-Dhttp.proxyHost=127.0.0.1', '-Dhttp.proxyPort=9', '-Dhttps.proxyHost=127.0.0.1', '-Dhttps.proxyPort=9', '-Dhttp.nonProxyHosts=localhost|127.*')
}
# As a launcher starts Fabric: the system property names the game's entry class, and KnotClient is the
# main class. Written as two words, "net.minecraft.client.main.Main" would be taken for the main class,
# and the game would start without Fabric Loader and without a single mod (run 291).
$jvm += @('-cp', ('"' + $cp + '"'), '"-DFabricMcEmu=net.minecraft.client.main.Main"', $versionJson.mainClass)
$gameArgs = @(
    '--username', 'OlelandRelease', '--version', ('"' + $version + '"'), '--gameDir', ('"' + (Full $game) + '"'),
    '--assetsDir', ('"' + (Full $AssetsDir) + '"'), '--assetIndex', $assetIndex,
    '--uuid', '2e4a5c6d0000aaaabbbbccccdddd0001', '--accessToken', '0', '--userType', 'legacy', '--versionType', 'release',
    '--width', '854', '--height', '480'
)
[IO.File]::WriteAllText($argFile, (($jvm + $gameArgs) -join "`n"), (New-Object Text.UTF8Encoding($false)))

$latest = Join-Path $game 'logs\latest.log'
if (Test-Path -LiteralPath $latest) { Remove-Item -LiteralPath $latest }
$out = Join-Path $Dest ("results\stdout-{0}.log" -f $Run)
$err = Join-Path $Dest ("results\stderr-{0}.log" -f $Run)
$client = Start-Process -WindowStyle Hidden -FilePath $Java -ArgumentList ('@"' + $argFile + '"') -WorkingDirectory $game -RedirectStandardOutput $out -RedirectStandardError $err -PassThru
if ($RequireCleanExit) { $nativeProcessHandle = $client.Handle }
"client started: id $($client.Id), $Java, port $port, xmx $Xmx, result $result"
$sw = [Diagnostics.Stopwatch]::StartNew()
function Says([string]$pattern) {
    if (-not (Test-Path -LiteralPath $latest)) { return $false }
    return [bool](Select-String -LiteralPath $latest -Pattern $pattern -Quiet)
}
$loaded = $false
# The mod says so itself as it starts. Without that line the game may be running without Fabric Loader.
while ($sw.Elapsed.TotalSeconds -lt 300 -and -not $client.HasExited -and -not (Says 'Oleland [0-9.]+ for Minecraft [0-9.]+ initialising')) {
    if ((Says 'Created: .*atlas') -or (Says '\[selftest\]')) { break }
    Start-Sleep -Seconds 2
}
if (Says 'Oleland [0-9.]+ for Minecraft [0-9.]+ initialising') {
    $loaded = $true
    "  Oleland is loaded, {0:0.0} s after the start" -f $sw.Elapsed.TotalSeconds
} else {
    '  OLELAND IS NOT LOADED: the game came up without the mod (see the argument file); the client is stopped'
}
while ($loaded -and $sw.Elapsed.TotalSeconds -lt $TimeoutSeconds -and -not (Test-Path -LiteralPath $result) -and -not $client.HasExited) { Start-Sleep -Seconds 3 }
Start-Sleep -Seconds 3
if (-not $loaded) {
    if (-not $client.HasExited) { Stop-Process -Id $client.Id }
    'OUTCOME NOT LOADED'
} elseif (-not (Test-Path -LiteralPath $result) -and -not $client.HasExited) {
    "no result after $TimeoutSeconds s : the client is stopped (id $($client.Id))"
    Stop-Process -Id $client.Id
    'OUTCOME TIMEOUT'
} elseif (Test-Path -LiteralPath $result) {
    Get-Content -LiteralPath $result | ForEach-Object { "  $_" }
} else {
    "the client went away by itself with exit code $($client.ExitCode), and wrote no result"
    'OUTCOME GONE'
}
if (Test-Path -LiteralPath $latest) {
    Copy-Item -LiteralPath $latest -Destination (Join-Path $Dest ("results\client-{0}.log" -f $Run)) -Force
    "--- errors and Oleland lines in the client log:"
    Select-String -LiteralPath $latest -Pattern 'ERROR|Oleland|FATAL|Mixin|Caused by' | Select-Object -First 60 |
        ForEach-Object { $_.Line.Substring(0, [Math]::Min(300, $_.Line.Length)) }
}
foreach ($folder in @('crash-reports', 'debug')) {
    $path = Join-Path $game $folder
    if (Test-Path -LiteralPath $path) { Get-ChildItem -LiteralPath $path | ForEach-Object { "$folder : $($_.Name)" } }
}

if ($RequireCleanExit) {
    if (!$client.WaitForExit(45000)) {
        $client.Kill()
        $client.WaitForExit()
        throw 'The isolated test client did not exit by itself'
    }
    $client.Refresh()
    if (!$loaded -or !(Test-Path -LiteralPath $result) -or $null -eq $client.ExitCode -or $client.ExitCode -ne 0 -or
        (Get-Content -LiteralPath $result -TotalCount 1) -cne 'PASS') {
        throw "The actual client did not complete successfully (exit $($client.ExitCode))"
    }
    Write-Output 'MATRIX CLEAN CLIENT EXIT 0'
}
