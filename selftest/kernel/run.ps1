$ErrorActionPreference = 'Stop'
$kernel = Join-Path $PSScriptRoot '../../src/main/java/io/github/kelemiao/oleland/kernel'
$output = Join-Path $PSScriptRoot ([guid]::NewGuid().ToString('N'))
$classes = New-Item -Path $output -ItemType Directory
try {
    $files = (Get-ChildItem -LiteralPath "$kernel/execution" -Filter '*.java').FullName
    $tests = 'NativeHostAdmissionTest', 'NativeOutboundDriverTest', 'NativeEntityBookTest', 'NativeWorkLaneTest', 'NativeRegistryPoolTest', 'NativePacketDriverTest', 'NativeDisplayDriverTest', 'NativeConnectionDriverTest', 'DisposableWorldStoreTest', 'SessionPoolTest', 'PlayAddonOwnershipTest', 'InboundAuthorityTest', 'TerrainHandoffTest', 'CommandRouteTest', 'SessionArchiveTest', 'InitialPlaybackTest', 'RollbackJournalTest', 'ReturnJournalTest', 'EntryHandoffTest', 'InputEvidenceTest', 'KernelTest', 'BackendTest', 'ClockBridgeTest', 'PlatformWireTest', 'InstallationTest', 'ProcessFailureTest' |
        ForEach-Object { Join-Path $PSScriptRoot "$_.java" }
    javac --release 21 -encoding UTF-8 -d $output "$kernel/NativeHostAdmission.java" "$kernel/NativeOutboundDriver.java" "$kernel/NativeEntityBook.java" "$kernel/NativeWorkLane.java" "$kernel/NativeRegistryPool.java" "$kernel/NativePacketDriver.java" "$kernel/NativeDisplayDriver.java" "$kernel/NativeConnectionDriver.java" "$kernel/DisposableWorldStore.java" "$kernel/SessionPool.java" "$kernel/PlayAddonOwnership.java" "$kernel/InboundAuthority.java" "$kernel/TerrainHandoff.java" "$kernel/CommandRoute.java" "$kernel/InitialPlayback.java" "$kernel/RollbackJournal.java" "$kernel/ReturnJournal.java" "$kernel/EntryHandoff.java" "$kernel/EntryOutbox.java" "$kernel/ServerLane.java" "$kernel/SessionLifecycle.java" "$kernel/InputEvidence.java" @tests @files
    if ($LASTEXITCODE -ne 0) { throw 'Kernel test compilation failed' }
    java -cp $output NativeHostAdmissionTest
    if ($LASTEXITCODE -ne 0) { throw 'Native host admission test failed' }
    java -cp $output NativeOutboundDriverTest
    if ($LASTEXITCODE -ne 0) { throw 'Native outgoing route test failed' }
    java -cp $output NativeEntityBookTest
    if ($LASTEXITCODE -ne 0) { throw 'Native entity incarnation test failed' }
    java -cp $output NativeWorkLaneTest
    if ($LASTEXITCODE -ne 0) { throw 'Native worker ownership test failed' }
    java -cp $output NativeRegistryPoolTest $output
    if ($LASTEXITCODE -ne 0) { throw 'Native registry pack ownership test failed' }
    java -cp $output NativePacketDriverTest
    if ($LASTEXITCODE -ne 0) { throw 'Native packet driver test failed' }
    java -cp $output NativeDisplayDriverTest
    if ($LASTEXITCODE -ne 0) { throw 'Native display driver test failed' }
    java -cp $output NativeConnectionDriverTest
    if ($LASTEXITCODE -ne 0) { throw 'Native connection driver test failed' }
    java -cp $output DisposableWorldStoreTest
    if ($LASTEXITCODE -ne 0) { throw 'Disposable world ownership test failed' }
    java -cp $output SessionPoolTest
    if ($LASTEXITCODE -ne 0) { throw 'Session pool ownership test failed' }
    java -cp $output PlayAddonOwnershipTest
    if ($LASTEXITCODE -ne 0) { throw 'Play addon ownership test failed' }
    java -cp $output InboundAuthorityTest
    if ($LASTEXITCODE -ne 0) { throw 'Native ingress authority test failed' }
    java -cp $output TerrainHandoffTest
    if ($LASTEXITCODE -ne 0) { throw 'Terrain ownership test failed' }
    java -cp $output CommandRouteTest
    if ($LASTEXITCODE -ne 0) { throw 'Command ownership policy test failed' }
    java -cp $output io.github.kelemiao.oleland.kernel.execution.SessionArchiveTest $output
    if ($LASTEXITCODE -ne 0) { throw 'Session archive test failed' }
    java -cp $output InitialPlaybackTest
    if ($LASTEXITCODE -ne 0) { throw 'Initial playback test failed' }
    java -cp $output RollbackJournalTest
    if ($LASTEXITCODE -ne 0) { throw 'Rollback journal test failed' }
    java -cp $output ReturnJournalTest
    if ($LASTEXITCODE -ne 0) { throw 'Return journal test failed' }
    java -cp $output EntryHandoffTest
    if ($LASTEXITCODE -ne 0) { throw 'Entry handoff test failed' }
    java -cp $output InputEvidenceTest
    if ($LASTEXITCODE -ne 0) { throw 'Input evidence test failed' }
    java -cp $output KernelTest
    if ($LASTEXITCODE -ne 0) { throw 'Kernel test failed' }
    java -cp $output BackendTest
    if ($LASTEXITCODE -ne 0) { throw 'Backend test failed' }
    java -cp $output io.github.kelemiao.oleland.kernel.execution.ClockBridgeTest
    if ($LASTEXITCODE -ne 0) { throw 'Clock bridge test failed' }
    java -cp $output io.github.kelemiao.oleland.kernel.execution.PlatformWireTest
    if ($LASTEXITCODE -ne 0) { throw 'Platform bridge test failed' }
    $eula = Join-Path $PSScriptRoot '../../run-selftest/server/eula.txt'
    $inputs = @()
    if ((Test-Path -LiteralPath $eula) -and (Select-String -LiteralPath $eula -Pattern '^eula=true$' -Quiet)) {
        $inputs += $eula
    }
    java -cp $output io.github.kelemiao.oleland.kernel.execution.InstallationTest @inputs
    if ($LASTEXITCODE -ne 0) { throw 'Installation test failed' }
    if ($inputs.Count) {
        java -cp $output io.github.kelemiao.oleland.kernel.execution.ProcessFailureTest @inputs
        if ($LASTEXITCODE -ne 0) { throw 'Process failure test failed' }
    }
} finally {
    if ($classes.Parent.FullName -eq (Resolve-Path -LiteralPath $PSScriptRoot).Path -and $classes.FullName -eq $output) {
        Remove-Item -LiteralPath $classes.FullName -Recurse -Force
    }
}
