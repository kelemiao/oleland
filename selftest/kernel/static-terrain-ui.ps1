# Actual client UI static terrain proof; second native login confirmation is
# declined by the synthetic fixture. Never launches a production player login.
param(
 [Parameter(Mandatory=$true)][string]$FabricTemplate,[Parameter(Mandatory=$true)][string]$FabricBridge,
 [Parameter(Mandatory=$true)][string]$PaperTemplate,[Parameter(Mandatory=$true)][string]$FoliaTemplate,
 [Parameter(Mandatory=$true)][string]$PlatformBridge,
 [Parameter(Mandatory=$true)][string]$Java,[switch]$BackpackOnly,[switch]$GameplayOnly,[string]$PurpurTemplate,[switch]$PurpurOnly
)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$client=Join-Path $root 'run-selftest/client/oleland/independent'
$names=@('profile.properties','paper.properties','folia.properties','purpur.properties')
foreach($name in $names){if(Test-Path -LiteralPath (Join-Path $client $name)){throw 'Use a clean isolated development client; reviewed profile exists'}}
$work=Join-Path $root ('build/kernel-tests/static-ui-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work|Out-Null
$values=@{
 fabricTemplate=(Resolve-Path -LiteralPath $FabricTemplate).Path
 fabricBridge=(Resolve-Path -LiteralPath $FabricBridge).Path
 paperTemplate=(Resolve-Path -LiteralPath $PaperTemplate).Path
 foliaTemplate=(Resolve-Path -LiteralPath $FoliaTemplate).Path
 platformBridge=(Resolve-Path -LiteralPath $PlatformBridge).Path
}
foreach($template in @($values.fabricTemplate,$values.paperTemplate,$values.foliaTemplate)){
 if(!(Select-String -LiteralPath (Join-Path $template 'eula.txt') -Pattern '^eula=true$' -Quiet)){throw 'Already accepted loopback test EULA required'}
}
if((@($BackpackOnly,$GameplayOnly,$PurpurOnly)|Where-Object {$_}).Count -gt 1){throw 'Choose exactly one player transfer scope'}
if($PurpurOnly){if(!$PurpurTemplate){throw 'Reviewed Purpur template required'};$values.purpurOnly='true';$values.purpurTemplate=(Resolve-Path -LiteralPath $PurpurTemplate).Path;if(!(Select-String -LiteralPath (Join-Path $values.purpurTemplate 'eula.txt') -Pattern '^eula=true$' -Quiet)){throw 'Already accepted loopback EULA required for Purpur'}}
if($BackpackOnly){$values.backpackOnly='true'}
if($GameplayOnly){$values.gameplayOnly='true'}
$prior=$env:JAVA_TOOL_OPTIONS
try{
 $env:JAVA_TOOL_OPTIONS=($values.GetEnumerator()|ForEach-Object{' "-Doleland.test.'+$_.Key+'='+$_.Value+'"'}) -join ''
 powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $root 'selftest/run-selftest.ps1') -Scenario platformterrainui -TimeoutSeconds 600 -JavaExe $Java |
  Tee-Object -FilePath (Join-Path $work 'run.log')
 if(Test-Path -LiteralPath (Join-Path $root 'build/selftest/result.txt')){Copy-Item -LiteralPath (Join-Path $root 'build/selftest/result.txt') -Destination (Join-Path $work 'result.txt')}
 if($LASTEXITCODE -ne 0){throw 'Native static terrain UI failed'}
 Write-Output "PASS actual static terrain UI, source preservation, proof and child retirement: $work"
}finally{
 $env:JAVA_TOOL_OPTIONS=$prior
 # Only these new fixture profiles did not exist before this run. Preserve their
 # exact review records without leaving them active in the isolated test client.
 foreach($name in $names){
  $file=Join-Path $client $name
  if(Test-Path -LiteralPath $file -PathType Leaf){Move-Item -LiteralPath $file -Destination (Join-Path $work $name)}
 }
}
