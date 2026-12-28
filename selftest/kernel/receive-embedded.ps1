# Test-only receiver for a native file exported through the actual in-game command.
param([Parameter(Mandatory=$true)][string]$Template,[Parameter(Mandatory=$true)][string]$Java,
      [Parameter(Mandatory=$true)][string]$BridgeJar,[Parameter(Mandatory=$true)][string]$Archive,
      [Parameter(Mandatory=$true)][string]$Review,[switch]$DirectIntegrated)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$source=(Resolve-Path -LiteralPath $Template).Path
$frame=(Resolve-Path -LiteralPath $Archive).Path
$work=Join-Path $root ('build/kernel-tests/embedded-'+[guid]::NewGuid().ToString('N'))
$server=Join-Path $work 'server'
New-Item -ItemType Directory -Path $server | Out-Null
Write-Output "Test directory $work"
foreach($name in 'server.jar','eula.txt','libraries','versions','.fabric','mods','config'){
    $path=Join-Path $source $name
    if(Test-Path -LiteralPath $path){Copy-Item -LiteralPath $path -Destination $server -Recurse}
}
Copy-Item -LiteralPath (Resolve-Path -LiteralPath $BridgeJar).Path -Destination (Join-Path $server 'mods/oleland-fabric-bridge.jar')
$socket=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
$socket.Start()
try{$port=$socket.LocalEndpoint.Port}finally{$socket.Stop()}
@('server-ip=127.0.0.1',"server-port=$port",'level-name=world','level-type=minecraft\:flat',
  'generator-settings={"biome":"minecraft:plains","layers":[{"height":1,"block":"minecraft:bedrock"},{"height":3,"block":"minecraft:dirt"}]}',
  'enable-rcon=false','enable-query=false','management-server-enabled=false','view-distance=3',
  'simulation-distance=3','max-players=1','online-mode=false','level-seed=195421','generate-structures=false') |
    Set-Content -LiteralPath (Join-Path $server 'server.properties') -Encoding Ascii
$cache=Join-Path $root '.gradle/loom-cache'
$mapped=Get-ChildItem $cache -Recurse -Filter 'minecraft-merged*1.21.11*.jar' |
        Where-Object {$_.Name -notmatch 'sources|javadoc'} | Select-Object -First 1
$dependencies=Join-Path $cache 'projects/1.21.11/remapClasspath.txt'
if(!$mapped -or !(Test-Path -LiteralPath $dependencies)){throw 'Missing mapped 1.21.11 desktop test classpath'}
$kernel=Join-Path $root 'src/main/java/io/github/kelemiao/oleland/kernel'
$files=(Get-ChildItem -LiteralPath "$kernel/execution" -Filter '*.java').FullName
$prior=$env:CLASSPATH
Push-Location -LiteralPath $work
try{
    $env:CLASSPATH="$work;$($mapped.FullName);"+(Get-Content -LiteralPath $dependencies -Raw).Trim()
    javac --release 21 -encoding UTF-8 -d $work "$kernel/ServerLane.java" @files "$kernel/nativeplay/NativePlayerData.java" "$PSScriptRoot/PlayerProcessTest.java" "$PSScriptRoot/SessionTrace.java"
    if($LASTEXITCODE){throw 'Embedded receiver test compilation failed'}
    $mode=if($DirectIntegrated){'integrated'}else{'embedded'}
    & $Java PlayerProcessTest $Java $server $port $mode $frame $Review | Tee-Object -FilePath (Join-Path $work 'probe.log')
    if($LASTEXITCODE){throw 'Embedded receiver test failed'}
}finally{$env:CLASSPATH=$prior;Pop-Location}
