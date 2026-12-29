# Real official pure Vanilla origin -> closed native saves copy -> official online
# product target, then a separate actual offline GUI peer. Never changes a real account or world.
param([Parameter(Mandatory)][string]$Template,[Parameter(Mandatory)][string]$Java,
      [Parameter(Mandatory)][string]$DevClasspath,[Parameter(Mandatory)][string]$DevLaunchConfig)
$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
. (Join-Path $PSScriptRoot 'native-run-guards.ps1')
function Save([string]$path,[string]$data){[IO.File]::WriteAllText($path,$data,[Text.UTF8Encoding]::new($false))}
function Q([string]$s){'"'+$s.Replace('\','/').Replace('"','\"')+'"'}
function New-Port{
    $l=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0);$l.Start()
    try{return $l.LocalEndpoint.Port}finally{$l.Stop()}
}
$templatePath=(Resolve-Path -LiteralPath $Template).Path
if(!(Select-String -LiteralPath (Join-Path $templatePath 'eula.txt') -Quiet -Pattern '^eula=true$')){throw 'Use existing accepted test EULA only'}
if((Get-FileHash -LiteralPath (Join-Path $templatePath 'server.jar')).Hash.ToLowerInvariant()-ne 'f83b8e093865806f931c7e34aae41b177d4c076335263dd124c75d6d65dd1726'){throw 'Exact original Vanilla 1.21.11 only'}
$base=Join-Path $root ('build/kernel-tests/fabric-fork-'+[guid]::NewGuid().ToString('N'))
$origin=Join-Path $base 'origin';$receiver=Join-Path $base 'receiver';$module=Join-Path $base 'development-mod'
New-Item -ItemType Directory -Path $origin,$receiver,$module|Out-Null
$originPort=New-Port;$receiverPort=New-Port;while($receiverPort-eq $originPort){$receiverPort=New-Port}
Save (Join-Path $base 'origin-port') ([string]$originPort);Save (Join-Path $base 'port') ([string]$receiverPort)
function Init-TestServer([string]$dir,[int]$port){
    foreach($file in 'server.jar','eula.txt'){Copy-Item -LiteralPath (Join-Path $templatePath $file) -Destination $dir}
    Save (Join-Path $dir 'server.properties') ((@('server-ip=127.0.0.1',"server-port=$port",'level-name=world','level-type=minecraft\:flat',
        'enable-rcon=false','enable-query=false','management-server-enabled=false','view-distance=3','simulation-distance=3',
        'online-mode=false','max-players=1','level-seed=874521','generate-structures=false','difficulty=peaceful','spawn-protection=0','pause-when-empty-seconds=-1') -join "`n")+"`n")
}
Init-TestServer $origin $originPort;Init-TestServer $receiver $receiverPort
$cp=(Get-Content -LiteralPath $DevClasspath)[1] -split ';'
$classes=@($cp|Where-Object {$_-match '[\\/]build[\\/]classes[\\/]java[\\/]main$'})[0]
$res=@($cp|Where-Object {$_-match '[\\/]build[\\/]resources[\\/]main$'})[0]
if(!$classes -or !$res -or !(Test-Path -LiteralPath (Join-Path $res 'fabric.mod.json'))){throw 'Real candidate Loom classpath required'}
foreach($d in $classes,$res){Get-ChildItem -LiteralPath $d|Copy-Item -Destination $module -Recurse -Force}
if(!(Test-Path -LiteralPath (Join-Path $module 'io/github/kelemiao/oleland/selftest/VanillaClosedProductTest.class'))){throw 'Build closed product candidate/selftests first'}
$metaPath=Join-Path $module 'fabric.mod.json';$meta=(Get-Content -LiteralPath $metaPath -Raw|ConvertFrom-Json)
if($meta.entrypoints.client -notcontains 'io.github.kelemiao.oleland.selftest.SelfTest'){
    $meta.entrypoints.client=@($meta.entrypoints.client)+@('io.github.kelemiao.oleland.selftest.SelfTest');Save $metaPath ($meta|ConvertTo-Json -Depth 16)
}
Save (Join-Path $base 'fixture-template') $templatePath
$runtime=(@($module)+@($cp|Where-Object {$_-ne $classes -and $_-ne $res}))-join ';'
$cfg=(Resolve-Path -LiteralPath $DevLaunchConfig).Path
foreach($role in 'seed','source','peer'){
    $dir=Join-Path $base $role;New-Item -ItemType Directory -Path $dir|Out-Null
    $scenario=if($role-eq 'seed'){'vanilla-closed-seed'}elseif($role-eq 'source'){'vanilla-closed-source'}else{'fabricforkpeer'}
    Save (Join-Path $dir 'oleland-selftest.properties') "scenario=$scenario`nport=$receiverPort`nresult=$base/$role-result.txt`nstatus=$base/$role-status.txt`ntimeoutSeconds=310`n"
    Save (Join-Path $dir 'options.txt') "version:4671`nonboardAccessibility:false`nmaxFps:35`npauseOnLostFocus:false`nrenderDistance:5`nsimulationDistance:5`nfullscreen:false`n"
    $args=@('-Xms256m','-Xmx1800m','-XX:ActiveProcessorCount=3','-Dfile.encoding=UTF-8',("-Doleland.fork.lab="+$base),
        ('-Dfabric.dli.config='+$cfg),'-Dfabric.dli.env=client','-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient',
        '-classpath',$runtime,'net.fabricmc.devlaunchinjector.Main','--username','OlelandSelfTest','--accessToken','0',
        '--width','650','--height','400','--gameDir',$dir)
    Save (Join-Path $dir 'client.args') (($args|ForEach-Object {Q $_})-join "`n")
}
Write-Output "LAB=$base"
Initialize-NativeGuards $base $Java
$owned=@();$servers=@()
function Start-TestServer([string]$dir,[int]$port,[string]$label){
    $info=[Diagnostics.ProcessStartInfo]::new()
    $info.FileName=(Resolve-Path -LiteralPath $Java).Path;$info.WorkingDirectory=$dir
    $info.Arguments='-Xms256M -Xmx1200M -XX:ActiveProcessorCount=3 -jar server.jar nogui'
    $info.UseShellExecute=$false;$info.CreateNoWindow=$true;$info.RedirectStandardInput=$true
    $info.RedirectStandardOutput=$true;$info.RedirectStandardError=$true
    foreach($k in @($info.EnvironmentVariables.Keys)){if($k -notin 'SYSTEMROOT','WINDIR','OS','TEMP','TMP','TMPDIR','LANG','LC_ALL','TZ'){$info.EnvironmentVariables.Remove($k)}}
    $p=[Diagnostics.Process]::Start($info);$null=$p.Handle
    $record=[pscustomobject]@{process=$p;port=$port;label=$label;out=$p.StandardOutput.ReadToEndAsync();err=$p.StandardError.ReadToEndAsync();dir=$dir}
    $script:servers+=@($record)
    $log=Join-Path $dir 'logs/latest.log';$end=[DateTime]::UtcNow.AddSeconds(90)
    while(!(Test-Path -LiteralPath $log) -or !(Select-String -LiteralPath $log -Pattern 'Done \(' -Quiet)){
        if($p.HasExited -or [DateTime]::UtcNow -gt $end){throw "$label native server failed to start"};Start-Sleep -Milliseconds 300
    }
    Observe-GuardedNative $port $label $p
    return $record
}
function Cmd($server,[string]$cmd){$server.process.StandardInput.WriteLine($cmd);$server.process.StandardInput.Flush()}
function Stop-TestServer($server){
    if(!$server.process.HasExited){Cmd $server 'stop'}
    Assert-GuardedExit $server.process "$($server.label) direct original server" 25000
    Assert-GuardedNative $server.port $server.label
    Save (Join-Path $base "$($server.label)-server.log") $server.out.GetAwaiter().GetResult()
    Save (Join-Path $base "$($server.label)-stderr.log") $server.err.GetAwaiter().GetResult()
}
function Must-Client($p,[string]$role,[int]$timeout){
    Assert-GuardedExit $p "$role synthetic GUI" $timeout
    $r=Join-Path $base "$role-result.txt";if(!(Test-Path -LiteralPath $r) -or (Get-Content -LiteralPath $r -First 1)-ne 'PASS'){throw "Missing native $role test PASS"}
    Get-Content -LiteralPath $r
}
function Hash-World([string]$path){
    $basePath=(Resolve-Path -LiteralPath $path).Path
    $data=@()
    foreach($file in Get-ChildItem -LiteralPath $basePath -Recurse -File -Force){
        if($file.Attributes-band [IO.FileAttributes]::ReparsePoint){throw 'Unexpected synthetic world link'}
        $relative=$file.FullName.Substring($basePath.Length+1).Replace('\','/')
        $data+=[pscustomobject]@{path=$relative;length=$file.Length;sha256=(Get-FileHash -LiteralPath $file.FullName).Hash.ToLowerInvariant()}
    }
    return @($data|Sort-Object path)
}
try{
    $nativeOrigin=Start-TestServer $origin $originPort 'pure-origin'
    $seed=Start-GuardedClient 'seed';$owned+=@($seed)
    $limit=[DateTime]::UtcNow.AddSeconds(110)
    while(!(Test-Path -LiteralPath (Join-Path $base 'seed-present'))){
        if($seed.HasExited -or $nativeOrigin.process.HasExited -or [DateTime]::UtcNow -gt $limit){throw 'Missing actual seed player login'};Start-Sleep -Milliseconds 300
    }
    Cmd $nativeOrigin 'tp OlelandSelfTest 0.5 -60 0.5'
    Cmd $nativeOrigin 'item replace entity OlelandSelfTest hotbar.8 with minecraft:brick 7'
    Cmd $nativeOrigin 'item replace entity OlelandSelfTest enderchest.2 with minecraft:emerald 11'
    Cmd $nativeOrigin 'execute in minecraft:overworld run setblock 2 -57 1 minecraft:redstone_block'
    foreach($force in @('minecraft:overworld 983 -611','minecraft:the_nether 33 51','minecraft:the_end -49 40')){
        $parts=$force.Split(' ');Cmd $nativeOrigin ("execute in "+$parts[0]+" run forceload add "+$parts[1]+" "+$parts[2])
    }
    $log=Join-Path $origin 'logs/latest.log';$limit=[DateTime]::UtcNow.AddSeconds(60)
    do{
        foreach($tuple in @('minecraft:overworld 983 110 -611 minecraft:diamond_block CV_ORIGIN_FAR','minecraft:the_nether 33 98 51 minecraft:emerald_block CV_ORIGIN_NETHER','minecraft:the_end -49 99 40 minecraft:gold_block CV_ORIGIN_END')){
            $p=$tuple.Split(' ');$xyz=$p[1..3]-join ' '
            Cmd $nativeOrigin ("execute in "+$p[0]+" run setblock "+$xyz+" "+$p[4])
            Cmd $nativeOrigin ("execute in "+$p[0]+" if block "+$xyz+" "+$p[4]+" run say "+$p[5])
        }
        Start-Sleep -Milliseconds 700;$text=Get-Content -LiteralPath $log -Raw
        if([DateTime]::UtcNow -gt $limit){throw 'Original Vanilla source did not create all three real markers'}
    }until($text.Contains('[Server] CV_ORIGIN_FAR') -and $text.Contains('[Server] CV_ORIGIN_NETHER') -and $text.Contains('[Server] CV_ORIGIN_END'))
    Save (Join-Path $base 'seed-release') 'original native three dimensions confirmed'
    Must-Client $seed 'seed' 90000
    Cmd $nativeOrigin 'save-all flush'
    Stop-TestServer $nativeOrigin
    # Only this newly generated isolated native world tree. Source copy is never opened in the product.
    $world=Join-Path $origin 'world';$saves=Join-Path $base 'source/saves'
    New-Item -ItemType Directory -Path $saves|Out-Null
    $source=Join-Path $saves 'pure-origin'
    Copy-Item -LiteralPath $world -Destination $source -Recurse
    $before=Hash-World $source;$nativeBefore=Hash-World $world
    if(($before|ConvertTo-Json -Compress)-ne ($nativeBefore|ConvertTo-Json -Compress)){throw 'Pure source copy differs from the actual closed native origin'}
    Save (Join-Path $base 'closed-source-before.json') ($before|ConvertTo-Json)
    Save (Join-Path $base 'origin-native-retired') 'Official original Vanilla native origin created and exited cleanly; copied bytes equal'
    $owner=Start-GuardedClient 'source';$owned+=@($owner)
    $limit=[DateTime]::UtcNow.AddSeconds(330)
    while(!$owner.HasExited -and [DateTime]::UtcNow -lt $limit){Observe-GuardedSavedSource;Start-Sleep -Milliseconds 500}
    Must-Client $owner 'source' 1000
    Assert-GuardedNative (Get-GuardedSavedPort) 'official closed-source online target'
    $after=Hash-World $source
    if(($before|ConvertTo-Json -Compress)-ne ($after|ConvertTo-Json -Compress)){throw 'Closed selected source byte changed'}
    Save (Join-Path $base 'closed-source-after.json') ($after|ConvertTo-Json)
    if(!(Test-Path -LiteralPath (Join-Path $receiver 'world/level.dat'))){throw 'Missing target saved pure synthetic data'}
    $offline=Start-TestServer $receiver $receiverPort 'pure-offline-replay'
    $mark=(Get-Content (Join-Path $base 'saved-marker') -Raw).Trim()
    Save (Join-Path $base 'join.txt') "$receiverPort $mark";Save (Join-Path $base 'edit') 'go';Save (Join-Path $base 'leave') 'go';Save (Join-Path $base 'saved-peer') 'distinct official offline data-only replay'
    $peer=Start-GuardedClient 'peer';$owned+=@($peer);Must-Client $peer 'peer' 150000
    Stop-TestServer $offline
    if(($before|ConvertTo-Json -Compress)-ne ((Hash-World $source)|ConvertTo-Json -Compress)){throw 'Original closed source altered after target gameplay'}
    Write-Output "PURE VANILLA CLOSED SOURCE WHOLE-FILE BYTE PARITY: $($before.Count) files"
}finally{
    foreach($p in $owned){if(!$p.HasExited){$null=$p.CloseMainWindow();if(!$p.WaitForExit(12000)){Guard-Note "FORCED CLEANUP CLIENT PID=$($p.Id)";$p.Kill();$p.WaitForExit()}}}
    foreach($server in $servers){if(!$server.process.HasExited){Cmd $server 'stop';if(!$server.process.WaitForExit(25000)){Guard-Note "FORCED CLEANUP NATIVE PID=$($server.process.Id)";$server.process.Kill();$server.process.WaitForExit()}}}
    Stop-GuardedChildren
}
