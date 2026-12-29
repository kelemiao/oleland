# Two independent real GUI clients plus one dedicated child. Existing synthetic
# Fabric runtime/test EULA only. Never reads a launcher's profile, tokens or saves.
param([Parameter(Mandatory)][string]$Template,[Parameter(Mandatory)][string]$BridgeJar,
      [Parameter(Mandatory)][string]$Java,[Parameter(Mandatory)][string]$DevClasspath,
      [Parameter(Mandatory)][string]$DevLaunchConfig,[string]$CompiledOverlay='',
      [string]$PreparedLab='',[switch]$PrepareOnly,[switch]$SavedProof,[switch]$SameWindow,[ValidateSet('approve','reject','timeout')][string]$SavedAdmission='')
$ErrorActionPreference='Stop'
if($SameWindow -and ($SavedProof -or $SavedAdmission)){throw 'Select exactly one independent scenario'}
if($SavedAdmission){$SavedProof=$true}
$root=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
function Save([string]$path,[string]$data){[IO.File]::WriteAllText($path,$data,[Text.UTF8Encoding]::new($false))}
function Q([string]$s){'"'+$s.Replace('\','/').Replace('"','\"')+'"'}
if(!$PreparedLab){
    $templatePath=(Resolve-Path -LiteralPath $Template).Path
    if (!(Select-String -LiteralPath (Join-Path $templatePath 'eula.txt') -Quiet -Pattern '^eula=true$')){throw 'Use an already accepted test EULA'}
    $bridge=(Resolve-Path -LiteralPath $BridgeJar).Path
    $base=Join-Path $root ('build/kernel-tests/fabric-fork-'+[guid]::NewGuid().ToString('N'))
    $receiver=Join-Path $base 'receiver';$module=Join-Path $base 'development-mod'
    New-Item -ItemType Directory -Path $receiver,$module | Out-Null
    foreach($child in 'server.jar','eula.txt','libraries','versions','.fabric','mods','config'){
        $p=Join-Path $templatePath $child;if(Test-Path -LiteralPath $p){Copy-Item -LiteralPath $p -Destination $receiver -Recurse}
    }
    Copy-Item -LiteralPath $bridge -Destination (Join-Path $receiver 'mods/oleland-fabric-bridge.jar') -Force
    $bind=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0);$bind.Start()
    try{$port=$bind.LocalEndpoint.Port}finally{$bind.Stop()}
    Save (Join-Path $base 'port') ([string]$port)
    Save (Join-Path $receiver 'server.properties') ((@('server-ip=127.0.0.1',"server-port=$port",'level-name=world','level-type=minecraft\:flat',
        'enable-rcon=false','enable-query=false','management-server-enabled=false','view-distance=3','simulation-distance=3',
        'online-mode=false','max-players=1','level-seed=195421','generate-structures=false') -join "`n")+"`n")
    $cp=(Get-Content -LiteralPath $DevClasspath)[1] -split ';'
    $classes=@($cp|Where-Object {$_ -match '[\\/]build[\\/]classes[\\/]java[\\/]main$'})[0]
    $res=@($cp|Where-Object {$_ -match '[\\/]build[\\/]resources[\\/]main$'})[0]
    if(!$classes -or !$res -or !(Test-Path -LiteralPath (Join-Path $res 'fabric.mod.json'))){throw 'Expected Loom development classpath for this project'}
    foreach($d in $classes,$res){Get-ChildItem -LiteralPath $d|Copy-Item -Destination $module -Recurse -Force}
    if($CompiledOverlay){
        Get-ChildItem -LiteralPath (Join-Path (Resolve-Path $CompiledOverlay).Path 'io')|ForEach-Object{
            Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $module 'io') -Recurse -Force
        }
        Get-ChildItem -LiteralPath (Join-Path $root 'src/main/resources/assets/oleland/lang') -Filter '*.json'|Copy-Item -Destination (Join-Path $module 'assets/oleland/lang') -Force
    }
    if(!(Test-Path -LiteralPath (Join-Path $module 'io/github/kelemiao/oleland/selftest/ForkSourceTest.class'))){throw 'Build with -Poleland.selftest=fabricfork first'}
    $metaPath=Join-Path $module 'fabric.mod.json';$meta=(Get-Content -LiteralPath $metaPath -Raw|ConvertFrom-Json)
    if($meta.entrypoints.client -notcontains 'io.github.kelemiao.oleland.selftest.SelfTest'){
        $meta.entrypoints.client=@($meta.entrypoints.client)+@('io.github.kelemiao.oleland.selftest.SelfTest')
        Save $metaPath ($meta|ConvertTo-Json -Depth 16)
    }
    Save (Join-Path $base 'fixture-template') $templatePath
    Save (Join-Path $base 'fixture-bridge') $bridge
    if($SavedAdmission){Save (Join-Path $base 'saved-admission') $SavedAdmission}
    $runtime=(@($module)+@($cp|Where-Object {$_ -ne $classes -and $_ -ne $res})) -join ';'
    $cfg=(Resolve-Path -LiteralPath $DevLaunchConfig).Path
    foreach($role in 'source','peer'){
        $dir=Join-Path $base $role;New-Item -ItemType Directory -Path $dir|Out-Null
        $scenario=if($SameWindow -and $role -eq 'source'){'fabricfork-here'}elseif($SavedProof -and $role -eq 'source'){'fabricfork-saved'}elseif($role -eq 'source'){'fabricfork'}elseif($SavedAdmission){'fabricfork-saved-admission'}else{'fabricforkpeer'}
        Save (Join-Path $dir 'oleland-selftest.properties') "scenario=$scenario`nport=$port`nresult=$base/$role-result.txt`nstatus=$base/$role-status.txt`ntimeoutSeconds=310`n"
        Save (Join-Path $dir 'options.txt') "version:4671`nonboardAccessibility:false`nmaxFps:35`npauseOnLostFocus:false`nrenderDistance:5`nsimulationDistance:5`nfullscreen:false`n"
        $javaArgs=@('-Xms256m','-Xmx1800m','-XX:ActiveProcessorCount=3','-Dfile.encoding=UTF-8',("-Doleland.fork.lab="+$base),
            ('-Dfabric.dli.config='+$cfg),'-Dfabric.dli.env=client','-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient',
            '-classpath',$runtime,'net.fabricmc.devlaunchinjector.Main','--username','OlelandSelfTest','--accessToken','0',
            '--width','650','--height','400','--gameDir',$dir)
        Save (Join-Path $dir 'client.args') (($javaArgs|ForEach-Object {Q $_}) -join "`n")
    }
}else{
    $base=(Resolve-Path -LiteralPath $PreparedLab).Path
    $expected=[IO.Path]::GetFullPath((Join-Path $root 'build/kernel-tests/fabric-fork-'))
    if(!$base.StartsWith($expected,[StringComparison]::OrdinalIgnoreCase) -or (Split-Path $base -Leaf) -notmatch '^fabric-fork-[0-9a-f]{32}$'){throw 'Expected a dedicated, newly prepared fork test directory'}
    if(Test-Path -LiteralPath (Join-Path $base 'receiver/world')){throw 'Never replay into an already used server world'}
    $sourceScenario=if($SameWindow){'fabricfork-here'}elseif($SavedProof){'fabricfork-saved'}else{'fabricfork'}
    if(!(Select-String -LiteralPath (Join-Path $base 'source/oleland-selftest.properties') -Pattern ('^scenario='+[regex]::Escape($sourceScenario)+'$') -Quiet)){throw 'Prepared source scenario differs'}
    $savedMode=Join-Path $base 'saved-admission'
    if($SavedAdmission){
        if(!(Test-Path -LiteralPath $savedMode) -or (Get-Content -LiteralPath $savedMode -Raw).Trim() -ne $SavedAdmission){throw 'Prepared admission variant differs'}
    }elseif(Test-Path -LiteralPath $savedMode){throw 'Prepared admission fixture requires its explicit variant'}
    if(Test-Path -LiteralPath (Join-Path $base 'client-pids.txt')){throw 'Prepared fixture has already attempted actual gameplay; use a fresh lab'}
}
Write-Output "LAB=$base"
if($PrepareOnly){return}
. (Join-Path $PSScriptRoot 'native-run-guards.ps1')
Initialize-NativeGuards $base $Java
$receiverPort=Read-GuardedPort (Join-Path $base 'receiver/server.properties')
if($null-eq $receiverPort){throw 'Missing deliberate offline receiver endpoint'}
$owned=@()
try{
    foreach($role in $(if($SavedProof -or $SameWindow){'source'}else{'source','peer'})){
        $owned+=@(Start-GuardedClient $role)
    }
    # Each Start-GuardedClient immediately records its native handle and PID.
    $deadline=[DateTime]::UtcNow.AddSeconds(350)
    while([DateTime]::UtcNow -lt $deadline -and @($owned|Where-Object {!$_.HasExited}).Count){
        foreach($role in $(if($SavedProof -or $SameWindow){'source'}else{'source','peer'})){$r=Join-Path $base "$role-result.txt";if((Test-Path -LiteralPath $r) -and (Get-Content $r -First 1) -eq 'FAIL'){throw "$role native test failed, see $r"}}
        if($SavedProof){Observe-GuardedSavedSource}else{Observe-GuardedNative $receiverPort 'source'}
        Start-Sleep -Milliseconds 500
    }
    foreach($p in $owned){Assert-GuardedExit $p 'native client' 1000}
    if($SavedProof){Assert-GuardedNative (Get-GuardedSavedPort) 'production online source target'}
    else{Assert-GuardedNative $receiverPort 'bounded independent target'}
    foreach($role in $(if($SavedProof -or $SameWindow){'source'}else{'source','peer'})){$r=Join-Path $base "$role-result.txt";if(!(Test-Path $r) -or (Get-Content $r -First 1) -ne 'PASS'){throw "Missing native $role PASS"};Get-Content $r}
    if($SavedAdmission){
        # Separate already-offline fixture owns its own strict bridge process from inside the real peer GUI.
        $world=Join-Path $base 'receiver/world';if(!(Test-Path -LiteralPath (Join-Path $world 'level.dat'))){throw 'Missing saved synthetic game data'}
        $peer=Start-GuardedClient 'peer';$owned+=@($peer)
        $limit=[DateTime]::UtcNow.AddSeconds(190)
        while(!$peer.HasExited -and [DateTime]::UtcNow -lt $limit){
            Observe-GuardedNative $receiverPort 'peer'
            Start-Sleep -Milliseconds 500
        }
        Assert-GuardedExit $peer 'strict saved real client' 1000
        Assert-GuardedNative $receiverPort 'strict saved independent receiver'
        $r=Join-Path $base 'peer-result.txt';if(!(Test-Path $r) -or (Get-Content $r -First 1) -ne 'PASS'){throw "Missing strict admission PASS: $r"};Get-Content $r
    }elseif($SavedProof){
        # Independent fixture; original online production stage is retired and its settings are NEVER edited.
        $serverDir=Join-Path $base 'receiver';$world=Join-Path $serverDir 'world'
        if(!(Test-Path -LiteralPath (Join-Path $world 'level.dat'))){throw 'Missing verified native saved-world game data'}
        $info=[Diagnostics.ProcessStartInfo]::new()
        $info.FileName=(Resolve-Path -LiteralPath $Java).Path;$info.WorkingDirectory=$serverDir;$info.Arguments='-Xms256M -Xmx1200M -XX:ActiveProcessorCount=3 -jar server.jar nogui'
        $info.UseShellExecute=$false;$info.CreateNoWindow=$true;$info.RedirectStandardInput=$true
        $info.RedirectStandardOutput=$true;$info.RedirectStandardError=$true
        $serverProc=[Diagnostics.Process]::Start($info);$null=$serverProc.Handle;$out=$serverProc.StandardOutput.ReadToEndAsync();$err=$serverProc.StandardError.ReadToEndAsync()
        try{
            $log=Join-Path $serverDir 'logs/latest.log';$limit=[DateTime]::UtcNow.AddSeconds(80)
            while(!(Test-Path $log) -or !(Select-String -LiteralPath $log -Pattern 'Done \(' -Quiet)){
                if($serverProc.HasExited -or [DateTime]::UtcNow -gt $limit){throw 'Saved offline fixture failed to start'}
                Start-Sleep -Milliseconds 350
            }
            Observe-GuardedNative $receiverPort 'offline-direct' $serverProc
            $port=(Get-Content (Join-Path $base 'port') -Raw).Trim();$mark=(Get-Content (Join-Path $base 'saved-marker') -Raw).Trim()
            Save (Join-Path $base 'join.txt') "$port $mark";Save (Join-Path $base 'edit') 'go';Save (Join-Path $base 'leave') 'go';Save (Join-Path $base 'saved-peer') 'separate offline data-only replay'
            $peer=Start-GuardedClient 'peer';$owned+=@($peer)
            Assert-GuardedExit $peer 'cold native real client' 150000
            $r=Join-Path $base 'peer-result.txt';if(!(Test-Path $r) -or (Get-Content $r -First 1) -ne 'PASS'){throw "Missing real player replay PASS: $r"};Get-Content $r
        }finally{
            if(!$serverProc.HasExited){$serverProc.StandardInput.WriteLine('stop');$serverProc.StandardInput.Flush()
                if(!$serverProc.WaitForExit(25000)){Guard-Note "FORCED CLEANUP NATIVE PID=$($serverProc.Id)";$serverProc.Kill();$serverProc.WaitForExit();throw 'Offline native fixture did not stop normally'}}
            Save (Join-Path $base 'offline-server.log') $out.GetAwaiter().GetResult()
            Save (Join-Path $base 'offline-server-errors.log') $err.GetAwaiter().GetResult()
            Assert-GuardedExit $serverProc 'direct offline original server' 1000
            Assert-GuardedNative $receiverPort 'offline replay receiver'
        }
    }
}finally{
    foreach($p in $owned){if(!$p.HasExited){$null=$p.CloseMainWindow();if(!$p.WaitForExit(12000)){Guard-Note "FORCED CLEANUP CLIENT PID=$($p.Id)";$p.Kill();$p.WaitForExit()}}}
    Stop-GuardedChildren
}
