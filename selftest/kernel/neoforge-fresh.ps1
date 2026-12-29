param(
 [Parameter(Mandatory=$true)][string]$Template,
 [Parameter(Mandatory=$true)][string]$Bridge,
 [string]$MappedCache,[string]$JavaHome='C:\Program Files\Java\jdk-21.0.10',
 [switch]$CompileOnly,[string]$CompiledClasses
)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$template=(Resolve-Path -LiteralPath $Template).Path
$bridge=(Resolve-Path -LiteralPath $Bridge).Path
$work=Join-Path $root ('build/kernel-tests/neoforge-fresh-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work|Out-Null
$kernel=Join-Path $root 'src/main/java/io/github/kelemiao/oleland/kernel'
$cache=if($MappedCache){(Resolve-Path -LiteralPath $MappedCache).Path}else{Join-Path $root '.gradle/loom-cache'}
$mapped=Get-ChildItem $cache -Recurse -Filter 'minecraft-merged*1.21.11*.jar'|Where Name -notmatch 'sources|javadoc'|Select -First 1
$deps=Join-Path $cache 'projects/1.21.11/remapClasspath.txt'
if(!$mapped -or !(Test-Path $deps)){throw 'No mapped 1.21.11 classpath'}
if($CompiledClasses){
 $classes=(Resolve-Path -LiteralPath $CompiledClasses).Path
 if(!(Test-Path -LiteralPath (Join-Path $classes 'NeoForgeFreshTest.class'))){throw 'No compiled test classes'}
}else{
 $classes=New-Item -ItemType Directory -Path (Join-Path $work 'classes')
 $classes=$classes.FullName
}
$files=@((Get-ChildItem -LiteralPath "$kernel/execution" -Filter '*.java').FullName)
$prior=$env:CLASSPATH; $java=Join-Path $JavaHome 'bin/java.exe'
Push-Location -LiteralPath $work
try {
 $env:CLASSPATH="$classes;$root/src/main/resources;$($mapped.FullName);"+(Get-Content -LiteralPath $deps -Raw).Trim()
 if(!$CompiledClasses){
  & (Join-Path $JavaHome 'bin/javac.exe') '-J-Xmx512m' '-J-XX:ActiveProcessorCount=2' --release 21 -proc:none -encoding UTF-8 -d $classes "$kernel/ServerLane.java" @files "$PSScriptRoot/PlatformOfflineLandingTest.java" "$PSScriptRoot/OfflineLandingLogin.java" "$PSScriptRoot/NeoForgeFreshTest.java" "$PSScriptRoot/CustomCoreReviewTest.java" "$PSScriptRoot/PlatformWireTest.java"
  if($LASTEXITCODE -ne 0){throw 'NeoForge native test compile failed'}
  & $java '-Xmx256m' '-XX:ActiveProcessorCount=2' io.github.kelemiao.oleland.kernel.execution.PlatformWireTest
  if($LASTEXITCODE -ne 0){throw 'Legacy/native platform wire regression failed'}
 }
 Write-Output "NeoForge work=$work classes=$classes"
 if(!$CompileOnly){
  & $java '-Xmx512m' '-XX:ActiveProcessorCount=2' NeoForgeFreshTest $java $template $bridge "$work/run-pool" |
   Tee-Object -FilePath "$work/probe.log"
  if($LASTEXITCODE -ne 0){throw 'Actual native NeoForge process test failed'}
 }
}finally{
 $env:CLASSPATH=$prior
 Pop-Location
}
