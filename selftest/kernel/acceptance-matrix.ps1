<#
.SYNOPSIS
Sequential same-source actual Minecraft acceptance matrix, with an exact
per-run mod/source/artifact manifest. Always uses an isolated test checkout.
#>
param(
 [Parameter(Mandatory=$true)][string]$JavaExe,
 [Parameter(Mandatory=$true)][string]$SourceCommit,
 [ValidateSet('sandbox','singleplayer','ui','sync','routeprotection','export','litematica','dimension','disconnect','redstoneclock','pistonclock','tntdupe','heavy','soak','camera','carpet','carpetplus','via26')]
 [string[]]$Scenarios=@('sandbox','singleplayer','ui','sync','routeprotection','export','litematica','dimension','disconnect','redstoneclock','pistonclock','tntdupe','heavy','soak'),
 [ValidateRange(1,10)][int]$HeavyRepetitions=3,
 [ValidateRange(1,100)][int]$PistonIterations=14,
 [ValidateRange(30,1800)][int]$SoakSeconds=600,
 [string]$ViaServerJar
)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
if($SourceCommit -notmatch '^[0-9a-f]{40}$'){throw 'Exact reviewed source commit required'}
if('via26' -in $Scenarios -and !$ViaServerJar){throw 'via26 requires an explicit reviewed official 26.2 server jar and isolated ViaFabricPlus mod set'}
$runner=Join-Path $root 'selftest/run-selftest.ps1'
$work=Join-Path $root ('build/acceptance/matrix-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work -Force|Out-Null
$sourceRoots=@('src','bridge','selftest','gradle')
function Read-Hashes($files){
 @($files|Sort-Object FullName|ForEach-Object{
  [ordered]@{path=$_.FullName.Substring($root.Length+1).Replace([char]92,[char]47);sha256=(Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant()}
 })
}
$sourceFiles=@(foreach($folder in $sourceRoots){Get-ChildItem -LiteralPath (Join-Path $root $folder) -Recurse -File})
$sourceFiles+=@(foreach($file in @('build.gradle.kts','settings.gradle.kts','stonecutter.properties.toml')){Get-Item -LiteralPath (Join-Path $root $file)})
$modDir=Join-Path $root 'run-selftest/client/mods'
$mods=@();if(Test-Path -LiteralPath $modDir){$mods=Read-Hashes @(Get-ChildItem -LiteralPath $modDir -File -Filter '*.jar')}
$artifacts=@();$libs=Join-Path $root 'build/libs'
if(Test-Path -LiteralPath $libs){$artifacts=Read-Hashes @(Get-ChildItem -LiteralPath $libs -Recurse -File -Filter '*.jar')}
$sourceHashes=Read-Hashes $sourceFiles
[ordered]@{commit=$SourceCommit;java=(Resolve-Path -LiteralPath $JavaExe).Path;started=(Get-Date).ToUniversalTime().ToString('o');sources=$sourceHashes;mods=$mods;artifacts=$artifacts} |
 ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $work 'manifest.json') -Encoding UTF8
$results=@()
foreach($scenario in $Scenarios){
 $rounds=if($scenario -eq 'heavy'){$HeavyRepetitions}else{1}
 for($n=1;$n -le $rounds;$n++){
  $label="$scenario-$n";$case=Join-Path $work $label
  New-Item -ItemType Directory -Path $case|Out-Null
  $iterations=if($scenario -in @('sandbox','singleplayer')){20}elseif($scenario -eq 'pistonclock'){$PistonIterations}else{1}
  $timeout=if($scenario -eq 'soak'){$SoakSeconds+300}else{480}
  $before=(Get-Date).ToUniversalTime();Write-Output "MATRIX START $label"
  $caseArgs=@('-Scenario',$scenario,'-FreshServer','-Iterations',$iterations,'-SoakSeconds',$SoakSeconds,'-TimeoutSeconds',$timeout,'-JavaExe',$JavaExe)
  if($scenario -eq 'via26'){$caseArgs+=@('-ServerJar',(Resolve-Path -LiteralPath $ViaServerJar).Path)}
  powershell.exe -NoProfile -ExecutionPolicy Bypass -File $runner @caseArgs *> (Join-Path $case 'run.log')
  $exit=$LASTEXITCODE
  $result=Join-Path $root 'build/selftest/result.txt'
  $fresh=(Test-Path -LiteralPath $result) -and (Get-Item -LiteralPath $result).LastWriteTimeUtc -ge $before.AddSeconds(-1)
  $lines=@();if($fresh){Copy-Item -LiteralPath $result -Destination (Join-Path $case 'result.txt');$lines=@(Get-Content -LiteralPath $result)}
  $passed=$exit -eq 0 -and $lines.Count -ge 2 -and $lines[0] -eq 'PASS' -and $lines[1] -eq "SCENARIO $scenario"
  $clientLog=Join-Path $root 'run-selftest/client/logs/latest.log'
  if(Test-Path -LiteralPath $clientLog){Copy-Item -LiteralPath $clientLog -Destination (Join-Path $case 'client.log')}
  $results+= [ordered]@{scenario=$scenario;round=$n;passed=$passed;exit=$exit;checks=@($lines|Where-Object {$_ -like 'CHECK PASS *'}).Count;seconds=[int]((Get-Date).ToUniversalTime()-$before).TotalSeconds;result=(Join-Path $label 'result.txt')}
  $results|ConvertTo-Json -Depth 5|Set-Content -LiteralPath (Join-Path $work 'results.json') -Encoding UTF8
  Write-Output ("MATRIX {0} {1}: {2} checks" -f $label,$(if($passed){'PASS'}else{'FAIL'}),$results[-1].checks)
  # A changed source tree invalidates the remaining same-candidate evidence.
  if(Compare-Object ($sourceHashes|ForEach-Object {$_.path+':'+$_.sha256}) ((Read-Hashes $sourceFiles)|ForEach-Object {$_.path+':'+$_.sha256})){throw 'Source candidate changed during matrix'}
 }
}
Write-Output "MATRIX RESULTS $work"
if($results.Where({!$_.passed}).Count){exit 1}
