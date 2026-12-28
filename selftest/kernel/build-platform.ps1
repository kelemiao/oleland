# Compile against the API and libraries embedded in an explicitly reviewed official Paper launcher.
param([Parameter(Mandatory=$true)][string]$PaperJar,[Parameter(Mandatory=$true)][string]$ApprovedSha256,
      [string]$JavaHome='C:\Program Files\Java\jdk-21.0.10',[string[]]$CompileOnly=@())
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$launcher=(Resolve-Path -LiteralPath $PaperJar).Path
if((Get-FileHash -LiteralPath $launcher -Algorithm SHA256).Hash.ToLower() -ne $ApprovedSha256.ToLower()){
    throw 'Paper API source differs from the explicitly approved archive'
}
$version=(Select-String -LiteralPath (Join-Path $root 'stonecutter.properties.toml') -Pattern '^mod.version = "([^"]+)"$').Matches[0].Groups[1].Value
if($version -notmatch '^[0-9]+\.[0-9]+\.[0-9]+$'){throw 'Invalid Oleland version'}
$work=Join-Path $root ('build/kernel-tests/platform-build-'+[guid]::NewGuid().ToString('N'))
$deps=Join-Path $work 'api'
New-Item -ItemType Directory -Path $deps -Force | Out-Null
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip=[System.IO.Compression.ZipFile]::OpenRead($launcher)
try {
    $api=$zip.Entries|Where-Object {$_.FullName -match '^META-INF/libraries/io/papermc/paper/paper-api/1\.21\.11-R0\.1-SNAPSHOT/.*\.jar$'}
    if(@($api).Count -ne 1){throw 'Paper 1.21.11 API not found'}
    $i=0
    foreach($entry in ($zip.Entries|Where-Object {$_.FullName -match '^META-INF/libraries/.*\.jar$'})){
        $dest=Join-Path $deps ('library-'+(++$i)+'.jar')
        $source=$entry.Open()
        try{$target=[System.IO.File]::Open($dest,[System.IO.FileMode]::CreateNew);try{$source.CopyTo($target)}finally{$target.Dispose()}}finally{$source.Dispose()}
    }
} finally { $zip.Dispose() }
# Runtime bundles deliberately omit compile-only annotation libraries.
# Reuse exact existing Gradle-cache versions; additional paths may be supplied explicitly.
$annotationRoots=@("$HOME/.gradle/caches/modules-2/files-2.1/org.jspecify/jspecify/1.0.0",
                   "$HOME/.gradle/caches/modules-2/files-2.1/org.jetbrains/annotations/26.0.2")
$annotationJars=@(foreach($path in $annotationRoots){if(Test-Path -LiteralPath $path){
    Get-ChildItem -LiteralPath $path -Recurse -File -Filter '*.jar'|Select-Object -ExpandProperty FullName
}})
$cp=(@("$deps/*") + $annotationJars + @($CompileOnly|ForEach-Object{(Resolve-Path -LiteralPath $_).Path})) -join ';'
$kernel=Join-Path $root 'src/main/java/io/github/kelemiao/oleland/kernel/execution'
$javac=Join-Path $JavaHome 'bin/javac.exe'
$jar=Join-Path $JavaHome 'bin/jar.exe'
$out=Join-Path $root "build/libs/$version/platform"
New-Item -ItemType Directory -Path $out -Force | Out-Null
foreach($kind in 'platform','platformFixture'){
    $classes=Join-Path $work $kind
    New-Item -ItemType Directory -Path $classes | Out-Null
    $sources=@((Get-ChildItem -LiteralPath (Join-Path $root "bridge/src/$kind/java") -Recurse -Filter '*.java').FullName)
    if($kind -eq 'platform'){$sources+=@("$kernel/PlatformWire.java","$kernel/SignalTrace.java","$kernel/TickCommand.java","$kernel/ChunkSnapshot.java","$kernel/StaticTerrainPlan.java","$kernel/StaticTerrainDigest.java")}
    & $javac --release 21 -encoding UTF-8 -proc:none -cp $cp -d $classes @sources
    if($LASTEXITCODE -ne 0){throw "Platform compilation failed: $kind"}
    $yaml=(Get-Content -Raw -LiteralPath (Join-Path $root "bridge/src/$kind/resources/plugin.yml")).Replace('%VERSION%',$version)
    [System.IO.File]::WriteAllText((Join-Path $classes 'plugin.yml'),$yaml,[System.Text.UTF8Encoding]::new($false))
    $destination=if($kind -eq 'platform'){Join-Path $out "oleland-platform-bridge-$version+1.21.11.jar"}else{Join-Path $work "oleland-platform-fixture-$version+1.21.11.jar"}
    & $jar --create --file $destination -C $classes .
    if($LASTEXITCODE -ne 0){throw "Jar failed: $kind"}
    Write-Output $destination
}
