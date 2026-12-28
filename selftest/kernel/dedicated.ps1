# Run only with a trusted, already installed 1.21.11 vanilla or Fabric test server.
param([Parameter(Mandatory=$true)][string]$Template, [string]$Java = (Get-Command java.exe).Source,
      [string]$BridgeJar, [string]$FixtureJar, [string]$LegacyBridgeJar, [switch]$SnapshotTest, [switch]$GroupTest, [switch]$PlayerTest, [switch]$CombinedTest, [switch]$SignalTest)
if ($CombinedTest) { $PlayerTest = $true }
if ($SignalTest -and ($PlayerTest -or $CombinedTest -or $SnapshotTest -or $GroupTest -or !$BridgeJar -or !$FixtureJar)) {
    throw 'Signal test requires the bridge and fixture alone'
}
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$kernel = Join-Path $root 'src/main/java/io/github/kelemiao/oleland/kernel'
$source = (Resolve-Path -LiteralPath $Template).Path
$work = Join-Path $root ('build/kernel-tests/dedicated-' + [guid]::NewGuid().ToString('N'))
$server = Join-Path $work 'server'
New-Item -ItemType Directory -Path $server | Out-Null
Write-Output "Test directory $work"
foreach ($name in 'server.jar','eula.txt','libraries','versions','.fabric','mods','config') {
    $path = Join-Path $source $name
    if (Test-Path -LiteralPath $path) { Copy-Item -LiteralPath $path -Destination $server -Recurse }
}
if ($PlayerTest -and ($GroupTest -or $SnapshotTest -or !$BridgeJar -or !$FixtureJar)) {
    throw 'Player test requires the bridge and fixture alone'
}
$socket = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
$socket.Start()
try { $port = $socket.LocalEndpoint.Port } finally { $socket.Stop() }
# Only this isolated, one-player loopback fixture accepts an offline test profile.
$online = if ($PlayerTest) { 'false' } else { 'true' }
@('server-ip=127.0.0.1',"server-port=$port",'level-name=world','level-type=minecraft\:flat',
  'generator-settings={"biome":"minecraft:plains","layers":[{"height":1,"block":"minecraft:bedrock"},{"height":3,"block":"minecraft:dirt"}]}',
  'enable-rcon=false','enable-query=false','management-server-enabled=false','view-distance=3',
  'simulation-distance=3','max-players=1',"online-mode=$online",'level-seed=195421','generate-structures=false') |
    Set-Content -LiteralPath (Join-Path $server 'server.properties') -Encoding Ascii
