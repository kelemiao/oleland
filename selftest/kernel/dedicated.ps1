# Run only with a trusted, already installed 1.21.11 vanilla or Fabric test server.
param([Parameter(Mandatory=$true)][string]$Template, [string]$Java = (Get-Command java.exe).Source,
      [string]$BridgeFrom, [switch]$SnapshotTest, [switch]$GroupTest)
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
  'simulation-distance=3','max-players=1','online-mode=true') |
    Set-Content -LiteralPath (Join-Path $server 'server.properties') -Encoding Ascii
if ($GroupTest) { $SnapshotTest = $true }
if ($SnapshotTest -and !$BridgeFrom) { throw 'Snapshot test requires -BridgeFrom' }
$fixture = 'DedicatedBackendTest'
if ($BridgeFrom) {
    $fixture = if ($SnapshotTest) { 'SnapshotProcessTest' } else { 'FabricProcessTest' }
    $serverEntries = @('io.github.kelemiao.oleland.selftest.FabricClockProbe')
    if ($SnapshotTest) {
        $entry = 'io.github.kelemiao.oleland.selftest.FabricSnapshotFixture'
        if ($GroupTest) { $entry += '$Adjacent' }
        $serverEntries = @($entry) + $serverEntries
    }
    # Repackage the remapped test entrypoint without any client hooks, mixins or access wideners.
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $inputJar = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $BridgeFrom).Path)
    $mods = Join-Path $server 'mods'
    New-Item -ItemType Directory -Path $mods -Force | Out-Null
    $jar = [IO.Compression.ZipFile]::Open((Join-Path $mods 'oleland-test-clock.jar'), [IO.Compression.ZipArchiveMode]::Create)
    try {
        $pattern = '^io/github/kelemiao/oleland/(selftest/Fabric(ClockProbe|ChunkIO|SnapshotFixture)|kernel/execution/(ClockBridge|TickCommand|ChunkSnapshot|ChunkBatch))(\$[\w]+)?\.class$'
        if (!$inputJar.GetEntry('io/github/kelemiao/oleland/selftest/FabricClockProbe.class')) {
            throw 'Use the remapped -Poleland.selftest=release build'
        }
        foreach ($entry in $inputJar.Entries) {
            if (!$SnapshotTest -and $entry.FullName.Contains('FabricSnapshotFixture')) { continue }
            if ($entry.FullName -cnotmatch $pattern) { continue }
            $sourceStream = $entry.Open()
            $targetStream = $jar.CreateEntry($entry.FullName).Open()
            try { $sourceStream.CopyTo($targetStream) }
            finally { $sourceStream.Dispose(); $targetStream.Dispose() }
        }
        $metadata = @{
            schemaVersion=1; id='oleland_test_clock'; version='1.0.0'; environment='server'
            entrypoints=@{server=$serverEntries}
            depends=@{minecraft='1.21.11';'fabric-api'='*';java='>=21'}
        } | ConvertTo-Json -Depth 5 -Compress
        $writer = [IO.StreamWriter]::new($jar.CreateEntry('fabric.mod.json').Open(), [Text.UTF8Encoding]::new($false))
        try { $writer.Write($metadata) } finally { $writer.Dispose() }
    } finally {
        $jar.Dispose()
        $inputJar.Dispose()
    }
}
if ($SnapshotTest) {
    # Two clean siblings use the same runtime. Only the in-memory snapshot crosses between worlds.
    $targets = @('target','powered')
    if ($GroupTest) { $targets += 'delayed' }
    foreach ($dest in $targets) { Copy-Item -LiteralPath $server -Destination (Join-Path $work $dest) -Recurse }
}
$files = (Get-ChildItem -LiteralPath "$kernel/execution" -Filter '*.java').FullName
javac --release 21 -encoding UTF-8 -d $work "$kernel/ServerLane.java" @files "$PSScriptRoot/$fixture.java"
if ($LASTEXITCODE) { throw 'Backend test compilation failed' }
$variant = if ($GroupTest) { 'group' } else { 'single' }
& $Java -cp $work $fixture $Java $server $variant | Tee-Object -FilePath (Join-Path $work 'probe.log')
if ($LASTEXITCODE) { throw 'Dedicated backend test failed' }
