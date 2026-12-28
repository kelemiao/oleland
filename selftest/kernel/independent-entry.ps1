# Actual development-client export + confirmation + native loopback handoff.
# The release path still requires a reviewed online-mode server and real native profile.
param([Parameter(Mandatory=$true)][string]$Template,[Parameter(Mandatory=$true)][string]$Java,
      [Parameter(Mandatory=$true)][string]$BridgeJar)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$source=(Resolve-Path -LiteralPath $Template).Path
$javaExe=(Resolve-Path -LiteralPath $Java).Path
$bridge=(Resolve-Path -LiteralPath $BridgeJar).Path
$client=Join-Path $root 'run-selftest/client'
$eula=Join-Path $source 'eula.txt'
if (!(Test-Path -LiteralPath $eula) -or !(Select-String -LiteralPath $eula -Quiet -Pattern '^eula=true$')) {
    throw 'Existing accepted Minecraft test EULA required'
}
if(Test-Path -LiteralPath (Join-Path $client 'oleland/independent/profile.properties')){
    throw 'Use a clean isolated development client; a reviewed production profile exists'
}
$session=[guid]::NewGuid().ToString('N')
$archiveName='test-'+$session.Substring(0,30)
$work=Join-Path $root ('build/kernel-tests/independent-'+$session)
function New-Receiver([string]$label) {
    $server=Join-Path $work $label
    New-Item -ItemType Directory -Path $server | Out-Null
    foreach($name in 'server.jar','eula.txt','libraries','versions','.fabric','mods','config'){
        $path=Join-Path $source $name
        if(Test-Path -LiteralPath $path){Copy-Item -LiteralPath $path -Destination $server -Recurse}
    }
    New-Item -ItemType Directory -Path (Join-Path $server 'mods') -Force | Out-Null
    Copy-Item -LiteralPath $bridge -Destination (Join-Path $server 'mods/oleland-fabric-bridge.jar')
    $socket=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
    $socket.Start()
    try{$port=$socket.LocalEndpoint.Port}finally{$socket.Stop()}
    @('server-ip=127.0.0.1',"server-port=$port",'level-name=world','level-type=minecraft\:flat',
      'generator-settings={"biome":"minecraft:plains","layers":[{"height":1,"block":"minecraft:bedrock"},{"height":3,"block":"minecraft:dirt"}]}',
      'enable-rcon=false','enable-query=false','management-server-enabled=false','view-distance=3',
      'simulation-distance=3','max-players=1','online-mode=false','level-seed=195421','generate-structures=false') |
        Set-Content -LiteralPath (Join-Path $server 'server.properties') -Encoding Ascii
    return @{Root=$server;Port=$port}
}
$first=New-Receiver 'server'
$second=New-Receiver 'receiver2'
if($first.Port -eq $second.Port){throw 'Two unique loopback test endpoints required'}
$runner=Join-Path $root 'selftest/run-selftest.ps1'
$prior=$env:JAVA_TOOL_OPTIONS
try{
    $env:JAVA_TOOL_OPTIONS="-Doleland.test.archiveName=$archiveName"
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File $runner -Scenario nativearchive -JavaExe $javaExe -TimeoutSeconds 480 |
        Tee-Object -FilePath (Join-Path $work 'source.log')
    if($LASTEXITCODE){throw 'Native in-game export failed'}
    Copy-Item -LiteralPath (Join-Path $root 'build/selftest/result.txt') -Destination (Join-Path $work 'source-result.txt')
    $env:JAVA_TOOL_OPTIONS="-Doleland.test.archiveName=$archiveName ""-Doleland.test.receiver=$($first.Root)"" -Doleland.test.receiverPort=$($first.Port) ""-Doleland.test.receiver2=$($second.Root)"" -Doleland.test.receiverPort2=$($second.Port)"
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File $runner -Scenario independententry -JavaExe $javaExe -TimeoutSeconds 480 |
        Tee-Object -FilePath (Join-Path $work 'receiver.log')
    if($LASTEXITCODE){throw 'Native client handoff failed'}
    Copy-Item -LiteralPath (Join-Path $root 'build/selftest/result.txt') -Destination (Join-Path $work 'receiver-result.txt')
    Write-Output "PASS actual export/confirmation/loopback/pause/step/exit; results $work"
}finally{$env:JAVA_TOOL_OPTIONS=$prior}
