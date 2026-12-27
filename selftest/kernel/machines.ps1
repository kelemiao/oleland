$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$kernel = Join-Path $root 'src/main/java/io/github/kelemiao/oleland/kernel'
$cache = Join-Path $root '.gradle/loom-cache'
$mapped = Get-ChildItem $cache -Recurse -Filter 'minecraft-merged*1.21.11*.jar' |
    Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -First 1
$dependencies = Join-Path $cache 'projects/1.21.11/remapClasspath.txt'
if (!$mapped -or !(Test-Path -LiteralPath $dependencies)) {
    throw 'Run the 1.21.11 development client once to generate the Loom classpath.'
}
$work = Join-Path $root 'build/kernel-tests'
New-Item $work -ItemType Directory -Force | Out-Null
$prior = $env:CLASSPATH
Push-Location -LiteralPath $work
try {
    $env:CLASSPATH = "$work;$($mapped.FullName);" + (Get-Content -LiteralPath $dependencies -Raw).Trim()
    javac --release 21 -encoding UTF-8 -d $work "$kernel/ConnectionScope.java" "$kernel/ChunkReadiness.java" "$kernel/MachineActivation.java" "$kernel/MachineWakeQueue.java" "$kernel/PistonHandoff.java" "$PSScriptRoot/PistonHandoffTest.java" "$PSScriptRoot/MachineKernelTest.java"
    if ($LASTEXITCODE -ne 0) { throw 'Machine kernel test compilation failed' }
    java MachineKernelTest
    if ($LASTEXITCODE -ne 0) { throw 'Machine kernel test failed' }
} finally {
    $env:CLASSPATH = $prior
    Pop-Location
}
