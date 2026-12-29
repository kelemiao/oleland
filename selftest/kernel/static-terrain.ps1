param(
 [Parameter(Mandatory=$true)][string]$FabricTemplate,[Parameter(Mandatory=$true)][string]$FabricBridge,
 [Parameter(Mandatory=$true)][string]$FabricFixture,[Parameter(Mandatory=$true)][string]$PaperTemplate,
 [Parameter(Mandatory=$true)][string]$FoliaTemplate,[Parameter(Mandatory=$true)][string]$PlatformBridge,
 [string]$ActiveArchive,[string]$ActiveReview,
 [switch]$OfflineSyntheticLogin,[switch]$Backpack,[switch]$Gameplay,[switch]$AllPlayerModes,[string]$MappedCache,[string]$PurpurTemplate,[string]$JavaHome='C:\Program Files\Java\jdk-21.0.10'
)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$work=Join-Path $root ('build/kernel-tests/static-terrain-'+[guid]::NewGuid().ToString('N'))
if($Backpack -or $Gameplay -or $AllPlayerModes){
 if((@($Backpack,$Gameplay,$AllPlayerModes) | Where-Object {$_}).Count -gt 1 -or $OfflineSyntheticLogin){throw 'Choose one scope per run'}
 $ActiveArchive='unused';$ActiveReview='unused'
}elseif(!$ActiveArchive -or !$ActiveReview){throw 'Reviewed active archive required for the existing terrain negative control'}
$source=Join-Path $work 'source'
New-Item -ItemType Directory -Path $source|Out-Null
$FabricTemplate=(Resolve-Path -LiteralPath $FabricTemplate).Path
$FabricBridge=(Resolve-Path -LiteralPath $FabricBridge).Path
foreach($name in 'server.jar','eula.txt','libraries','versions','.fabric','mods','config'){
 $path=Join-Path $FabricTemplate $name
 if(Test-Path -LiteralPath $path){Copy-Item -LiteralPath $path -Destination $source -Recurse}
}
if(!(Select-String -LiteralPath "$source/eula.txt" -Pattern '^eula=true$' -Quiet)){throw 'Missing prior accepted EULA'}
$listener=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
$listener.Start();try{$port=$listener.LocalEndpoint.Port}finally{$listener.Stop()}
# Actual native source uses one synthetic profile on a separate disposable loopback fixture.
@('server-ip=127.0.0.1',"server-port=$port",'level-name=world','level-type=minecraft\:flat',
 'generator-settings={"biome":"minecraft:plains","layers":[{"height":1,"block":"minecraft:bedrock"},{"height":3,"block":"minecraft:dirt"}]}',
 'enable-rcon=false','enable-query=false','management-server-enabled=false','view-distance=3','simulation-distance=3',
 'max-players=1','online-mode=false','level-seed=195421','generate-structures=false')|
 Set-Content -LiteralPath "$source/server.properties" -Encoding Ascii
New-Item -ItemType Directory -Path "$source/mods" -Force|Out-Null
Copy-Item -LiteralPath $FabricBridge -Destination "$source/mods/oleland-fabric-bridge.jar"
Copy-Item -LiteralPath $FabricFixture -Destination "$source/mods/oleland-bridge-fixture.jar"
New-Item -ItemType File -Path "$source/oleland-static-terrain.fixture"|Out-Null
$kernel=Join-Path $root 'src/main/java/io/github/kelemiao/oleland/kernel'
$cache=if($MappedCache){(Resolve-Path -LiteralPath $MappedCache).Path}else{Join-Path $root '.gradle/loom-cache'}
$mapped=Get-ChildItem $cache -Recurse -Filter 'minecraft-merged*1.21.11*.jar'|Where Name -notmatch 'sources|javadoc'|Select -First 1
$deps=Join-Path $cache 'projects/1.21.11/remapClasspath.txt'
if(!$mapped -or !(Test-Path $deps)){throw 'No mapped 1.21.11 classpath'}
$classes=Join-Path $work 'classes';New-Item -ItemType Directory -Path $classes|Out-Null
$files=@((Get-ChildItem -LiteralPath "$kernel/execution" -Filter '*.java').FullName)
$prior=$env:CLASSPATH; $java=Join-Path $JavaHome 'bin/java.exe'
Push-Location -LiteralPath $work
try {
 $env:CLASSPATH="$classes;$($mapped.FullName);"+(Get-Content -LiteralPath $deps -Raw).Trim()
 & (Join-Path $JavaHome 'bin/javac.exe') --release 21 -proc:none -encoding UTF-8 -d $classes "$kernel/ServerLane.java" @files "$kernel/nativeplay/NativePlayerData.java" "$kernel/nativeplay/NativeScheduledPhase.java" "$kernel/nativeplay/NativeNamedRandomPhase.java" "$kernel/nativeplay/NativeStaticTerrain.java" "$kernel/nativeplay/NativePlatformGameplay.java" "$PSScriptRoot/PlayerProcessTest.java" "$PSScriptRoot/SessionTrace.java" "$PSScriptRoot/PlatformTerrainTest.java" "$PSScriptRoot/PlatformOfflineLandingTest.java" "$PSScriptRoot/OfflineLandingLogin.java"
 if($LASTEXITCODE -ne 0){throw 'Static native test compile failed'}
 Write-Output "Static terrain work=$work port=$port"
 $optional=@()
 if($PurpurTemplate){if(!$AllPlayerModes -and !$Gameplay){throw 'Purpur requires -Gameplay or -AllPlayerModes'}
   $optional+=if($AllPlayerModes){"purpur-all"}else{"purpur-state"}
   $optional+=(Resolve-Path -LiteralPath $PurpurTemplate).Path
 }elseif($AllPlayerModes){$optional+="all-player"}elseif($Gameplay){$optional+="gameplay"}elseif($Backpack){$optional+="backpack"}elseif($OfflineSyntheticLogin){$optional+= "offline-synthetic"}
 & $java PlatformTerrainTest $java $source $port $FabricTemplate $FabricBridge $PaperTemplate $FoliaTemplate $PlatformBridge $work $ActiveArchive $ActiveReview @optional |
  Tee-Object -FilePath "$work/probe.log"
 if($LASTEXITCODE -ne 0){throw 'Static native process test failed'}
}finally{
 $env:CLASSPATH=$prior
 Pop-Location
}
