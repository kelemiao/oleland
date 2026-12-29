# Called only after copying the versioned layout fixture into its fresh, isolated server world.
# Read the vanilla format from the exact local game archive the runner will launch. No upstream
# game assets are included in the repository; never edit the jar or overwrite an existing pack.
param([Parameter(Mandatory)][string]$FixturePack, [Parameter(Mandatory)][string]$ServerJar,
      [Parameter(Mandatory)][string]$GameVersion)
$ErrorActionPreference='Stop'
if (!(Test-Path -LiteralPath (Join-Path $FixturePack 'data/oleland/dimension/typed_layout_probe.json') -PathType Leaf)) {
    throw 'Missing isolated typed layout fixture'
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
$resource='data/minecraft/dimension_type/overworld_caves.json'
$outer=[IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $ServerJar).Path)
$inner=$null; $nestedStream=$null; $reader=$null
try {
    $entry=$outer.GetEntry($resource)
    if (!$entry) {
        $nested=$outer.GetEntry("META-INF/versions/$GameVersion/server-$GameVersion.jar")
        if (!$nested) { throw "Local game archive has neither vanilla dimension data nor the $GameVersion bundled server" }
        $nestedStream=$nested.Open()
        $inner=[IO.Compression.ZipArchive]::new($nestedStream,[IO.Compression.ZipArchiveMode]::Read,$true)
        $entry=$inner.GetEntry($resource)
    }
    if (!$entry) { throw 'Local server has no compatible vanilla caves dimension type' }
    $reader=[IO.StreamReader]::new($entry.Open())
    $type=$reader.ReadToEnd() | ConvertFrom-Json
} finally {
    if ($reader) {$reader.Dispose()}; if ($inner) {$inner.Dispose()}; if ($nestedStream) {$nestedStream.Dispose()}; $outer.Dispose()
}
if ($type.height -ne 384 -or $type.logical_height -ne 384) { throw 'Unexpected original vanilla caves layout; not fabricating a compatible source' }
$type.logical_height=320
$dir=Join-Path $FixturePack 'data/oleland/dimension_type'
[IO.Directory]::CreateDirectory($dir) | Out-Null
$file=Join-Path $dir 'fixture_caves.json'
$handle=[IO.File]::Open($file,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
try {
    $bytes=[Text.UTF8Encoding]::new($false).GetBytes(($type | ConvertTo-Json -Depth 90))
    $handle.Write($bytes,0,$bytes.Length)
} finally {$handle.Dispose()}
