# Two independent real GUI clients plus one dedicated child. Existing synthetic
# Fabric runtime/test EULA only. Never reads a launcher's profile, tokens or saves.
param([Parameter(Mandatory)][string]$Template,[Parameter(Mandatory)][string]$BridgeJar,
      [Parameter(Mandatory)][string]$Java,[Parameter(Mandatory)][string]$DevClasspath,
      [Parameter(Mandatory)][string]$DevLaunchConfig,[string]$CompiledOverlay='',
      [string]$PreparedLab='',[switch]$PrepareOnly)
$ErrorActionPreference='Stop'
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
    $runtime=(@($module)+@($cp|Where-Object {$_ -ne $classes -and $_ -ne $res})) -join ';'
    $cfg=(Resolve-Path -LiteralPath $DevLaunchConfig).Path
    foreach($role in 'source','peer'){
        $dir=Join-Path $base $role;New-Item -ItemType Directory -Path $dir|Out-Null
        $scenario=if($role -eq 'source'){'fabricfork'}else{'fabricforkpeer'}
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
}
Write-Output "LAB=$base"
if($PrepareOnly){return}
$owned=@()
try{
    foreach($role in 'source','peer'){
        $dir=Join-Path $base $role
        $owned+=Start-Process -FilePath (Resolve-Path -LiteralPath $Java) -ArgumentList '@client.args' -WorkingDirectory $dir -WindowStyle Hidden -RedirectStandardOutput (Join-Path $dir 'stdout.log') -RedirectStandardError (Join-Path $dir 'stderr.log') -PassThru
    }
    Save (Join-Path $base 'client-pids.txt') (($owned|ForEach-Object Id) -join "`n")
    $deadline=[DateTime]::UtcNow.AddSeconds(350)
    while([DateTime]::UtcNow -lt $deadline -and @($owned|Where-Object {!$_.HasExited}).Count){
        foreach($role in 'source','peer'){$r=Join-Path $base "$role-result.txt";if((Test-Path -LiteralPath $r) -and (Get-Content $r -First 1) -eq 'FAIL'){throw "$role native test failed, see $r"}}
        Start-Sleep -Seconds 1
    }
    foreach($p in $owned){if(!$p.HasExited -or $p.ExitCode -ne 0){throw 'Native client failed or timed out'}}
    foreach($role in 'source','peer'){$r=Join-Path $base "$role-result.txt";if(!(Test-Path $r) -or (Get-Content $r -First 1) -ne 'PASS'){throw "Missing native $role PASS"};Get-Content $r}
}finally{
    foreach($p in $owned){if(!$p.HasExited){$null=$p.CloseMainWindow();if(!$p.WaitForExit(12000)){$p.Kill()}}}
}
