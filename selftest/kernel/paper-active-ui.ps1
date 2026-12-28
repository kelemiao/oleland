# Actual native active Paper command and UI proof. No target player login.
param(
 [Parameter(Mandatory=$true)][string]$FabricTemplate,[Parameter(Mandatory=$true)][string]$FabricBridge,
 [Parameter(Mandatory=$true)][string]$PaperTemplate,
 [Parameter(Mandatory=$true)][string]$PlatformBridge,
 [Parameter(Mandatory=$true)][string]$Java
)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$client=Join-Path $root 'run-selftest/client/oleland/independent'
$names=@('profile.properties','paper.properties')
foreach($name in $names){if(Test-Path -LiteralPath (Join-Path $client $name)){throw 'Use a clean isolated development client; reviewed profile exists'}}
$work=Join-Path $root ('build/kernel-tests/paper-active-ui-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work|Out-Null
$values=@{
 fabricTemplate=(Resolve-Path -LiteralPath $FabricTemplate).Path
 fabricBridge=(Resolve-Path -LiteralPath $FabricBridge).Path
 paperTemplate=(Resolve-Path -LiteralPath $PaperTemplate).Path
 platformBridge=(Resolve-Path -LiteralPath $PlatformBridge).Path
}
foreach($template in @($values.fabricTemplate,$values.paperTemplate)){
 if(!(Select-String -LiteralPath (Join-Path $template 'eula.txt') -Pattern '^eula=true$' -Quiet)){throw 'Already accepted loopback test EULA required'}
}
$prior=$env:JAVA_TOOL_OPTIONS
try{
 $env:JAVA_TOOL_OPTIONS=($values.GetEnumerator()|ForEach-Object{' "-Doleland.test.'+$_.Key+'='+$_.Value+'"'}) -join ''
 $before=(Get-Date).ToUniversalTime()
 powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $root 'selftest/run-selftest.ps1') -Scenario paperactiveui -TimeoutSeconds 600 -JavaExe $Java |
  Tee-Object -FilePath (Join-Path $work 'run.log')
 $exitCode=$LASTEXITCODE
 $result=Join-Path $root 'build/selftest/result.txt'
 if(!(Test-Path -LiteralPath $result) -or (Get-Item -LiteralPath $result).LastWriteTimeUtc -lt $before.AddSeconds(-1)){
  throw 'No fresh active Paper UI result'
 }
 $lines=Get-Content -LiteralPath $result
 if($lines.Count -lt 2 -or 'SCENARIO paperactiveui' -notin $lines){throw 'Wrong UI result scenario'}
 Copy-Item -LiteralPath $result -Destination (Join-Path $work 'result.txt')
 if($exitCode -ne 0 -or $lines[0] -ne 'PASS'){throw 'Native active Paper UI failed'}
 Write-Output "PASS actual active Paper UI, source preservation, proof, step and child retirement: $work"
}finally{
 $env:JAVA_TOOL_OPTIONS=$prior
 # Only these new fixture profiles did not exist before this run. Preserve their
 # exact review records without leaving them active in the isolated test client.
 foreach($name in $names){
  $file=Join-Path $client $name
  if(Test-Path -LiteralPath $file -PathType Leaf){Move-Item -LiteralPath $file -Destination (Join-Path $work $name)}
 }
}
