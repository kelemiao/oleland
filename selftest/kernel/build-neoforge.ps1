# Build server-only bridge using exactly the already audited official installed NeoForge.
param([Parameter(Mandatory=$true)][string]$Template,[string]$JavaHome='C:\Program Files\Java\jdk-21.0.10',[string]$OutputDirectory)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$template=(Resolve-Path -LiteralPath $Template).Path
$manifest=Join-Path $root 'src/main/resources/oleland-neoforge-21.11.48.tsv'
$libPaths=@()
foreach($row in (Get-Content -LiteralPath $manifest)){
 if(!$row -or $row.StartsWith('#')){continue}
 $cols=$row.Split([char]9)
 if($cols.Count -ne 3 -or $cols[0] -notmatch '^[a-f0-9]{64}$' -or $cols[2] -notlike 'libraries/*' -or $cols[2].Contains('..')){throw 'Invalid reviewed NeoForge manifest'}
 $path=[IO.Path]::GetFullPath((Join-Path $template $cols[2]))
 if(!$path.StartsWith($template+'\',[StringComparison]::OrdinalIgnoreCase) -or !(Test-Path -LiteralPath $path -PathType Leaf)){throw 'Missing audited library'}
 $f=Get-Item -LiteralPath $path
 if($f.Attributes -band [IO.FileAttributes]::ReparsePoint -or $f.Length -ne [long]$cols[1] -or (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLower() -ne $cols[0]){throw "NeoForge reviewed library mismatch: $path"}
 $libPaths+=$path
}
if($libPaths.Count -ne 75){throw 'Expected exact audited installed NeoForge dependency set'}
$officialArgs=Join-Path $template 'libraries/net/neoforged/neoforge/21.11.48/win_args.txt'
$lines=Get-Content -LiteralPath $officialArgs
$idx=[Array]::IndexOf($lines,'-classpath')
if($idx -lt 0 -or $idx+1 -ge $lines.Count){throw 'Official classpath missing'}
$cp=@()
foreach($path in $lines[$idx+1].Split(';')){
 $resolved=(Resolve-Path -LiteralPath (Join-Path $template $path)).Path
 if($libPaths -notcontains $resolved){throw 'Official classpath contains unknown library'}
 $cp+=$resolved
}
foreach($path in 'libraries/net/neoforged/neoforge/21.11.48/neoforge-21.11.48-universal.jar','libraries/net/neoforged/minecraft-server-patched/21.11.48/minecraft-server-patched-21.11.48.jar'){
 $resolved=(Resolve-Path -LiteralPath (Join-Path $template $path)).Path
 if($libPaths -notcontains $resolved){throw 'Audited NeoForge/MC runtime missing'}
 if($cp -notcontains $resolved){$cp+=$resolved}
}
$version=(Select-String -LiteralPath (Join-Path $root 'stonecutter.properties.toml') -Pattern '^mod.version = "([^"]+)"$').Matches[0].Groups[1].Value
$work=Join-Path $root ('build/kernel-tests/neoforge-build-'+[guid]::NewGuid().ToString('N'))
$classes=New-Item -ItemType Directory -Force -Path "$work/classes"
$common=Join-Path $root 'src/main/java/io/github/kelemiao/oleland/kernel/execution'
$names=@('PlatformWire','SignalTrace','TickCommand','ChunkSnapshot','StaticTerrainPlan','StaticTerrainDigest','PaperActivePlan','WorldContext','PlatformBackpack','PlatformGameplay','PlayerSnapshot','NeoForgeRelease')
$files=@($names|ForEach-Object{Join-Path $common ($_+'.java')})+@((Get-ChildItem -LiteralPath (Join-Path $root 'bridge/src/neoforge/java') -Recurse -Filter '*.java').FullName)
& (Join-Path $JavaHome 'bin/javac.exe') '-J-Xmx512m' '-J-XX:ActiveProcessorCount=2' --release 21 -proc:none -encoding UTF-8 -cp ($cp -join ';') -d $classes.FullName @files
if($LASTEXITCODE -ne 0){throw 'Native NeoForge bridge compilation failed'}
New-Item -ItemType Directory -Path "$($classes.FullName)/META-INF"|Out-Null
$toml=(Get-Content -LiteralPath (Join-Path $root 'bridge/src/neoforge/resources/META-INF/neoforge.mods.toml') -Raw).Replace('%VERSION%',$version)
[IO.File]::WriteAllText("$($classes.FullName)/META-INF/neoforge.mods.toml",$toml,[Text.UTF8Encoding]::new($false))
$out=if($OutputDirectory){[IO.Path]::GetFullPath($OutputDirectory)}else{Join-Path $root "build/libs/$version/neoforge"}
New-Item -ItemType Directory -Path $out -Force|Out-Null
$target=Join-Path $out "oleland-neoforge-bridge-$version+1.21.11.jar"
& (Join-Path $JavaHome 'bin/jar.exe') --create --file $target -C $classes.FullName .
if($LASTEXITCODE -ne 0){throw 'Bridge archive failed'}
Write-Output $target