if ($GroupTest) { $SnapshotTest = $true }
if ($SnapshotTest -and (!$BridgeJar -or !$FixtureJar)) { throw 'Snapshot test requires -BridgeJar and -FixtureJar' }
$fixture = 'DedicatedBackendTest'
if ($BridgeJar) {
    $fixture = if ($SignalTest) { 'SignalProcessTest' } elseif ($SnapshotTest) { 'SnapshotProcessTest' } else { 'FabricProcessTest' }
    $mods = Join-Path $server 'mods'
    New-Item -ItemType Directory -Path $mods -Force | Out-Null
    Copy-Item -LiteralPath $BridgeJar -Destination (Join-Path $mods 'oleland-fabric-bridge.jar')
    if ($SnapshotTest -or $SignalTest) {
        Copy-Item -LiteralPath $FixtureJar -Destination (Join-Path $mods 'oleland-bridge-fixture.jar')
        if ($GroupTest -or $SignalTest) { New-Item -ItemType File -Path (Join-Path $server 'oleland-adjacent.fixture') | Out-Null }
    }
}
if ($SnapshotTest) {
    # Clean siblings use the same runtime. Only the in-memory snapshot crosses between worlds.
    $targets = @('target','powered')
    if ($GroupTest) { $targets += 'extending','retracting','delayed' }
    foreach ($dest in $targets) { Copy-Item -LiteralPath $server -Destination (Join-Path $work $dest) -Recurse }
}
$files = (Get-ChildItem -LiteralPath "$kernel/execution" -Filter '*.java').FullName
if ($PlayerTest) {
    # Copy before installing the source fixture. The receiver has only the production bridge.
    $target = Join-Path $work 'player-target'
    Copy-Item -LiteralPath $server -Destination $target -Recurse
    if ($CombinedTest) {
        Copy-Item -LiteralPath $server -Destination (Join-Path $work 'player-motion') -Recurse
        Copy-Item -LiteralPath $server -Destination (Join-Path $work 'player-context-legacy') -Recurse
        $contextDrift=Join-Path $work 'player-context-drift'
        Copy-Item -LiteralPath $server -Destination $contextDrift -Recurse
        Copy-Item -LiteralPath $FixtureJar -Destination (Join-Path $contextDrift 'mods/oleland-bridge-fixture.jar')
        New-Item -ItemType File -Path (Join-Path $contextDrift 'oleland-context-drift.fixture') | Out-Null
        if($LegacyBridgeJar){
            $old=Join-Path $work 'player-context-old'
            Copy-Item -LiteralPath $server -Destination $old -Recurse
            Copy-Item -LiteralPath $LegacyBridgeJar -Destination (Join-Path $old 'mods/oleland-fabric-bridge.jar') -Force
        }
        $drift = Join-Path $work 'player-drift'
        Copy-Item -LiteralPath $server -Destination $drift -Recurse
        Copy-Item -LiteralPath $FixtureJar -Destination (Join-Path $drift 'mods/oleland-bridge-fixture.jar')
        New-Item -ItemType File -Path (Join-Path $drift 'oleland-drift.fixture') | Out-Null
        New-Item -ItemType File -Path (Join-Path $server 'oleland-adjacent.fixture') | Out-Null
    } else {
        Copy-Item -LiteralPath $server -Destination (Join-Path $work 'player-invalid') -Recurse
        Copy-Item -LiteralPath $server -Destination (Join-Path $work 'player-legacy') -Recurse
        if ($LegacyBridgeJar) {
            $old = Join-Path $work 'player-old'
            Copy-Item -LiteralPath $server -Destination $old -Recurse
            Copy-Item -LiteralPath $LegacyBridgeJar -Destination (Join-Path $old 'mods/oleland-fabric-bridge.jar') -Force
        }
    }
    New-Item -ItemType File -Path (Join-Path $server 'oleland-player.fixture') | Out-Null
    Copy-Item -LiteralPath $FixtureJar -Destination (Join-Path $mods 'oleland-bridge-fixture.jar')
    $cache = Join-Path $root '.gradle/loom-cache'
    $mapped = Get-ChildItem $cache -Recurse -Filter 'minecraft-merged*1.21.11*.jar' |
        Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -First 1
    $dependencies = Join-Path $cache 'projects/1.21.11/remapClasspath.txt'
    if (!$mapped -or !(Test-Path -LiteralPath $dependencies)) { throw 'Missing 1.21.11 Loom classpath' }
    $prior = $env:CLASSPATH
    Push-Location -LiteralPath $work
    try {
        $env:CLASSPATH = "$work;$($mapped.FullName);" + (Get-Content -LiteralPath $dependencies -Raw).Trim()
        javac --release 21 -encoding UTF-8 -d $work "$kernel/ServerLane.java" @files "$kernel/nativeplay/NativePlayerData.java" "$PSScriptRoot/PlayerProcessTest.java" "$PSScriptRoot/SessionTrace.java"
        if ($LASTEXITCODE) { throw 'Player test compilation failed' }
        $mode = if ($CombinedTest) { 'combined' } else { 'player' }
        & $Java PlayerProcessTest $Java $server $port $mode | Tee-Object -FilePath (Join-Path $work 'probe.log')
        if ($LASTEXITCODE) { throw 'Dedicated player test failed' }
    } finally {
        $env:CLASSPATH = $prior
        Pop-Location
    }
    return
}
javac --release 21 -encoding UTF-8 -d $work "$kernel/ServerLane.java" @files "$PSScriptRoot/$fixture.java"
if ($LASTEXITCODE) { throw 'Backend test compilation failed' }
$variant = if ($GroupTest) { 'group' } else { 'single' }
& $Java -cp $work $fixture $Java $server $variant | Tee-Object -FilePath (Join-Path $work 'probe.log')
if ($LASTEXITCODE) { throw 'Dedicated backend test failed' }
