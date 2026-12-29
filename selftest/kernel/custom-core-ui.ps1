# Actual isolated native-source client UI: read-only custom review and real
# confirmation cancellation. Never starts any custom runtime, never online login.
param([Parameter(Mandatory=$true)][string]$NeoForgeTemplate,[Parameter(Mandatory=$true)][string]$NeoForgeBridge,
 [Parameter(Mandatory=$true)][string]$Java)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$work=Join-Path $root ('build/kernel-tests/custom-ui-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work|Out-Null
$template=(Resolve-Path -LiteralPath $NeoForgeTemplate).Path
$bridge=(Resolve-Path -LiteralPath $NeoForgeBridge).Path
if(!(Select-String -LiteralPath (Join-Path $template 'eula.txt') -Pattern '^eula=true$' -Quiet)){throw 'Prior applicable isolated EULA required'}
$prior=$env:JAVA_TOOL_OPTIONS
try{
 $env:JAVA_TOOL_OPTIONS=' "-Doleland.test.neoforgeTemplate='+$template+'" "-Doleland.test.neoforgeBridge='+$bridge+'"'
 powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $root 'selftest/run-selftest.ps1') -Scenario customcoreui -TimeoutSeconds 300 -JavaExe $Java |
  Tee-Object -FilePath (Join-Path $work 'run.log')
 if(Test-Path -LiteralPath (Join-Path $root 'build/selftest/result.txt')){Copy-Item -LiteralPath (Join-Path $root 'build/selftest/result.txt') -Destination (Join-Path $work 'result.txt')}
 if($LASTEXITCODE -ne 0){throw 'Native custom core UI review/cancel failed'}
 Write-Output "PASS actual custom review, wrong digest, native confirmation cancel, unadapted refusal, original source preservation: $work"
}finally{$env:JAVA_TOOL_OPTIONS=$prior}
