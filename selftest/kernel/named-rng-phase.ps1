param([Parameter(Mandatory=$true)][string]$Template,[Parameter(Mandatory=$true)][string]$BridgeJar,
      [Parameter(Mandatory=$true)][string]$FixtureJar,[string]$Java=(Get-Command java.exe).Source,[switch]$QualificationOnly)
$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$work=Join-Path $root ('build/named-rng-'+[guid]::NewGuid().ToString('N'))
$source=(Resolve-Path -LiteralPath $Template).Path
if(!(Select-String -Quiet -LiteralPath (Join-Path $source 'eula.txt') -Pattern '(?i)^eula=true$')){throw 'Use only an existing authorized test template'}
$cache=Join-Path $root '.gradle/loom-cache'
$map=Get-ChildItem $cache -Filter 'minecraft-merged*1.21.11*.jar' -Recurse | Where-Object {$_.Name -notmatch 'sources|javadoc'} | Select-Object -First 1
$deps=(Get-Content (Join-Path $cache 'projects/1.21.11/remapClasspath.txt') -Raw).Trim()
$kernel=Join-Path $root 'src/main/java/io/github/kelemiao/oleland/kernel'
New-Item $work -ItemType Directory | Out-Null
Write-Output "NAMED RNG TEST $work"
$classes=Join-Path $work 'classes'; New-Item $classes -ItemType Directory | Out-Null
$cp="$classes;$($map.FullName);$deps"
$files=(Get-ChildItem (Join-Path $kernel 'execution') -Filter '*.java').FullName
$compiler=Join-Path (Split-Path $Java) 'javac.exe'
$old=$env:CLASSPATH
try{
    $env:CLASSPATH=$cp
    & $compiler --release 21 -proc:none -encoding UTF-8 -d $classes "$kernel/ServerLane.java" @files "$kernel/nativeplay/NativeScheduledPhase.java" "$PSScriptRoot/ScheduledSidecarTest.java" "$PSScriptRoot/ScheduledPhaseProcessTest.java" "$kernel/nativeplay/NativeNamedRandomPhase.java" "$PSScriptRoot/NamedRandomProcessTest.java" "$PSScriptRoot/NamedRandomFormatTest.java"
    if($LASTEXITCODE){throw 'phase oracle compilation'}
    & $Java ScheduledSidecarTest
    if($LASTEXITCODE){throw 'strict native-save compatibility'}
    & $Java NamedRandomFormatTest
    if($LASTEXITCODE){throw 'native named RNG format checks failed'}
    $names=@('source','receiver','mid','legacy','bad','mixed')
    if($QualificationOnly){$names=@("source")}
    foreach($name in $names){
        $dir=Join-Path $work $name;New-Item $dir -ItemType Directory | Out-Null
        foreach($n in 'server.jar','eula.txt','.fabric','libraries','versions'){Copy-Item -LiteralPath (Join-Path $source $n) -Destination $dir -Recurse}
        $mods=Join-Path $dir 'mods';New-Item $mods -ItemType Directory | Out-Null
        $apis=@(Get-ChildItem -LiteralPath (Join-Path $source 'mods') -Filter 'fabric-api-*.jar');if($apis.Count -ne 1){throw 'need single trusted Fabric API'}
        Copy-Item $apis[0].FullName -Destination $mods
        Copy-Item -LiteralPath $BridgeJar -Destination (Join-Path $mods 'oleland-fabric-bridge.jar')
        if($name -in 'source','receiver','mid','legacy'){
            Copy-Item -LiteralPath $FixtureJar -Destination (Join-Path $mods 'oleland-bridge-fixture.jar')
            New-Item (Join-Path $dir 'oleland-named-rng.fixture') -ItemType File | Out-Null
        }
        if($name -eq 'bad'){
            # A resource-only test mod gives the real receiver a DIFFERENT actual loot table.
            # It never touches source metadata or uses a forged hash; the native table must refuse.
            $payload=Join-Path $work 'bad-table-pack'
            $data=Join-Path $payload 'data/minecraft/loot_table/blocks'
            New-Item -ItemType Directory -Path $data -Force|Out-Null
            '{"schemaVersion":1,"id":"oleland_rng_mismatch_fixture","version":"1.0.0","name":"Oleland synthetic altered gravel table","environment":"server","depends":{"minecraft":"1.21.11"}}' |
                Set-Content -LiteralPath (Join-Path $payload 'fabric.mod.json') -Encoding ascii
            '{"type":"minecraft:block","pools":[{"rolls":1,"entries":[{"type":"minecraft:item","name":"minecraft:gravel"}]}],"random_sequence":"minecraft:blocks/gravel"}' |
                Set-Content -LiteralPath (Join-Path $data 'gravel.json') -Encoding ascii
            $jar=Join-Path (Split-Path $Java) 'jar.exe'
            & $jar --create --file (Join-Path $mods 'rng-mismatch-fixture.jar') -C $payload .
            if($LASTEXITCODE){throw 'altered actual table fixture packaging failed'}
        }
        $tcp=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0);$tcp.Start()
        try{$port=$tcp.LocalEndpoint.Port}finally{$tcp.Stop()}
        Write-Output "$name 127.0.0.1:$port"
        @('server-ip=127.0.0.1',"server-port=$port",'level-name=world','level-type=minecraft\:flat',
          'generator-settings={"biome":"minecraft:plains","layers":[{"height":1,"block":"minecraft:bedrock"},{"height":3,"block":"minecraft:dirt"}]}',
          'enable-rcon=false','enable-query=false','management-server-enabled=false','view-distance=3','simulation-distance=3',
          'max-players=1','online-mode=true','level-seed=195421','generate-structures=false') | Set-Content (Join-Path $dir 'server.properties') -Encoding ascii
    }
    & $Java io.github.kelemiao.oleland.kernel.execution.NamedRandomProcessTest $Java $work $QualificationOnly.IsPresent | Tee-Object -FilePath (Join-Path $work 'native-named-rng.log')
    if($LASTEXITCODE){throw 'native named RNG failed'}
}finally{$env:CLASSPATH=$old}
