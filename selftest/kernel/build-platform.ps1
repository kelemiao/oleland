# Compile against the API and libraries embedded in an explicitly reviewed official Paper launcher.
param([Parameter(Mandatory=$true)][string]$PaperJar,[Parameter(Mandatory=$true)][string]$ApprovedSha256,
      [string]$JavaHome='C:\Program Files\Java\jdk-21.0.10',[string[]]$CompileOnly=@(),[string]$PaperRuntimeJar,[string]$PaperMojangBundle,[string]$OutputDirectory)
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
    if($PaperRuntimeJar){
        $PaperRuntimeJar=(Resolve-Path -LiteralPath $PaperRuntimeJar).Path
        $entry=$zip.GetEntry('META-INF/versions.list')
        if(!$entry){throw 'Missing official Paper runtime manifest'}
        $reader=[IO.StreamReader]::new($entry.Open())
        try{$nativeLines=$reader.ReadToEnd().Trim() -split "`r?`n"}finally{$reader.Dispose()}
        $native=@($nativeLines | Where-Object {$_ -match '^[0-9a-f]{64}	1\.21\.11	1\.21\.11/paper-1\.21\.11\.jar$'})
        if($native.Count -ne 1 -or (Get-FileHash -LiteralPath $PaperRuntimeJar -Algorithm SHA256).Hash.ToLower() -ne ($native[0] -split "`t")[0]){
            throw 'Native Paper runtime differs from reviewed launcher manifest'
        }
        $download=$zip.GetEntry('META-INF/download-context')
        if(!$download){throw 'Missing launcher Mojang bundle manifest'}
        $reader=[IO.StreamReader]::new($download.Open())
        try{$mojang=$reader.ReadToEnd().Trim() -split "`t"}finally{$reader.Dispose()}
        if(!$PaperMojangBundle){$PaperMojangBundle=Join-Path (Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $PaperRuntimeJar))) 'cache/mojang_1.21.11.jar'}
        $PaperMojangBundle=(Resolve-Path -LiteralPath $PaperMojangBundle).Path
        if($mojang.Count -ne 3 -or $mojang[0] -notmatch '^[0-9a-f]{64}$' -or (Get-FileHash -LiteralPath $PaperMojangBundle -Algorithm SHA256).Hash.ToLower() -ne $mojang[0]){
            throw 'Native Mojang library bundle does not match reviewed launcher'
        }
        $bundle=[IO.Compression.ZipFile]::OpenRead($PaperMojangBundle)
        try{
            $manifest=$bundle.GetEntry('META-INF/libraries.list');$reader=[IO.StreamReader]::new($manifest.Open())
            try{$libraryManifest=$reader.ReadToEnd() -split "`r?`n"}finally{$reader.Dispose()}
            $n=0
            foreach($pattern in 'com/mojang/datafixerupper/','it/unimi/dsi/fastutil/','com/mojang/brigadier/'){
                $matches=@($libraryManifest | Where-Object {($_ -split "`t").Count -eq 3 -and ($_ -split "`t")[2].StartsWith($pattern)})
                if($matches.Count -ne 1){throw "Missing exact Mojang dependency $pattern"}
                $fields=$matches[0] -split "`t";$library=$bundle.GetEntry('META-INF/libraries/'+$fields[2])
                if(!$library){throw "Native dependency missing $pattern"}
                $dest=Join-Path $deps ('native-'+(++$n)+'.jar')
                [IO.Compression.ZipFileExtensions]::ExtractToFile($library,$dest,$false)
                if((Get-FileHash -LiteralPath $dest -Algorithm SHA256).Hash.ToLower() -ne $fields[0]){throw "Native dependency hash changed"}
            }
        }finally{$bundle.Dispose()}
    }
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
if($PaperRuntimeJar){$cp+=";$PaperRuntimeJar"}
$kernel=Join-Path $root 'src/main/java/io/github/kelemiao/oleland/kernel/execution'
$javac=Join-Path $JavaHome 'bin/javac.exe'
$jar=Join-Path $JavaHome 'bin/jar.exe'
$out=if($OutputDirectory){[IO.Path]::GetFullPath($OutputDirectory)}else{Join-Path $root "build/libs/$version/platform"}
New-Item -ItemType Directory -Path $out -Force | Out-Null
foreach($kind in 'platform','platformFixture'){
    $classes=Join-Path $work $kind
    New-Item -ItemType Directory -Path $classes | Out-Null
    $sources=@((Get-ChildItem -LiteralPath (Join-Path $root "bridge/src/$kind/java") -Recurse -Filter '*.java').FullName)
    if($kind -eq 'platform'){
        $sources+=@("$kernel/PlatformWire.java","$kernel/PurpurRelease.java","$kernel/PlatformBackpack.java","$kernel/PlatformGameplay.java","$kernel/PlayerSnapshot.java","$kernel/SignalTrace.java","$kernel/TickCommand.java","$kernel/ChunkSnapshot.java","$kernel/StaticTerrainPlan.java","$kernel/StaticTerrainDigest.java","$kernel/PaperActivePlan.java","$kernel/WorldContext.java")
        if($PaperRuntimeJar){$sources+=@((Join-Path $kernel '../nativeplay/NativePaperPhase.java'),(Join-Path $kernel '../nativeplay/NativePlayerData.java'),(Join-Path $kernel '../nativeplay/NativePlatformGameplay.java'))}
        else{$sources=@($sources|Where-Object {$_ -notlike '*PaperActiveNativeBridge.java' -and $_ -notlike '*NativeGameplayAdmission.java'})}
    }
    & $javac --release 21 -encoding UTF-8 -proc:none -cp $cp -d $classes @sources
    if($LASTEXITCODE -ne 0){throw "Platform compilation failed: $kind"}
    $yaml=(Get-Content -Raw -LiteralPath (Join-Path $root "bridge/src/$kind/resources/plugin.yml")).Replace('%VERSION%',$version)
    [System.IO.File]::WriteAllText((Join-Path $classes 'plugin.yml'),$yaml,[System.Text.UTF8Encoding]::new($false))
    $destination=if($kind -eq 'platform'){Join-Path $out "oleland-platform-bridge-$version+1.21.11.jar"}else{Join-Path $work "oleland-platform-fixture-$version+1.21.11.jar"}
    if($kind -eq 'platform' -and $PaperRuntimeJar){
        $manifest=Join-Path $work 'native-manifest.mf'
        [IO.File]::WriteAllText($manifest,"Manifest-Version: 1.0`r`npaperweight-mappings-namespace: mojang`r`n`r`n",[Text.UTF8Encoding]::new($false))
        & $jar --create --file $destination --manifest $manifest -C $classes .
    }else{& $jar --create --file $destination -C $classes .}
    if($LASTEXITCODE -ne 0){throw "Jar failed: $kind"}
    Write-Output $destination
}
