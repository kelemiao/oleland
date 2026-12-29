<# Sequential, isolated, real Minecraft acceptance matrix. Requires Python 3.10+, Git, and Windows PowerShell. #>
param(
 [Parameter(Mandatory=$true)][string]$JavaExe,
 [Parameter(Mandatory=$true)][string]$SourceCommit,
 [ValidateSet('smoke','sandbox','singleplayer','ui','sync','routeprotection','export','litematica','dimension','disconnect','redstoneclock','pistonclock','tntdupe','heavy','soak','camera','carpet','carpetplus','via26')]
 [string[]]$Scenarios=@('sandbox','singleplayer','ui','sync','routeprotection','export','litematica','dimension','disconnect','redstoneclock','pistonclock','tntdupe','heavy','soak'),
 [ValidateRange(1,10)][int]$HeavyRepetitions=3,
 [ValidateRange(1,100)][int]$PistonIterations=14,
 [ValidateRange(30,1800)][int]$SoakSeconds=600,
 [string]$ViaServerJar,
 [switch]$AllowWorkingTree,
 [switch]$CustomFixture
)
$ErrorActionPreference='Stop'
$arguments=@('-B',(Join-Path $PSScriptRoot 'compat_matrix.py'),'--java',$JavaExe,'--commit',$SourceCommit,
 '--heavy',$HeavyRepetitions,'--piston',$PistonIterations,'--soak',$SoakSeconds)
if ($ViaServerJar) { $arguments+=@('--via',$ViaServerJar) }
if ($AllowWorkingTree) { $arguments+='--allow-working-tree' }
if ($CustomFixture) { $arguments+='--custom-fixture' }
& python @arguments --cases @Scenarios
exit $LASTEXITCODE
