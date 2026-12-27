$ErrorActionPreference = 'Stop'
$kernel = Join-Path $PSScriptRoot '../../src/main/java/io/github/kelemiao/oleland/kernel'
$output = Join-Path $PSScriptRoot ([guid]::NewGuid().ToString('N'))
$classes = New-Item -Path $output -ItemType Directory
try {
    $files = (Get-ChildItem -LiteralPath "$kernel/execution" -Filter '*.java').FullName
    javac --release 21 -encoding UTF-8 -d $output "$kernel/ServerLane.java" "$kernel/SessionLifecycle.java" "$PSScriptRoot/KernelTest.java" "$PSScriptRoot/BackendTest.java" "$PSScriptRoot/ClockBridgeTest.java" @files
    if ($LASTEXITCODE -ne 0) { throw 'Kernel test compilation failed' }
    java -cp $output KernelTest
    if ($LASTEXITCODE -ne 0) { throw 'Kernel test failed' }
    java -cp $output BackendTest
    if ($LASTEXITCODE -ne 0) { throw 'Backend test failed' }
    java -cp $output io.github.kelemiao.oleland.kernel.execution.ClockBridgeTest
    if ($LASTEXITCODE -ne 0) { throw 'Clock bridge test failed' }
} finally {
    if ($classes.Parent.FullName -eq (Resolve-Path -LiteralPath $PSScriptRoot).Path -and $classes.FullName -eq $output) {
        Remove-Item -LiteralPath $classes.FullName -Recurse -Force
    }
}
