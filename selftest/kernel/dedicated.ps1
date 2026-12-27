# Run only with a trusted, already installed 1.21.11 vanilla or Fabric test server.
param([Parameter(Mandatory=$true)][string]$Template, [string]$Java = (Get-Command java.exe).Source,
      [string]$BridgeJar, [string]$FixtureJar, [switch]$SnapshotTest, [switch]$GroupTest)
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
$socket = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
$socket.Start()
try { $port = $socket.LocalEndpoint.Port } finally { $socket.Stop() }
@('server-ip=127.0.0.1',"server-port=$port",'level-name=world','level-type=minecraft\:flat',
  'generator-settings={"biome":"minecraft:plains","layers":[{"height":1,"block":"minecraft:bedrock"},{"height":3,"block":"minecraft:dirt"}]}',
  'enable-rcon=false','enable-query=false','management-server-enabled=false','view-distance=3',
  'simulation-distance=3','max-players=1','online-mode=true','level-seed=195421','generate-structures=false') |
    Set-Content -LiteralPath (Join-Path $server 'server.properties') -Encoding Ascii
if ($GroupTest) { $SnapshotTest = $true }
if ($SnapshotTest -and (!$BridgeJar -or !$FixtureJar)) { throw 'Snapshot test requires -BridgeJar and -FixtureJar' }
$fixture = 'DedicatedBackendTest'
if ($BridgeJar) {
    $fixture = if ($SnapshotTest) { 'SnapshotProcessTest' } else { 'FabricProcessTest' }
    $mods = Join-Path $server 'mods'
    New-Item -ItemType Directory -Path $mods -Force | Out-Null
    Copy-Item -LiteralPath $BridgeJar -Destination (Join-Path $mods 'oleland-fabric-bridge.jar')
    if ($SnapshotTest) {
        Copy-Item -LiteralPath $FixtureJar -Destination (Join-Path $mods 'oleland-bridge-fixture.jar')
        if ($GroupTest) { New-Item -ItemType File -Path (Join-Path $server 'oleland-adjacent.fixture') | Out-Null }
    }
}
if ($SnapshotTest) {
    # Clean siblings use the same runtime. Only the in-memory snapshot crosses between worlds.
    $targets = @('target','powered')
    if ($GroupTest) { $targets += 'extending','retracting','delayed' }
    foreach ($dest in $targets) { Copy-Item -LiteralPath $server -Destination (Join-Path $work $dest) -Recurse }
}
$files = (Get-ChildItem -LiteralPath "$kernel/execution" -Filter '*.java').FullName
javac --release 21 -encoding UTF-8 -d $work "$kernel/ServerLane.java" @files "$PSScriptRoot/$fixture.java"
if ($LASTEXITCODE) { throw 'Backend test compilation failed' }
$variant = if ($GroupTest) { 'group' } else { 'single' }
& $Java -cp $work $fixture $Java $server $variant | Tee-Object -FilePath (Join-Path $work 'probe.log')
if ($LASTEXITCODE) { throw 'Dedicated backend test failed' }
