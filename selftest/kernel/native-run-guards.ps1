# Isolated GUI/native fixture process ownership. Keep Windows PowerShell 5.1's
# native process HANDLE immediately, otherwise ExitCode may be null after exit.
# Never adopt/kill any process solely by a port or name. Imported by test runners.
function Initialize-NativeGuards([string]$lab,[string]$javaPath){
    $script:guardLab=(Resolve-Path -LiteralPath $lab).Path
    $script:guardJava=(Resolve-Path -LiteralPath $javaPath).Path
    $script:guardClients=[ordered]@{}
    $script:guardChildren=@{}
    $script:guardEvidence=Join-Path $script:guardLab 'guarded-processes.log'
}
function Guard-Note([string]$line){
    Add-Content -LiteralPath $script:guardEvidence -Encoding UTF8 -Value $line
}
function Start-GuardedClient([string]$role){
    if($role -notin 'seed','source','peer' -or $script:guardClients.Contains($role)){throw 'Unexpected/duplicate isolated client role'}
    $dir=(Resolve-Path -LiteralPath (Join-Path $script:guardLab $role)).Path
    if((Split-Path $dir -Parent) -ne $script:guardLab){throw 'Client directory escaped the fixture'}
    $p=Start-Process -FilePath $script:guardJava -ArgumentList '@client.args' -WorkingDirectory $dir -WindowStyle Hidden -RedirectStandardOutput (Join-Path $dir 'stdout.log') -RedirectStandardError (Join-Path $dir 'stderr.log') -PassThru
    $null=$p.Handle
    $script:guardClients[$role]=$p
    Guard-Note "CLIENT START $role PID=$($p.Id) START=$($p.StartTime.ToUniversalTime().ToString('o'))"
    [IO.File]::WriteAllText((Join-Path $script:guardLab 'client-pids.txt'),(($script:guardClients.Values|ForEach-Object Id) -join "`n"),[Text.UTF8Encoding]::new($false))
    return $p
}
function Assert-GuardedExit($process,[string]$label,[int]$timeoutMs){
    if(!$process.WaitForExit($timeoutMs)){throw "$label PID=$($process.Id) did not exit"}
    $process.Refresh()
    $code=$process.ExitCode
    if($null -eq $code -or $code -ne 0){throw "$label PID=$($process.Id) invalid native exit code=[$code]"}
    Guard-Note "EXIT0 $label PID=$($process.Id)"
}
function Read-GuardedPort([string]$settings){
    if(!(Test-Path -LiteralPath $settings -PathType Leaf)){return $null}
    $bind=@(Select-String -LiteralPath $settings -Pattern '^server-ip=127\.0\.0\.1\s*$')
    $port=@(Select-String -LiteralPath $settings -Pattern '^server-port=([0-9]+)\s*$')
    if($bind.Count-ne 1 -or $port.Count-ne 1){throw 'Expected one exact loopback fixture address'}
    $n=[int]$port[0].Matches[0].Groups[1].Value
    if($n -lt 1 -or $n -gt 65535){throw 'Invalid fixture port'}
    return $n
}
function Guard-Listeners([int]$port){
    # Do not confuse unavailable TCP inventory with a successfully closed port.
    try{return @(Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction Stop)}
    catch{if($_.FullyQualifiedErrorId -like 'CmdletizationQuery_NotFound*'){return @()};throw}
}
function Observe-GuardedNative([int]$port,[string]$role,$directProcess=$null){
    $key=[string]$port
    if($script:guardChildren.ContainsKey($key)){return}
    $listeners=@(Guard-Listeners $port)
    if($listeners.Count-eq 0){return}
    if($listeners.Count-ne 1 -or $listeners[0].LocalAddress-ne '127.0.0.1'){throw "Unexpected listener(s) for isolated port $port"}
    $id=[int]$listeners[0].OwningProcess
    if($null-ne $directProcess){
        if($id-ne $directProcess.Id){throw "Port $port did not belong to the directly started native process"}
        $child=$directProcess
        $null=$child.Handle
        $parent=[int]$PID
    }else{
        if(!$script:guardClients.Contains($role)){throw 'Unexpected native child role'}
        $owner=$script:guardClients[$role]
        if($owner.HasExited){throw "Listener $port existed after its client exited"}
        $info=Get-CimInstance -ClassName Win32_Process -Filter "ProcessId=$id" -ErrorAction Stop
        if($null-eq $info -or [int]$info.ParentProcessId-ne $owner.Id -or
                ![string]::Equals($info.ExecutablePath,$script:guardJava,[StringComparison]::OrdinalIgnoreCase)){throw "Listener $port PID=$id is not the test-owned Java child of $role"}
        $child=Get-Process -Id $id -ErrorAction Stop
        $null=$child.Handle
        if($child.StartTime-lt $owner.StartTime){throw "Native child PID $id predates its owning client"}
        $parent=$owner.Id
    }
    $script:guardChildren[$key]=$child
    Guard-Note "NATIVE LISTEN role=$role PID=$id PARENT=$parent PORT=$port START=$($child.StartTime.ToUniversalTime().ToString('o'))"
}
function Assert-GuardedNative([int]$port,[string]$label){
    $key=[string]$port
    if(!$script:guardChildren.ContainsKey($key)){throw "Did not observe the real native listener $label port=$port"}
    Assert-GuardedExit $script:guardChildren[$key] "$label native child" 15000
    if(@(Guard-Listeners $port).Count-ne 0){throw "Listener $port still present after its owning process retired"}
    Guard-Note "PORT CLOSED $label PORT=$port"
}
function Observe-GuardedSavedSource{
    $pool=Join-Path $script:guardLab 'source/oleland/independent/runs'
    if(!(Test-Path -LiteralPath $pool -PathType Container)){return}
    foreach($dir in Get-ChildItem -LiteralPath $pool -Directory){
        if($dir.Name-notmatch '^oleland-[0-9]+$'){throw 'Unexpected source test stage path'}
        $port=Read-GuardedPort (Join-Path $dir.FullName 'server.properties')
        if($null-ne $port){Observe-GuardedNative $port 'source'}
    }
}
function Get-GuardedSavedPort{
    $pool=(Resolve-Path -LiteralPath (Join-Path $script:guardLab 'source/oleland/independent/runs')).Path
    $record=Join-Path $script:guardLab 'tested-stage'
    $stage=(Resolve-Path -LiteralPath (Get-Content -LiteralPath $record -Raw).Trim()).Path
    if((Split-Path $stage -Parent)-ne $pool -or (Split-Path $stage -Leaf)-notmatch '^oleland-[0-9]+$'){throw 'Recorded native stage escaped the isolated source'}
    $port=Read-GuardedPort (Join-Path $stage 'server.properties')
    if($null-eq $port){throw 'Missing recorded source native port'}
    return $port
}
function Stop-GuardedChildren{
    # On failure only the exact process objects whose PID/parent/port were verified.
    foreach($child in $script:guardChildren.Values){
        if(!$child.HasExited){Guard-Note "FORCED CLEANUP NATIVE PID=$($child.Id)";$child.Kill();$child.WaitForExit()}
    }
}
