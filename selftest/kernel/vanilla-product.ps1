# Official native product source + a DIFFERENT offline synthetic replay. No account credentials, no bridge.
param([Parameter(Mandatory)][string]$Template,[Parameter(Mandatory)][string]$Java,
      [Parameter(Mandatory)][string]$DevClasspath,[Parameter(Mandatory)][string]$DevLaunchConfig,[string]$CompiledOverlay='')
$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
function Save([string]$path,[string]$data){[IO.File]::WriteAllText($path,$data,[Text.UTF8Encoding]::new($false))}
function Q([string]$s){'"'+$s.Replace('\','/').Replace('"','\"')+'"'}
$templatePath=(Resolve-Path -LiteralPath $Template).Path
if(!(Select-String -LiteralPath (Join-Path $templatePath 'eula.txt') -Quiet -Pattern '^eula=true$')){throw 'Use an already accepted synthetic test EULA'}
$server=(Join-Path $templatePath 'server.jar')
if((Get-FileHash -LiteralPath $server).Hash.ToLowerInvariant() -ne 'f83b8e093865806f931c7e34aae41b177d4c076335263dd124c75d6d65dd1726'){throw 'Expected fixed official 1.21.11'}
$base=Join-Path $root ('build/kernel-tests/fabric-fork-'+[guid]::NewGuid().ToString('N'))
$receiver=Join-Path $base 'receiver';$module=Join-Path $base 'development-mod'
New-Item -ItemType Directory -Path $receiver,$module | Out-Null
foreach($child in 'server.jar','eula.txt'){Copy-Item -LiteralPath (Join-Path $templatePath $child) -Destination $receiver}
$bind=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0);$bind.Start()
try{$port=$bind.LocalEndpoint.Port}finally{$bind.Stop()}
Save (Join-Path $base 'port') ([string]$port)
Save (Join-Path $receiver 'server.properties') ((@('server-ip=127.0.0.1',"server-port=$port",'level-name=world','enable-rcon=false','enable-query=false','management-server-enabled=false','view-distance=3','simulation-distance=3','online-mode=false','max-players=1') -join "`n")+"`n")
$cp=(Get-Content -LiteralPath $DevClasspath)[1] -split ';'
$classes=@($cp|Where-Object {$_ -match '[\\/]build[\\/]classes[\\/]java[\\/]main$'})[0]
$res=@($cp|Where-Object {$_ -match '[\\/]build[\\/]resources[\\/]main$'})[0]
if(!$classes -or !$res -or !(Test-Path -LiteralPath (Join-Path $res 'fabric.mod.json'))){throw 'Expected Loom development classpath for this project'}
foreach($d in $classes,$res){Get-ChildItem -LiteralPath $d |Copy-Item -Destination $module -Recurse -Force}
if($CompiledOverlay){
    Get-ChildItem -LiteralPath (Join-Path (Resolve-Path $CompiledOverlay).Path 'io')|ForEach-Object{Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $module 'io') -Recurse -Force}
}
if(!(Test-Path -LiteralPath (Join-Path $module 'io/github/kelemiao/oleland/selftest/VanillaProductTest.class'))){throw 'Build actual product and selftest first'}
$metaPath=Join-Path $module 'fabric.mod.json';$meta=(Get-Content -LiteralPath $metaPath -Raw|ConvertFrom-Json)
if($meta.entrypoints.client -notcontains 'io.github.kelemiao.oleland.selftest.SelfTest'){
    $meta.entrypoints.client=@($meta.entrypoints.client)+@('io.github.kelemiao.oleland.selftest.SelfTest')
    Save $metaPath ($meta|ConvertTo-Json -Depth 16)
}
Save (Join-Path $base 'fixture-template') $templatePath
$runtime=(@($module)+@($cp|Where-Object {$_ -ne $classes -and $_ -ne $res})) -join ';'
$cfg=(Resolve-Path -LiteralPath $DevLaunchConfig).Path
foreach($role in 'source','peer'){
    $dir=Join-Path $base $role;New-Item -ItemType Directory -Path $dir|Out-Null
    $scenario=if($role -eq 'source'){'vanilla-product'}else{'fabricforkpeer'}
    Save (Join-Path $dir 'oleland-selftest.properties') "scenario=$scenario`nport=$port`nresult=$base/$role-result.txt`nstatus=$base/$role-status.txt`ntimeoutSeconds=310`n"
    Save (Join-Path $dir 'options.txt') "version:4671`nonboardAccessibility:false`nmaxFps:35`npauseOnLostFocus:false`nrenderDistance:5`nsimulationDistance:5`nfullscreen:false`n"
    $javaArgs=@('-Xms256m','-Xmx1800m','-XX:ActiveProcessorCount=3','-Dfile.encoding=UTF-8',("-Doleland.fork.lab="+$base),
        ('-Dfabric.dli.config='+$cfg),'-Dfabric.dli.env=client','-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient',
        '-classpath',$runtime,'net.fabricmc.devlaunchinjector.Main','--username','OlelandSelfTest','--accessToken','0','--width','650','--height','400','--gameDir',$dir)
    Save (Join-Path $dir 'client.args') (($javaArgs|ForEach-Object{Q $_}) -join "`n")
}
Write-Output "LAB=$base"
. (Join-Path $PSScriptRoot 'native-run-guards.ps1')
Initialize-NativeGuards $base $Java
$receiverPort=Read-GuardedPort (Join-Path $receiver 'server.properties')
function Wait-Client($process,[string]$role,[int]$timeout){
    if($role -eq 'source'){
        $until=[DateTime]::UtcNow.AddMilliseconds($timeout)
        while(!$process.HasExited -and [DateTime]::UtcNow -lt $until){Observe-GuardedSavedSource;Start-Sleep -Milliseconds 500}
        Assert-GuardedExit $process "official vanilla $role client" 1000
        $pool=Join-Path $base 'source/oleland/independent/runs'
        $stages=@(Get-ChildItem -LiteralPath $pool -Directory)
        if($stages.Count-ne 2){throw 'Expected exactly two independent official native stages: fresh and saved'}
        $ports=@($stages|ForEach-Object {Read-GuardedPort (Join-Path $_.FullName 'server.properties')})
        if($ports.Count-ne 2 -or $ports[0]-eq $ports[1]){throw 'Missing distinct native stage ports'}
        foreach($p in $ports){Assert-GuardedNative $p 'official vanilla online stage'}
    }else{Assert-GuardedExit $process "offline native $role client" $timeout}
    $r=Join-Path $base "$role-result.txt";if(!(Test-Path -LiteralPath $r) -or (Get-Content -LiteralPath $r -First 1) -ne 'PASS'){throw "Missing $role native result"}
    Get-Content -LiteralPath $r
}
$owned=@();$serverProc=$null
try{
    $source=Start-GuardedClient 'source';$owned+=@($source);Wait-Client $source 'source' 330000
    if(!(Test-Path -LiteralPath (Join-Path $receiver 'world/level.dat'))){throw 'Missing verified synthetic saved world'}
    $info=[Diagnostics.ProcessStartInfo]::new()
    $info.FileName=(Resolve-Path -LiteralPath $Java).Path;$info.WorkingDirectory=$receiver
    $info.Arguments='-Xms256M -Xmx1200M -XX:ActiveProcessorCount=3 -jar server.jar nogui'
    $info.UseShellExecute=$false;$info.CreateNoWindow=$true;$info.RedirectStandardInput=$true
    $info.RedirectStandardOutput=$true;$info.RedirectStandardError=$true
    $serverProc=[Diagnostics.Process]::Start($info);$null=$serverProc.Handle;$out=$serverProc.StandardOutput.ReadToEndAsync();$err=$serverProc.StandardError.ReadToEndAsync()
    $log=Join-Path $receiver 'logs/latest.log';$limit=[DateTime]::UtcNow.AddSeconds(80)
    while(!(Test-Path $log) -or !(Select-String -LiteralPath $log -Pattern 'Done \(' -Quiet)){
        if($serverProc.HasExited -or [DateTime]::UtcNow -gt $limit){throw 'Offline native test receiver did not start'};Start-Sleep -Milliseconds 350
    }
    Observe-GuardedNative $receiverPort 'offline-direct' $serverProc
    $mark=(Get-Content (Join-Path $base 'saved-marker') -Raw).Trim()
    Save (Join-Path $base 'join.txt') "$port $mark";Save (Join-Path $base 'edit') 'go';Save (Join-Path $base 'leave') 'go';Save (Join-Path $base 'saved-peer') 'separate offline official pure-data replay'
    $peer=Start-GuardedClient 'peer';$owned+=@($peer);Wait-Client $peer 'peer' 150000
}finally{
    if($serverProc){
        if(!$serverProc.HasExited){$serverProc.StandardInput.WriteLine('stop');$serverProc.StandardInput.Flush();if(!$serverProc.WaitForExit(25000)){Guard-Note "FORCED CLEANUP NATIVE PID=$($serverProc.Id)";$serverProc.Kill();$serverProc.WaitForExit();throw 'Offline native fixture did not stop normally'}}
        Save (Join-Path $base 'offline-server.log') $out.GetAwaiter().GetResult();Save (Join-Path $base 'offline-server-errors.log') $err.GetAwaiter().GetResult()
        Assert-GuardedExit $serverProc 'direct vanilla offline original server' 1000
        Assert-GuardedNative $receiverPort 'official vanilla offline replay'
    }
    foreach($p in $owned){if(!$p.HasExited){$null=$p.CloseMainWindow();if(!$p.WaitForExit(12000)){Guard-Note "FORCED CLEANUP CLIENT PID=$($p.Id)";$p.Kill();$p.WaitForExit()}}}
    Stop-GuardedChildren
}
