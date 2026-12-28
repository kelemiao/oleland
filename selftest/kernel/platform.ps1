param([ValidateSet('inspect','run')][string]$Action='inspect',
      [Parameter(Mandatory=$true)][ValidateSet('PAPER','FOLIA')][string]$Kind,
      [Parameter(Mandatory=$true)][string]$Template,[Parameter(Mandatory=$true)][string]$Bridge,
      [string]$ApprovedSha256,[string]$JavaHome='C:\Program Files\Java\jdk-21.0.10')
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$work=Join-Path $root ('build/kernel-tests/platform-probe-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work | Out-Null
$classes=Join-Path $work 'classes'
New-Item -ItemType Directory -Path $classes | Out-Null
$kernel=Join-Path $root 'src/main/java/io/github/kelemiao/oleland/kernel'
$sources=@((Get-ChildItem -LiteralPath "$kernel/execution" -Filter '*.java').FullName)
$sources+=@("$kernel/ServerLane.java","$PSScriptRoot/PlatformProcessTest.java")
& (Join-Path $JavaHome 'bin/javac.exe') --release 21 -encoding UTF-8 -d $classes @sources
if($LASTEXITCODE -ne 0){throw 'Platform test compilation failed'}
$argsList=@($Action,$Kind,(Resolve-Path -LiteralPath $Template).Path,(Resolve-Path -LiteralPath $Bridge).Path)
if($Action -eq 'run'){
    if($ApprovedSha256 -notmatch '^[0-9a-fA-F]{64}$'){throw 'Approved installation digest required'}
    $argsList+=@($ApprovedSha256,$work)
}
& (Join-Path $JavaHome 'bin/java.exe') -cp $classes PlatformProcessTest @argsList
exit $LASTEXITCODE
