<#
.SYNOPSIS
Runs an Oleland self-test scenario.

.DESCRIPTION
Starts a local vanilla test server that listens on 127.0.0.1 only, then launches the development
client with the self-test harness compiled in. The harness drives the test from inside the client,
writes the outcome to build/selftest/result.txt and closes the game. Finally the server is stopped.

The game window opens on the desktop. Nothing is typed or clicked: every check is made on the
client's internal state.

Processes are never touched unless this script started them. The game process and the Gradle
process of a run are recognised by a random id that this script puts on their command lines, the
test server is a direct child of this script.

.PARAMETER Scenario
The scenario to run: "smoke" joins the test server and checks that the connection works in both
directions; "sandbox" opens and closes the sandbox a number of times and checks the sandbox and the
real world each time; "soak" keeps the sandbox open for some minutes while the test server goes on,
then tries a transfer and a kick from inside sandboxes; "heavy" fills the world with thousands of
entities before entering the sandbox and checks entry, exit and frame pauses; "tntdupe" builds a TNT
duper on the test server and checks that it goes on duplicating in two sandboxes, that breaking it in
one leaves the real machine alone, and that the real server is clean afterwards; "pistonclock" runs
three piston clocks over the player's head that never stand still and checks that their blocks are
not lost as the sandbox takes charge in the middle of a stroke, and that they go on in the sandbox.

.PARAMETER Iterations
How often the sandbox is opened and closed. Default 20 for "sandbox" and 1 for "pistonclock".

.PARAMETER SoakSeconds
"soak": how long the sandbox stays open while the test server goes on talking, changing blocks and
reloading its data. 600 by default.

.PARAMETER TimeoutSeconds
How long to wait for the client after launching it. The harness in the client gives up by itself
two minutes earlier, so that the game can still close on its own.

.PARAMETER StartupTimeoutSeconds
How long Gradle may take to start the game. If no game process has appeared by then, the run is a
failure and what Gradle printed so far is shown.

.PARAMETER StaySeconds
"smoke": how long the client stays in the world before it finishes.

.PARAMETER ViewDistance
How far, in chunks, the test server lets the player see. 6 by default. A larger one shows what the
snapshot of all loaded chunks costs on a server that shows more; the test player is then shown that
far too, since the test client's own render distance is 16.

.PARAMETER ServerOnly
Start the test server, check that it accepts console commands, and stop it again. The client is
not launched.

.PARAMETER ServerJar
Path of the vanilla Minecraft server jar. Defaults to the one Loom cached for the active version.

.PARAMETER JavaExe
Path of the Java runtime used for the test server. Defaults to a suitable installation found on
this machine.

.EXAMPLE
powershell -NoProfile -ExecutionPolicy Bypass -File selftest\run-selftest.ps1

.EXAMPLE
powershell -NoProfile -ExecutionPolicy Bypass -File selftest\run-selftest.ps1 -ServerOnly

.EXAMPLE
powershell -NoProfile -ExecutionPolicy Bypass -File selftest\run-selftest.ps1 -Scenario soak
#>
[CmdletBinding()]
param(
    [ValidateSet('smoke', 'sandbox', 'soak', 'sync', 'disconnect', 'camera', 'carpet', 'carpetplus', 'heavy', 'singleplayer', 'export', 'litematica', 'dimension', 'tntdupe', 'redstoneclock', 'pistonclock', 'ui', 'uiassets', 'nativearchive', 'independententry', 'via26', 'integratedarchive', 'routeprotection', 'platformterrainui', 'paperactiveui', 'phaseprobe', 'phaseprobe-denied', 'phaseprobe-disabled', 'customcoreui')]
    [string]$Scenario = 'smoke',

    [ValidateRange(60, 7200)]
    [int]$TimeoutSeconds = 900,

    [ValidateRange(30, 1800)]
    [int]$StartupTimeoutSeconds = 300,

    [ValidateRange(0, 3600)]
    [int]$StaySeconds = 10,

    [ValidateRange(1, 1000)]
    [int]$Iterations = 20,

    [ValidateRange(30, 7200)]
    [int]$SoakSeconds = 600,

    [ValidateRange(2, 32)]
    [int]$ViewDistance = 6,

    [switch]$ServerOnly,

    # A fresh loopback fixture, with an existing accepted test EULA.
    [switch]$FreshServer,

    [string]$ObservationTemplate = '',
    [string]$ObservationBridge = '',
    [string]$ObservationFixture = '',
    [string]$ServerJar = '',

    [string]$JavaExe = '',
    [ValidatePattern('^[0-9a-f]{32}$')][string]$MatrixCaseId
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
if ($Scenario -eq 'pistonclock' -and !$PSBoundParameters.ContainsKey('Iterations')) { $Iterations = 1 }

# The scenarios that exist so far. Later milestones extend this table.
$implementedScenarios = @('smoke', 'sandbox', 'soak', 'sync', 'disconnect', 'camera', 'carpet', 'carpetplus', 'heavy', 'export', 'singleplayer', 'litematica', 'dimension', 'tntdupe', 'redstoneclock', 'pistonclock', 'ui', 'uiassets', 'nativearchive', 'independententry', 'via26', 'integratedarchive', 'routeprotection', 'platformterrainui', 'paperactiveui', 'phaseprobe', 'phaseprobe-denied', 'phaseprobe-disabled', 'customcoreui')
if ($implementedScenarios -notcontains $Scenario) {
    throw "Scenario '$Scenario' does not exist yet. Available: $($implementedScenarios -join ', ')."
}

$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$workDir = Join-Path $root 'run-selftest'
$serverDir = Join-Path $workDir 'server'
if ($FreshServer -or $Scenario -in @('nativearchive','independententry','via26','dimension','phaseprobe','phaseprobe-denied','phaseprobe-disabled')) {
    $accepted = Join-Path $serverDir 'eula.txt'
    if($Scenario -like 'phaseprobe*'){
        if(!$ObservationTemplate){throw 'Explicit authorized Fabric loopback fixture template required'}
        $accepted=Join-Path (Resolve-Path -LiteralPath $ObservationTemplate).Path 'eula.txt'
    }
    if (!(Test-Path -LiteralPath $accepted) -or
            !(Select-String -LiteralPath $accepted -Pattern '^eula=true$' -Quiet)) {
        throw 'Manually accepted isolated test EULA required at run-selftest/server/eula.txt'
    }
    $serverDir = Join-Path $root ('build/selftest-sessions/'+$Scenario+'-'+[guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path (Join-Path $serverDir 'world/datapacks') -Force | Out-Null
    Copy-Item -LiteralPath $accepted -Destination (Join-Path $serverDir 'eula.txt')
}
# Ordinary opt-in multiplayer test. Only copy the trusted runtime, never an existing world.
if($Scenario -like 'phaseprobe*'){
    if(!$ObservationTemplate -or !$ObservationBridge -or !$ObservationFixture -or $ServerJar){throw 'Explicit reviewed loopback Fabric template, bridge and test fixture required'}
    $source=(Resolve-Path -LiteralPath $ObservationTemplate).Path
    foreach($name in 'server.jar','.fabric','versions','libraries'){Copy-Item -LiteralPath (Join-Path $source $name) -Destination $serverDir -Recurse}
    $mods=Join-Path $serverDir 'mods';New-Item $mods -ItemType Directory | Out-Null
    $api=@(Get-ChildItem -LiteralPath (Join-Path $source 'mods') -File -Filter 'fabric-api-*.jar');if($api.Count -ne 1){throw 'Single reviewed Fabric API required'}
    Copy-Item -LiteralPath $api[0].FullName -Destination $mods
    Copy-Item -LiteralPath $ObservationBridge -Destination (Join-Path $mods 'oleland-fabric-bridge.jar')
    Copy-Item -LiteralPath $ObservationFixture -Destination (Join-Path $mods 'oleland-bridge-fixture.jar')
    if($Scenario -ne 'phaseprobe-disabled'){
        # Synthetic offline game name only. In the denied case a different profile was permitted.
        $allowed=if($Scenario -eq 'phaseprobe'){'51c7d055-2916-39b4-8d49-6249e6216edf'}else{'00000000-0000-0000-0000-000000000001'}
        Set-Content -LiteralPath (Join-Path $serverDir 'oleland-phase-observe.uuid') -Value $allowed -Encoding Ascii
    }
    New-Item -ItemType File -Path (Join-Path $serverDir 'oleland-phase-observe.fixture') | Out-Null
    $ServerJar=Join-Path $serverDir 'server.jar'
} elseif($ObservationTemplate -or $ObservationBridge -or $ObservationFixture){throw 'Observation inputs require phaseprobe scenario'}
$clientDir = Join-Path $workDir 'client'
$logDir = Join-Path $workDir 'logs'
$artifactDir = Join-Path (Join-Path $root 'build') 'selftest'
$playerName = 'OlelandSelfTest'
# Where the test player is put at the start of every run: on the flat ground, the middle of the block, looking south.
$testSpot = '-5.5 -60 -9.5 0 0'
$javaMajorByMinecraft = @{ '1.21.11' = '21'; '26.2' = '25'; '26.3' = '25' }

# The self-test sources are written for the active Stonecutter version; the client runs that node.
$activeLine = Select-String -LiteralPath (Join-Path $root 'stonecutter.gradle.kts') -Pattern 'stonecutter active "([^"]+)"'
if (-not $activeLine) {
    throw 'Cannot find the active Minecraft version in stonecutter.gradle.kts.'
}
$minecraftVersion = $activeLine.Matches[0].Groups[1].Value
if (-not $javaMajorByMinecraft.ContainsKey($minecraftVersion)) {
    throw "No Java version is known for Minecraft $minecraftVersion."
}

function Write-Log {
    param([string]$Message, [string]$Color = 'Gray')
    Write-Host ("[{0:HH:mm:ss}] {1}" -f (Get-Date), $Message) -ForegroundColor $Color
}

function Find-ServerJava {
    param([string]$Explicit, [string]$Major)

    $candidates = @()
    if ($Explicit) { $candidates += $Explicit }
    if ($env:JAVA_HOME) { $candidates += (Join-Path $env:JAVA_HOME 'bin\java.exe') }
    foreach ($vendorRoot in @("$env:ProgramFiles\Java", "$env:ProgramFiles\Eclipse Adoptium", "$env:ProgramFiles\Microsoft", "$env:ProgramFiles\Temurin")) {
        if (Test-Path -LiteralPath $vendorRoot) {
            $candidates += Get-ChildItem -Path $vendorRoot -Directory -Filter "jdk-$Major*" |
                ForEach-Object { Join-Path $_.FullName 'bin\java.exe' }
        }
    }

    $versionPattern = '^JAVA_VERSION="{0}\.' -f $Major
    foreach ($candidate in $candidates) {
        if (-not (Test-Path -LiteralPath $candidate -PathType Leaf)) { continue }
        $releaseFile = Join-Path (Split-Path (Split-Path $candidate -Parent) -Parent) 'release'
        if ((Test-Path -LiteralPath $releaseFile) -and (Select-String -LiteralPath $releaseFile -Pattern $versionPattern -Quiet)) {
            return $candidate
        }
    }
    throw "No Java $Major runtime was found. Pass -JavaExe <path to java.exe>."
}

function Get-FreeTcpPort {
    $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
    try {
        $listener.Start()
        return ([System.Net.IPEndPoint]$listener.LocalEndpoint).Port
    }
    finally {
        $listener.Stop()
    }
}

function Get-RunProcessIds {
    param([string]$RunId, [ValidateSet('Game', 'Gradle', 'All')][string]$Kind = 'All')

    # Only processes of this run carry its id on the command line: the game JVM as a system property
    # (-Doleland.selftest.runId=...), and the Gradle client and the command shell started for the run as
    # a project property (-Poleland.selftestRunId=...). The Gradle daemon shared with other builds does
    # not, so it is never matched.
    $gamePattern = '-Doleland\.selftest\.runId={0}(\s|$)' -f $RunId
    $gradlePattern = '-Poleland\.selftestRunId={0}(\s|$)' -f $RunId
    $matched = Get-CimInstance Win32_Process -Filter "Name = 'java.exe' OR Name = 'javaw.exe' OR Name = 'cmd.exe'" |
        Where-Object {
            if (-not $_.CommandLine) { return $false }
            $isGame = $_.CommandLine -match $gamePattern
            $isGradle = $_.CommandLine -match $gradlePattern
            ($Kind -eq 'All' -and ($isGame -or $isGradle)) -or ($Kind -eq 'Game' -and $isGame) -or ($Kind -eq 'Gradle' -and $isGradle)
        }
    return @($matched | ForEach-Object { $_.ProcessId })
}

function Stop-RunProcesses {
    param([string]$RunId, [string]$Kind = 'All')

    foreach ($runProcessId in @(Get-RunProcessIds $RunId $Kind)) {
        Write-Warning "Terminating the $Kind process of this run with PID $runProcessId."
        Stop-Process -Id $runProcessId -Force -ErrorAction SilentlyContinue
    }
}

function Remove-JobQuietly {
    param($Job)
    if ($null -eq $Job) { return }
    Stop-Job $Job -ErrorAction SilentlyContinue
    Remove-Job $Job -Force -ErrorAction SilentlyContinue
}

function Show-LogTail {
    param([string[]]$Paths, [int]$Count = 40)

    # Saves a trip to the log files when the client did not get as far as writing a result.
    foreach ($path in $Paths) {
        if ((Test-Path -LiteralPath $path -PathType Leaf) -and ((Get-Item -LiteralPath $path).Length -gt 0)) {
            Write-Log "Last lines of ${path}:"
            Get-Content -LiteralPath $path -Encoding UTF8 -Tail $Count | ForEach-Object { Write-Host "  $_" }
        }
    }
}

# Reads lines on a background runspace and queues them, so that the child process never blocks on a
# full pipe and the script sees its output as soon as it is written.
function Start-StreamReader {
    param([System.IO.StreamReader]$Reader, [System.Collections.Concurrent.ConcurrentQueue[string]]$Queue)

    $readerPs = [System.Management.Automation.PowerShell]::Create()
    [void]$readerPs.AddScript({
        param($streamReader, $queue)
        try {
            while ($null -ne ($line = $streamReader.ReadLine())) { $queue.Enqueue($line) }
        }
        catch {
            # Reading fails once the process is gone; there is nothing left to read after that.
        }
    }).AddArgument($Reader).AddArgument($Queue)
    [void]$readerPs.BeginInvoke()
    return $readerPs
}

function Read-NewStatusLines {
    param([string]$Path, [ref]$SeenCount)
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return @() }
    $lines = @(Get-Content -LiteralPath $Path -Encoding UTF8)
    if ($lines.Count -lt $SeenCount.Value) { $SeenCount.Value = 0 }
    $new = @()
    while ($SeenCount.Value -lt $lines.Count) {
        $new += $lines[$SeenCount.Value]
        $SeenCount.Value++
    }
    return $new
}

function Get-NewCrashReports {
    param([datetime]$Since)
    $crashDir = Join-Path $clientDir 'crash-reports'
    if (-not (Test-Path -LiteralPath $crashDir)) { return @() }
    return @(Get-ChildItem -Path $crashDir -File | Where-Object { $_.LastWriteTime -gt $Since })
}

# The lines of the client's log of this run that came from Oleland at ERROR level, or from anything at
# FATAL level. Each client start writes a new latest.log, so the file holds this run only. Left out are
# the lines the self-test says it provoked on purpose, each a line "EXPECTED ERROR <text>" of the result
# file: that such a line is in the log is what the self-test checked there.
function Get-ClientLogErrors {
    param([string[]]$Paths, [string[]]$Expected = @())
    $errors = @()
    foreach ($path in $Paths) {
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { continue }
        $errors += @(Get-Content -LiteralPath $path -Encoding UTF8 |
            Where-Object { $_ -match '/FATAL\]' -or $_ -match '/ERROR\] \((Oleland|OlelandSelfTest)[)/]' -or
                $_ -match '/ERROR\].*(Failed to handle packet|Couldn.t place player in world)' })
    }
    foreach ($text in $Expected) {
        $errors = @($errors | Where-Object { -not $_.Contains($text) })
    }
    return $errors
}

# What the self-test says it provoked on purpose and is to find in the client's log, see Get-ClientLogErrors.
function Get-ExpectedErrors {
    param([string[]]$ResultLines)
    return @($ResultLines | Where-Object { $_.StartsWith('EXPECTED ERROR ') } | ForEach-Object { $_.Substring('EXPECTED ERROR '.Length) })
}

# A vanilla dedicated server, driven through its standard input. Its console output is read as it is
# written: the server's own logs/latest.log only reaches the disk in batches, about a minute late.
class TestServer {
    [string]$Directory
    [int]$Port
    [int]$ViewDistance
    [string]$LogPath
    [System.Diagnostics.Process]$Process
    hidden [System.IO.Stream]$consoleInput
    hidden [System.Collections.Concurrent.ConcurrentQueue[string]]$output = [System.Collections.Concurrent.ConcurrentQueue[string]]::new()
    hidden [System.Management.Automation.PowerShell[]]$readers = @()

    TestServer([string]$directory, [int]$port, [int]$viewDistance) {
        $this.Directory = $directory
        $this.Port = $port
        $this.ViewDistance = $viewDistance
        $this.LogPath = Join-Path $directory 'logs\latest.log'
    }

    [void] Start([string]$javaExe, [string]$serverJar) {
        New-Item -ItemType Directory -Force -Path $this.Directory | Out-Null
        $accepted = Join-Path $this.Directory 'eula.txt'
        if (!(Test-Path -LiteralPath $accepted) -or
                !(Select-String -Quiet -LiteralPath $accepted -Pattern '^eula=true$')) {
            throw 'Existing accepted test EULA required; this script never accepts terms.'
        }
        # Written for every run: the port changes from run to run.
        Set-Content -LiteralPath (Join-Path $this.Directory 'server.properties') -Encoding Ascii -Value @(
            '# Generated by selftest/run-selftest.ps1.',
            'enable-rcon=false',
            'enable-query=false',
            'server-ip=127.0.0.1',
            "server-port=$($this.Port)",
            'online-mode=false',
            'level-name=world',
            'level-type=minecraft\:flat',
            'generate-structures=false',
            'gamemode=survival',
            'difficulty=peaceful',
            'spawn-animals=false',
            'spawn-monsters=false',
            'spawn-npcs=false',
            'spawn-protection=0',
            "view-distance=$($this.ViewDistance)",
            "simulation-distance=$([Math]::Min(6, $this.ViewDistance))",
            'max-players=5',
            # The "soak" scenario ends with a transfer, which the server must accept.
            'accepts-transfers=true',
            'motd=Oleland self-test server'
        )

        $startInfo = New-Object System.Diagnostics.ProcessStartInfo
        $startInfo.FileName = $javaExe
        $startInfo.Arguments = '-Xms512M -Xmx1G -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -jar "{0}" --nogui' -f $serverJar
        $startInfo.WorkingDirectory = $this.Directory
        $startInfo.UseShellExecute = $false
        $startInfo.RedirectStandardInput = $true
        $startInfo.RedirectStandardOutput = $true
        $startInfo.RedirectStandardError = $true
        $startInfo.StandardOutputEncoding = [System.Text.Encoding]::UTF8
        $startInfo.StandardErrorEncoding = [System.Text.Encoding]::UTF8
        $this.Process = [System.Diagnostics.Process]::Start($startInfo)
        # On Windows PowerShell, Process.Start writes a UTF-8 BOM to the redirected standard input
        # before anything is sent (.NET Framework's StreamWriter flushes its preamble). The server's
        # console reads the first line as U+FEFF + command and rejects it, so finish that BOM-only
        # line with an empty line before the first real command. A plain newline is ignored when
        # the runtime writes no BOM.
        $this.consoleInput = $this.Process.StandardInput.BaseStream
        [byte[]]$emptyLine = [System.Text.Encoding]::UTF8.GetBytes("`r`n")
        $this.consoleInput.Write($emptyLine, 0, $emptyLine.Length)
        $this.consoleInput.Flush()
        $this.readers = @(
            (Start-StreamReader $this.Process.StandardOutput $this.output),
            (Start-StreamReader $this.Process.StandardError $this.output)
        )
    }

    [string[]] ReadNewOutputLines() {
        $new = @()
        $line = ''
        while ($this.output.TryDequeue([ref]$line)) {
            $new += $line
            Write-Host "  $line"
        }
        return $new
    }

    # Returns the lines read until one of them matches, and fails if that takes too long.
    [string[]] WaitForOutput([string]$Pattern, [int]$WaitSeconds) {
        $deadline = (Get-Date).AddSeconds($WaitSeconds)
        $collected = @()
        while ((Get-Date) -lt $deadline) {
            $collected += $this.ReadNewOutputLines()
            if (@($collected | Where-Object { $_ -match $Pattern }).Count -gt 0) { return $collected }
            if ($this.Process.HasExited) {
                throw "The test server exited early with code $($this.Process.ExitCode). Its log is $($this.LogPath)."
            }
            Start-Sleep -Milliseconds 250
        }
        throw "The test server did not report '/$Pattern/' within $WaitSeconds s. Its log is $($this.LogPath)."
    }

    [void] Send([string]$Command) {
        [byte[]]$bytes = [System.Text.Encoding]::UTF8.GetBytes($Command + "`r`n")
        $this.consoleInput.Write($bytes, 0, $bytes.Length)
        $this.consoleInput.Flush()
    }

    [void] Stop() {
        if ($null -eq $this.Process) { return }
        if (-not $this.Process.HasExited) {
            $this.Send('stop')
            if (-not $this.Process.WaitForExit(60000)) {
                Write-Warning 'The test server did not stop within 60 s; terminating it.'
                $this.Process.Kill()
                [void]$this.Process.WaitForExit(10000)
            }
        }
        foreach ($reader in $this.readers) { $reader.Stop() }
    }
}

function Start-TestServer {
    param([string]$ServerJarPath, [string]$JavaPath)
    $server = [TestServer]::new($serverDir, (Get-FreeTcpPort), $ViewDistance)
    Write-Log "Starting the test server on 127.0.0.1:$($server.Port) with $JavaPath"
    try {
        $server.Start($JavaPath, $ServerJarPath)
        [void]$server.WaitForOutput('Done \([0-9.,]+s\)!', 300)

        # The answer proves that console commands are carried out and that their output arrives here.
        $server.Send('list')
        [void]$server.WaitForOutput('players online', 30)

        # The world is used again between runs, and what wanders in it stays: a wandering trader and their
        # llamas have pushed the test player aside by a few hundredths of a block in the middle of a run.
        # Nothing is to spawn from now on. What is already there the client has removed once it is in
        # the world, see JoinWorld: without a player the server has only its spawn chunks running.
        foreach ($rule in @('spawn_mobs', 'spawn_monsters', 'spawn_wandering_traders')) {
            $server.Send("gamerule $rule false")
            [void]$server.WaitForOutput("$rule is now set to", 30)
        }

        # The sandbox scenario makes the test world's border small in one iteration. The world is
        # kept between runs, so an interrupted run can leave that border behind and a later sync
        # teleport far from spawn then kills the player. Put the vanilla border back before any
        # scenario starts; the trailing query orders the reset before setup continues.
        $server.Send('worldborder center 0 0')
        $server.Send('worldborder set 59999968')
        $server.Send('worldborder get')
        [void]$server.WaitForOutput('is currently', 30)
    }
    catch {
        # Never leave a server running behind a failed start.
        $server.Stop()
        throw
    }
    Write-Log 'The test server is ready and answers console commands.'
    return $server
}

# Asks the test server where it has the test player, through the console. The answer is why console
# commands are trusted here at all: the output of a command comes back on the console. The server prints
# doubles with a suffix, as in "[-5.5d, -60.0d, -9.5d]".
function Get-ServerPlayerPosition {
    param($Server)
    $Server.Send("data get entity $playerName Pos")
    $lines = $Server.WaitForOutput('has the following entity data: \[', 30)
    $position = $null
    foreach ($line in $lines) {
        if ($line -match 'has the following entity data: \[(-?[0-9.]+)[df]?, (-?[0-9.]+)[df]?, (-?[0-9.]+)[df]?\]') {
            $position = @{ X = [double]$Matches[1]; Y = [double]$Matches[2]; Z = [double]$Matches[3] }
        }
    }
    if ($null -eq $position) {
        throw "The server's answer did not contain the player's position: $($lines -join ' | ')"
    }
    return @{ Position = $position; Lines = $lines }
}

function Start-GradleClient {
    param([string]$RunId, [string[]]$Arguments, [string]$LogPath)

    return Start-Job -Name 'oleland-selftest-client' -ArgumentList $root, $LogPath, $Arguments -ScriptBlock {
        param($ProjectDir, $OutputLog, $GradleArguments)
        # Gradle's output is kept as UTF-8 on both sides so that the log stays readable; it carries
        # compiler messages, which are not in English on every machine.
        $env:GRADLE_OPTS = (($env:GRADLE_OPTS + ' -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8').Trim())
        $utf8 = [System.Text.Encoding]::UTF8

        $startInfo = New-Object System.Diagnostics.ProcessStartInfo
        $startInfo.FileName = $env:ComSpec
        $startInfo.Arguments = '/d /c ""{0}" {1}"' -f (Join-Path $ProjectDir 'gradlew.bat'), ($GradleArguments -join ' ')
        $startInfo.WorkingDirectory = $ProjectDir
        $startInfo.UseShellExecute = $false
        # All three standard streams are redirected. With an inherited console handle on standard
        # input, Gradle's check whether it is attached to a terminal can hang before it starts building.
        $startInfo.RedirectStandardInput = $true
        $startInfo.RedirectStandardOutput = $true
        $startInfo.RedirectStandardError = $true
        $startInfo.StandardOutputEncoding = $utf8
        $startInfo.StandardErrorEncoding = $utf8

        $gradle = [System.Diagnostics.Process]::Start($startInfo)
        $gradle.StandardInput.Close()
        # Standard error is drained in the background so that Gradle cannot block on a full pipe.
        $errorOutput = $gradle.StandardError.ReadToEndAsync()
        # Output reaches the log as it is written, so that the run can be followed while it lasts.
        $writer = New-Object System.IO.StreamWriter($OutputLog, $false, $utf8)
        try {
            $writer.AutoFlush = $true
            while ($null -ne ($line = $gradle.StandardOutput.ReadLine())) { $writer.WriteLine($line) }
            $writer.Write($errorOutput.Result)
        }
        finally {
            $writer.Dispose()
        }
        $gradle.WaitForExit()
        "GRADLE_EXIT_CODE=$($gradle.ExitCode)"
    }
}

# The data pack of the "soak" scenario: two tags of its own on the test server. They are what tells the
# real server's tags from the sandbox's, which are vanilla's. The server has to be started with it.
function Install-SoakDataPack {
    $pack = Join-Path $serverDir 'world\datapacks\oleland-self-test'
    $own = Join-Path $pack 'data\oleland\tags\block'
    $game = Join-Path $pack 'data\minecraft\tags\block'
    $items = Join-Path $pack 'data\minecraft\tags\item'
    New-Item -ItemType Directory -Force -Path $own, $game, $items | Out-Null
    # Each file on one line: PowerShell does not continue a line after a backslash.
    # Since 1.21.11 a pack that says it is newer than format 81 gives a range instead of a single number.
    Set-Content -LiteralPath (Join-Path $pack 'pack.mcmeta') -Encoding Ascii -Value '{"pack": {"description": "Tags for the Oleland self-test", "min_format": 94, "max_format": 94}}'
    Set-Content -LiteralPath (Join-Path $own 'soak_test.json') -Encoding Ascii -Value '{"values": ["minecraft:diamond_block", "minecraft:emerald_block"]}'
    # Adds to a tag of the game itself, which vanilla's data packs do not have either.
    Set-Content -LiteralPath (Join-Path $game 'dirt.json') -Encoding Ascii -Value '{"replace": false, "values": ["minecraft:diamond_block"]}'
    # A tag vanilla's recipes are read against: the sandbox's world is to read it as the server says it.
    Set-Content -LiteralPath (Join-Path $items 'planks.json') -Encoding Ascii -Value '{"replace": false, "values": ["minecraft:emerald_block"]}'
}

function Remove-SoakDataPack {
    $pack = Join-Path $serverDir 'world\datapacks\oleland-self-test'
    if (Test-Path -LiteralPath $pack) { Remove-Item -LiteralPath $pack -Recurse -Force }
}

# Before the test server reloads its data: the pack's own tag loses its diamond block. The server sends
# its tags to everyone online when it reloads, so from then on they differ from those the client had when
# the sandbox was opened. Once the client is back, its tags must be these and not the earlier ones.
function Change-SoakTag {
    $file = Join-Path $serverDir 'world\datapacks\oleland-self-test\data\oleland\tags\block\soak_test.json'
    Set-Content -LiteralPath $file -Encoding Ascii -Value '{"values": ["minecraft:emerald_block"]}'
}

# A server-only enchantment and tag. The sandbox starts from vanilla packs, so finding and retaining
# this enchantment after entering proves that the real server's data-driven registry crossed with it.
function Install-RegistryTestDataPack {
    $source = Join-Path (Join-Path $PSScriptRoot 'datapacks') 'oleland-registry-test'
    $target = Join-Path $serverDir 'world\datapacks\oleland-registry-test'
    if (Test-Path -LiteralPath $target) { Remove-Item -LiteralPath $target -Recurse -Force }
    Copy-Item -LiteralPath $source -Destination $target -Recurse -Force
}

function Remove-RegistryTestDataPack {
    $target = Join-Path $serverDir 'world\datapacks\oleland-registry-test'
    if (Test-Path -LiteralPath $target) { Remove-Item -LiteralPath $target -Recurse -Force }
}

# What the test server does while the sandbox is open, at moments given as shares of the soak. The last
# of them is well before the end, so that all of them are carried out whatever the server's pace.
function New-SoakActions {
    param([int]$Seconds)
    $at = { param([int]$share) [int]($Seconds * $share / 100) }
    $actions = @()
    foreach ($share in @(5, 20, 45, 70, 90)) {
        $actions += @{ At = (& $at $share); Kind = 'chat'; Number = $share; Done = $false }
    }
    $blocks = @('gold_block', 'iron_block', 'diamond_block', 'emerald_block')
    $shares = @(10, 35, 55, 80)
    for ($i = 0; $i -lt $blocks.Count; $i++) {
        $actions += @{ At = (& $at $shares[$i]); Kind = 'block'; Number = $i; Block = $blocks[$i]; Done = $false }
    }
    $actions += @{ At = (& $at 25); Kind = 'title'; Number = 0; Done = $false }
    $actions += @{ At = (& $at 60); Kind = 'reload'; Number = 0; Done = $false }
    return @($actions | Sort-Object { $_.At })
}

# Carries out one of them and returns the line for the events file.
function Invoke-SoakAction {
    param($Action, $Server, $Origin)
    $text = 'OLELAND-SOAK-SERVER'
    switch ($Action.Kind) {
        'chat' {
            $Server.Send('tellraw @a {"text":"' + $text + ' ' + $Action.Number + '"}')
            Start-Sleep -Milliseconds 300
            return 'chat'
        }
        'block' {
            # West and north of the player, at the height of their feet: where the other scenarios put
            # no markers. The world is used again between runs, so the spot is cleared first: what the
            # server answers is awaited, and the event stands for a change it made this time.
            $offsets = @(@(-4, 0, 0), @(-4, 1, 0), @(0, 0, -4), @(-4, 0, -4))
            $offset = $offsets[$Action.Number]
            $x = $Origin.X + $offset[0]
            $y = $Origin.Y + $offset[1]
            $z = $Origin.Z + $offset[2]
            $Server.Send("setblock $x $y $z minecraft:air")
            [void]$Server.WaitForOutput('Changed the block at|Could not set the block|attempting to set that block', 30)
            $Server.Send("setblock $x $y $z minecraft:$($Action.Block)")
            [void]$Server.WaitForOutput('Changed the block at', 30)
            return "block $x $y $z minecraft:$($Action.Block)"
        }
        'title' {
            $Server.Send('title @a title {"text":"' + $text + ' title"}')
            $Server.Send('title @a subtitle {"text":"' + $text + ' subtitle"}')
            $Server.Send('title @a actionbar {"text":"' + $text + ' actionbar"}')
            Start-Sleep -Milliseconds 300
            return 'title'
        }
        'reload' {
            Change-SoakTag
            $Server.Send('reload')
            # The last thing the server reports about a reload is what it loaded.
            [void]$Server.WaitForOutput('recipes', 120)
            return 'reload'
        }
    }
}

function Invoke-Client {
    param($Server)
    New-Item -ItemType Directory -Force -Path $clientDir, $artifactDir, $logDir | Out-Null

    # A world of a sandbox that an earlier run of the game left behind, as a crash or a kill does. The
    # game removes such worlds when it starts; the client's test sees to it that this one is gone.
    $disposableRoot = Join-Path $clientDir 'oleland\sandboxes'
    $leftoverName = 'sandbox-00000000-0000-4000-8000-000000000001'
    $leftover = Join-Path $disposableRoot $leftoverName
    $owners = Join-Path $disposableRoot '.oleland-worlds-v1'
    $unknown = Join-Path $disposableRoot 'sandbox-unowned-leftover'
    New-Item -ItemType Directory -Force -Path $leftover,$owners,$unknown | Out-Null
    Set-Content -LiteralPath (Join-Path $leftover 'level.dat') -Encoding Ascii -Value 'left behind on purpose'
    Set-Content -LiteralPath (Join-Path $unknown 'keep') -Encoding Ascii -Value 'unowned, preserve'
    [IO.File]::WriteAllText((Join-Path $owners ($leftoverName + '.lease')),
        "oleland-disposable-world-v1`n$leftoverName`n", [Text.UTF8Encoding]::new($false))
    $resultFile = if ($MatrixCaseId) { Join-Path $artifactDir ("result-" + $MatrixCaseId + ".txt") } else { Join-Path $artifactDir 'result.txt' }
    $statusFile = Join-Path $artifactDir 'status.txt'
    $ackFile = Join-Path $artifactDir 'launcher-done.txt'
    $eventsFile = Join-Path $artifactDir 'events.txt'
    $gradleLog = Join-Path $logDir 'gradle-client.log'
    foreach ($stale in @($resultFile, $statusFile, $ackFile, $eventsFile, $gradleLog)) {
        if (Test-Path -LiteralPath $stale) { Remove-Item -LiteralPath $stale }
    }

    # The sync scenario runs with all four real-server synchronization settings on. The soak scenario
    # checks the fully isolated mode, so it turns the 0.2.15 chat sync off explicitly; the other simple
    # scenarios run with the mod's default file written fresh, so its defaults are what is exercised there.
    $configDir = Join-Path $clientDir 'config'
    $configFile = Join-Path $configDir 'oleland.properties'
    if ($Scenario -eq 'tntdupe') {
        # Keep sandbox test commands local while the real duper runs and its updates arrive.
        New-Item -ItemType Directory -Force -Path $configDir | Out-Null
        Set-Content -LiteralPath $configFile -Encoding ASCII -Value @(
            'animation=off',
            'sync-real-world-changes=true',
            'sync-server-commands=false'
        )
    }
    elseif ($Scenario -eq 'sync') {
        New-Item -ItemType Directory -Force -Path $configDir | Out-Null
        Set-Content -LiteralPath $configFile -Encoding Ascii -Value @(
            '# Generated by selftest/run-selftest.ps1 for the sync scenario.',
            'animation=off',
            'sync-other-players=true',
            'chat-sync=true',
            'sync-real-world-changes=true',
            'sync-server-commands=true'
        )
    }
    elseif ($Scenario -eq 'soak') {
        New-Item -ItemType Directory -Force -Path $configDir | Out-Null
        Set-Content -LiteralPath $configFile -Encoding Ascii -Value @(
            '# Generated by selftest/run-selftest.ps1 for the soak isolation checks.',
            'animation=off',
            'chat-sync=false',
            'sync-other-players=false',
            'sync-real-world-changes=false',
            'sync-server-commands=false'
        )
    }
    elseif (Test-Path -LiteralPath $configFile) {
        Remove-Item -LiteralPath $configFile
    }

    $runId = [Guid]::NewGuid().ToString('N')
    Set-Content -LiteralPath (Join-Path $clientDir 'oleland-selftest.properties') -Encoding Ascii -Value @(
        "scenario=$Scenario",
        'host=127.0.0.1',
        "port=$(if ($null -eq $Server) { 0 } else { $Server.Port })",
        "result=$resultFile",
        "status=$statusFile",
        "ack=$ackFile",
        "events=$eventsFile",
        "iterations=$Iterations",
        "soakSeconds=$SoakSeconds",
        "stayTicks=$($StaySeconds * 20)",
        "timeoutSeconds=$([Math]::Max(30, $TimeoutSeconds - 120))"
    )

    $gradleArguments = @(
        ":$minecraftVersion`:runClient",
        "-Poleland.selftest=$Scenario",
        "-Poleland.selftestRunId=$runId",
        '--console=plain'
    )
    Write-Log "Launching the client: gradlew $($gradleArguments -join ' ')"
    $launchTime = Get-Date
    $startupDeadline = $launchTime.AddSeconds($StartupTimeoutSeconds)
    $deadline = $launchTime.AddSeconds($TimeoutSeconds)
    $job = Start-GradleClient $runId $gradleArguments $gradleLog

    $seenStatusLines = 0
    $serverLines = @()
    $timedOut = $false
    $gameProcessKnown = $false
    $nextProcessQuery = Get-Date
    $markerSpots = $null
    $positionBefore = $null
    $positionAfter = $null
    $soakActions = @()
    $soakStart = $null
    $soakOrigin = $null
    try {
        while ($job.State -eq 'Running') {
            $now = Get-Date
            if ($now -gt $deadline) {
                $timedOut = $true
                break
            }
            if (-not $gameProcessKnown -and $now -ge $nextProcessQuery) {
                # Reported once, so that a run also shows that the game process can be told apart.
                $gameProcessIds = @(Get-RunProcessIds $runId 'Game')
                if ($gameProcessIds.Count -gt 0) {
                    $gameProcessKnown = $true
                    Write-Log "The game process of this run is PID $($gameProcessIds -join ', ')."
                }
                elseif ($now -gt $startupDeadline) {
                    # Gradle did not get as far as starting the game.
                    Stop-RunProcesses $runId 'Gradle'
                    Wait-Job $job -Timeout 60 | Out-Null
                    Remove-JobQuietly $job
                    Show-LogTail @($gradleLog)
                    throw "The game was not started within $StartupTimeoutSeconds s. Gradle's output is in $gradleLog."
                }
                $nextProcessQuery = $now.AddSeconds(2)
            }
            if ($null -ne $Server) { $serverLines += $Server.ReadNewOutputLines() }
            if ($null -ne $soakStart) {
                # Whatever is due now of what the test server does while the sandbox is open.
                $soakElapsed = ((Get-Date) - $soakStart).TotalSeconds
                foreach ($action in $soakActions) {
                    if (-not $action.Done -and $soakElapsed -ge $action.At) {
                        $action.Done = $true
                        Write-Log ("The test server: {0} ({1} s into the soak)." -f $action.Kind, [int]$soakElapsed)
                        $event = Invoke-SoakAction $action $Server $soakOrigin
                        Add-Content -LiteralPath $eventsFile -Encoding Ascii -Value $event
                    }
                }
            }
            foreach ($line in (Read-NewStatusLines $statusFile ([ref]$seenStatusLines))) {
                Write-Host "  $line"
                if ($Scenario -eq 'via26' -and $line -match '^STATE VIA_CONNECTED ') {
                    $Server.Send("op $playerName")
                    [void]$Server.WaitForOutput('operator', 30)
                }
                if ($Scenario -eq 'heavy' -and $line -match '^STATE STAGE name=heavy/SETTLE$') {
                    # The heavy scenario clears and fills the world through client commands, so the
                    # test player has to be a server operator before it leaves SETTLE.
                    $Server.Send("op $playerName")
                    [void]$Server.WaitForOutput('operator', 30)
                }
                if ($line -match '^STATE IN_WORLD markerX=(-?\d+) markerY=(-?\d+) markerZ=(-?\d+)') {
                    $marker = @{ X = [int]$Matches[1]; Y = [int]$Matches[2]; Z = [int]$Matches[3] }
                    $reportedFrom = $null
                    if ($line -match ' playerX=(-?\d+) playerY=(-?\d+) playerZ=(-?\d+)') {
                        $reportedFrom = @{ X = [int]$Matches[1]; Y = [int]$Matches[2]; Z = [int]$Matches[3] }
                    }
                    if ($line -match ' clearMinX=(-?\d+) clearMaxX=(-?\d+)') {
                        $markerSpots = @{ MinX = [int]$Matches[1]; MaxX = [int]$Matches[2]; Y = $marker.Y; Z = $marker.Z }
                    }

                    # The test player needs operator rights for the command it sends later. It is made an
                    # operator now that it is online: looking the name up before the first login asks Mojang
                    # for it and yields the wrong profile. The client only sends its command after the gold
                    # block has arrived, so the order is guaranteed.
                    $Server.Send("op $playerName")
                    $serverLines += $Server.WaitForOutput('operator', 30)

                    # The test player stands on the same spot in every run. Where they were left depends on
                    # what went on in earlier runs (the world is used again), and what the picture does at the
                    # edge of the view depends on where the player stands.
                    #
                    # Where they stood when the client said where the markers go is not always that spot: a
                    # run that was stopped short leaves them wherever they were, in a minecart two blocks
                    # off with their feet a little low (run 207), and the markers went into the ground the
                    # next time, which was then carved out to be cleared for them. The markers are wanted
                    # round the spot: all the client said is moved by the difference, and the client looks
                    # for them round wherever it stands by then, see JoinWorld.
                    if ($null -eq $reportedFrom) {
                        $reportedFrom = (Get-ServerPlayerPosition $Server).Position
                    }
                    $spotParts = $testSpot.Split(' ')
                    $shiftX = [int][Math]::Floor([double]$spotParts[0]) - [int]$reportedFrom.X
                    $shiftY = [int][Math]::Floor([double]$spotParts[1]) - [int]$reportedFrom.Y
                    $shiftZ = [int][Math]::Floor([double]$spotParts[2]) - [int]$reportedFrom.Z
                    $marker.X += $shiftX
                    $marker.Y += $shiftY
                    $marker.Z += $shiftZ
                    if ($null -ne $markerSpots) {
                        $markerSpots.MinX += $shiftX
                        $markerSpots.MaxX += $shiftX
                        $markerSpots.Y += $shiftY
                        $markerSpots.Z += $shiftZ
                    }
                    $Server.Send("tp $playerName $testSpot")
                    [void]$Server.WaitForOutput('Teleported', 30)

                    # The first half of the round trip: a block change sent by the server. The server's
                    # confirmation is awaited, so that a refused command ends the run here with its reason
                    # instead of leaving the client waiting for a block that never comes.
                    #
                    # The test world is reused, so the line of marker spots is cleared first. This has to
                    # happen while the player is online: without a player the server unloads the chunks.
                    # The spot the client reported was not gold when it was reported, and the fill only puts
                    # air there, so gold can only appear through the command that follows. Best effort: the
                    # client skips leftover markers anyway.
                    if ($null -ne $markerSpots) {
                        $Server.Send("fill $($markerSpots.MinX) $($markerSpots.Y) $($markerSpots.Z) $($markerSpots.MaxX) $($markerSpots.Y) $($markerSpots.Z) minecraft:air")
                        Start-Sleep -Milliseconds 500
                        $serverLines += $Server.ReadNewOutputLines()
                    }
                    $Server.Send("setblock $($marker.X) $($marker.Y) $($marker.Z) minecraft:gold_block")
                    $serverLines += $Server.WaitForOutput('Changed the block at', 30)

                    # The sandbox scenario asks for two more markers, in other directions. A marker left
                    # behind by an earlier run is removed first. The server's answer to the removal is
                    # awaited: it either changes the block or refuses, because the spot is already air.
                    # Otherwise that answer could pass for the confirmation of the command that follows.
                    foreach ($name in @('diamond', 'emerald')) {
                        if ($line -match (' {0}X=(-?\d+) {0}Y=(-?\d+) {0}Z=(-?\d+)' -f $name)) {
                            $spotX = [int]$Matches[1] + $shiftX
                            $spotY = [int]$Matches[2] + $shiftY
                            $spotZ = [int]$Matches[3] + $shiftZ
                            if ($name -eq 'diamond') {
                                # Looked at on the server again after the sandboxes, see SANDBOX_DONE.
                                $diamondMarker = @{ X = $spotX; Y = $spotY; Z = $spotZ }
                            }
                            $Server.Send("setblock $spotX $spotY $spotZ minecraft:air")
                            $serverLines += $Server.WaitForOutput('Changed the block at|Could not set the block|attempting to set that block', 30)
                            $Server.Send("setblock $spotX $spotY $spotZ minecraft:${name}_block")
                            $serverLines += $Server.WaitForOutput('Changed the block at', 30)
                            if ($name -eq 'emerald') {
                                # Above the emerald marker is where the sandbox places a stone. The soak
                                # leaves blocks around the player's spot, and the test world is kept between
                                # runs. The client waits for this before it goes on.
                                $Server.Send("setblock $spotX $($spotY + 1) $spotZ minecraft:air")
                                $serverLines += $Server.WaitForOutput('Changed the block at|Could not set the block|attempting to set that block', 30)
                            }
                        }
                    }

                    # Where the server has the player's body before any sandbox was opened. A sandbox
                    # must not move it: the body stays where it is on the server's side.
                    if ($Scenario -eq 'sandbox' -or $Scenario -eq 'soak') {
                        $query = Get-ServerPlayerPosition $Server
                        $serverLines += $query.Lines
                        $positionBefore = $query.Position
                        Write-Log ("The server has the player at {0}, {1}, {2} before the first sandbox." -f `
                            $positionBefore.X, $positionBefore.Y, $positionBefore.Z)
                        if ($Scenario -eq 'soak') {
                            # Where the blocks are changed during the soak: next to the player, on the server's side.
                            $soakOrigin = @{
                                X = [int][Math]::Floor($positionBefore.X)
                                Y = [int][Math]::Floor($positionBefore.Y)
                                Z = [int][Math]::Floor($positionBefore.Z)
                            }
                            # The data pack's tags have to be in the world, which is what the client compares
                            # against. A diamond block nearby stands in for that; only around an online
                            # player is the world loaded, and setblock refuses the rest.
                            $tagX = $soakOrigin.X - 5
                            $tagY = $soakOrigin.Y
                            $tagZ = $soakOrigin.Z - 5
                            $Server.Send("setblock $tagX $tagY $tagZ minecraft:air")
                            [void]$Server.WaitForOutput('Changed the block at|Could not set the block|attempting to set that block', 30)
                            $Server.Send("setblock $tagX $tagY $tagZ minecraft:diamond_block")
                            [void]$Server.WaitForOutput('Changed the block at', 30)
                            $Server.Send("execute if block $tagX $tagY $tagZ #minecraft:dirt")
                            [void]$Server.WaitForOutput('Tests? passed', 30)
                            $Server.Send("execute if block $tagX $tagY $tagZ #oleland:soak_test")
                            [void]$Server.WaitForOutput('Tests? passed', 30)
                            $Server.Send("setblock $tagX $tagY $tagZ minecraft:air")
                            [void]$Server.WaitForOutput('Changed the block at', 30)
                            Write-Log 'Both tags of the data pack are in the test world.'
                            # The client starts the soak only now: before, it went ahead while this was
                            # still running, and left before the world could be checked around it.
                            Set-Content -LiteralPath $ackFile -Encoding Ascii -Value '1'
                        }
                    }
                }
                elseif ($Scenario -eq 'sandbox' -and $line -match '^STATE SANDBOX_CHANGE x=(-?\d+) y=(-?\d+) z=(-?\d+)') {
                    # The sandbox is open. Something changes in the real world now: a block falls from the
                    # sky next to the player. It must not show while the sandbox is open, and must show
                    # once the player is back.
                    $Server.Send("summon minecraft:falling_block $($Matches[1]) $($Matches[2]) $($Matches[3]) {BlockState:{Name:`"minecraft:diamond_block`"}}")
                    $serverLines += $Server.WaitForOutput('Summoned new Falling', 30)
                    Write-Log 'A diamond block is falling in the real world while the sandbox is open.'
                }
                elseif ($Scenario -eq 'sync' -and $line -match '^STATE SYNC_BLOCK_AT x=(-?\d+) y=(-?\d+) z=(-?\d+)') {
                    $Server.Send("setblock $($Matches[1]) $($Matches[2]) $($Matches[3]) minecraft:air")
                    $serverLines += $Server.WaitForOutput('Changed the block at|Could not set the block|attempting to set that block', 30)
                    $Server.Send("setblock $($Matches[1]) $($Matches[2]) $($Matches[3]) minecraft:gold_block")
                    $serverLines += $Server.WaitForOutput('Changed the block at', 30)
                    Write-Log "The real server put a gold block at $($Matches[1]) $($Matches[2]) $($Matches[3]) while the sandbox is open."
                }
                elseif ($Scenario -eq 'sync' -and $line -match '^STATE SYNC_CHAT_SENT') {
                    if (($serverLines -join "`n") -notmatch 'OLELAND-SYNC-CHAT-1') {
                        $serverLines += $Server.WaitForOutput('OLELAND-SYNC-CHAT-1', 60)
                    }
                    Write-Log 'The real server received the chat sent from inside the sandbox.'
                    Set-Content -LiteralPath $ackFile -Encoding Ascii -Value 'chat-seen'
                }
                elseif ($Scenario -eq 'sync' -and $line -match '^STATE SYNC_DEOP') {
                    $Server.Send("deop $playerName")
                    $serverLines += $Server.WaitForOutput('no longer a server operator|Made .* no longer|de-opped', 30)
                    Write-Log 'The test server de-opped the player for the filtering part.'
                    Set-Content -LiteralPath $ackFile -Encoding Ascii -Value 'deop-done'
                }
                elseif ($Scenario -eq 'sync' -and $line -match '^STATE SYNC_FILTER_DONE x=(-?\d+) y=(-?\d+) z=(-?\d+)') {
                    $Server.Send("execute if block $($Matches[1]) $($Matches[2]) $($Matches[3]) minecraft:air")
                    $answer = $Server.WaitForOutput('Tests? passed|Tests? failed', 30)
                    $serverLines += $answer
                    if (@($answer | Where-Object { $_ -match 'Tests? passed' }).Count -eq 0) {
                        throw "The filtered command reached the real server: $($Matches[1]) $($Matches[2]) $($Matches[3]) is no longer air."
                    }
                    Write-Log 'The filtered command did not reach the real server.'
                    Set-Content -LiteralPath $ackFile -Encoding Ascii -Value 'filter-ok'
                }
                elseif ($Scenario -eq 'sync' -and $line -match '^STATE SYNC_REOP') {
                    # The commands that clear what the scenario built are the player's own, and a player that
                    # is not an operator is kicked for them: the real server counts 20 against 200 for every
                    # command of theirs and takes one off a tick, and the scenario has them send thirty-odd
                    # in its first second.
                    $Server.Send("op $playerName")
                    $serverLines += $Server.WaitForOutput('Made .* a server operator|already', 30)
                    Write-Log 'The test server made the player an operator again for the clearing commands.'
                    Set-Content -LiteralPath $ackFile -Encoding Ascii -Value 'reop-done'
                }
                elseif ($Scenario -eq 'tntdupe' -and $line -match '^STATE TNTDUPE_BROKEN pistonX=(-?\d+) pistonY=(-?\d+) pistonZ=(-?\d+) markerX=(-?\d+) markerY=(-?\d+) markerZ=(-?\d+)') {
                    # A sandbox is open, and the piston of the TNT duper was taken out in it with a marker
                    # laid beside the machine. On the real server the machine goes on running by itself:
                    # its piston is still there, whatever state it is in, and the marker's place is air.
                    $pistonPos = "$($Matches[1]) $($Matches[2]) $($Matches[3])"
                    $Server.Send("execute if block $pistonPos minecraft:sticky_piston")
                    $answer = $Server.WaitForOutput('Tests? passed|Tests? failed', 30)
                    $serverLines += $answer
                    if (@($answer | Where-Object { $_ -match 'Tests? passed' }).Count -eq 0) {
                        # During retraction the base briefly becomes a moving piston. Only
                        # allow that intermediate state, then require the actual base again.
                        $Server.Send("execute if block $pistonPos minecraft:moving_piston")
                        $motion = $Server.WaitForOutput('Tests? passed|Tests? failed', 30)
                        $serverLines += $motion
                        if (@($motion | Where-Object { $_ -match 'Tests? passed' }).Count -gt 0) {
                            Start-Sleep -Milliseconds 200
                        }
                        $Server.Send("execute if block $pistonPos minecraft:sticky_piston")
                        $settled = $Server.WaitForOutput('Tests? passed|Tests? failed', 30)
                        $serverLines += $settled
                        if (@($settled | Where-Object { $_ -match 'Tests? passed' }).Count -eq 0) {
                            throw "The TNT duper piston did not return at $pistonPos on the real server."
                        }
                    }
                    $Server.Send("execute if block $($Matches[4]) $($Matches[5]) $($Matches[6]) minecraft:air")
                    $answer = $Server.WaitForOutput('Tests? passed|Tests? failed', 30)
                    $serverLines += $answer
                    if (@($answer | Where-Object { $_ -match 'Tests? passed' }).Count -eq 0) {
                        throw "The marker laid in the sandbox is on the test server at $($Matches[4]) $($Matches[5]) $($Matches[6]): what was done in the sandbox reached the server."
                    }
                    Write-Log 'The TNT duper on the real server is untouched while the sandbox is open.'
                    Set-Content -LiteralPath $ackFile -Encoding Ascii -Value 'break-ok'
                }
                elseif ($Scenario -eq 'tntdupe' -and $line -match '^STATE TNTDUPE_CLEANED x1=(-?\d+) y1=(-?\d+) z1=(-?\d+) x2=(-?\d+) y2=(-?\d+) z2=(-?\d+)') {
                    # Back in the real world: the client has cleared the machine there. The whole build
                    # area is air, and no TNT is left anywhere on the server. This version's `execute if
                    # blocks` compares two regions, so the fill is asked to fill air and has to find nothing to do.
                    $Server.Send("fill $($Matches[1]) $($Matches[2]) $($Matches[3]) $($Matches[4]) $($Matches[5]) $($Matches[6]) minecraft:air")
                    $answer = $Server.WaitForOutput('No blocks were filled|Successfully filled|blocks? .*filled', 30)
                    $serverLines += $answer
                    if (@($answer | Where-Object { $_ -match 'No blocks were filled' }).Count -eq 0) {
                        throw "The build area of the TNT duper is not air on the test server after the cleanup: $($answer -join ' | ')"
                    }
                    $Server.Send('execute unless entity @e[type=minecraft:tnt]')
                    $answer = $Server.WaitForOutput('Tests? passed|Tests? failed', 30)
                    $serverLines += $answer
                    if (@($answer | Where-Object { $_ -match 'Tests? passed' }).Count -eq 0) {
                        throw 'A primed TNT is still on the test server after the cleanup.'
                    }
                    Write-Log 'The TNT duper is gone from the test server and no TNT is left.'
                    Set-Content -LiteralPath $ackFile -Encoding Ascii -Value 'clean-ok'
                }
                elseif ($Scenario -eq 'sandbox' -and $line -match '^STATE SANDBOX_DONE') {
                    # The player has to be in the server for this: the client waits for the acknowledgement
                    # file instead of closing the game as soon as the last sandbox is gone.
                    $query = Get-ServerPlayerPosition $Server
                    $serverLines += $query.Lines
                    $positionAfter = $query.Position
                    Write-Log ("The server has the player at {0}, {1}, {2} after the last sandbox." -f `
                        $positionAfter.X, $positionAfter.Y, $positionAfter.Z)
                    # What was done in the sandboxes stayed in them. The gold marker was removed there by a
                    # command and the diamond one broken by hand, every time: on the server both are still
                    # there, or something of the sandbox reached it.
                    foreach ($kept in @(@('gold', $marker), @('diamond', $diamondMarker))) {
                        $name = $kept[0]
                        $at = $kept[1]
                        $Server.Send("execute if block $($at.X) $($at.Y) $($at.Z) minecraft:${name}_block")
                        $answer = $Server.WaitForOutput('Tests? passed|Tests? failed', 30)
                        $serverLines += $answer
                        if (@($answer | Where-Object { $_ -match 'Tests? passed' }).Count -eq 0) {
                            throw "The $name marker is gone from the test server after the sandboxes, at $($at.X) $($at.Y) $($at.Z): what was done in a sandbox reached the server."
                        }
                        Write-Log "The $name marker is still on the test server after $Iterations sandboxes."
                    }
                    Set-Content -LiteralPath $ackFile -Encoding Ascii -Value 'position read'
                }
                elseif ($Scenario -eq 'soak' -and $line -match '^STATE SOAK_ENTERED') {
                    $soakActions = New-SoakActions $SoakSeconds
                    $soakStart = Get-Date
                    Write-Log "The sandbox is open. The test server goes on for $SoakSeconds s."
                }
                elseif ($Scenario -eq 'soak' -and $line -match '^STATE SOAK_DONE') {
                    $pending = @($soakActions | Where-Object { -not $_.Done })
                    Write-Log ("The soak is over: {0} of {1} things done on the test server." -f `
                        ($soakActions.Count - $pending.Count), $soakActions.Count)
                    Set-Content -LiteralPath $ackFile -Encoding Ascii -Value '2'
                }
                elseif ($Scenario -eq 'soak' -and $line -match '^STATE SOAK_RETURNED') {
                    $query = Get-ServerPlayerPosition $Server
                    $serverLines += $query.Lines
                    $positionAfter = $query.Position
                    Write-Log ("The server has the player at {0}, {1}, {2} after the sandbox." -f `
                        $positionAfter.X, $positionAfter.Y, $positionAfter.Z)
                    # Said once more, now that the real world is on screen: it must show up there, which
                    # proves that the same words did reach the client while they did not show in the sandbox.
                    $Server.Send('tellraw @a {"text":"OLELAND-SOAK-SERVER after"}')
                    Start-Sleep -Milliseconds 300
                    Add-Content -LiteralPath $eventsFile -Encoding Ascii -Value 'chat-after'
                }
                elseif ($Scenario -eq 'soak' -and $line -match '^STATE TRANSFERRED') {
                    # The client joined the test server a second time, following the transfer.
                    Set-Content -LiteralPath $ackFile -Encoding Ascii -Value '4'
                }
                elseif ($Scenario -eq 'soak' -and $line -match '^STATE KICK_ASKED') {
                    # The client is in a sandbox again and waits for the real server to go away. The reason
                    # is looked for on the disconnect screen once the client has left that sandbox.
                    $Server.Send("kick $playerName OLELAND-SOAK-KICK")
                    $serverLines += $Server.WaitForOutput('left the game|lost connection', 30)
                    Write-Log 'The test server kicked the player while a sandbox was open.'
                }
            }
            Start-Sleep -Milliseconds 250
        }
    }
    catch {
        # Something on this side went wrong: do not leave the game or Gradle running behind.
        Stop-RunProcesses $runId
        Remove-JobQuietly $job
        throw
    }

    if ($timedOut) {
        Write-Warning "The client did not finish within $TimeoutSeconds s."
        if (-not $gameProcessKnown) {
            Write-Warning 'No game process of this run was ever seen.'
        }
        Stop-RunProcesses $runId
    }
    Wait-Job $job -Timeout 120 | Out-Null
    $jobOutput = @(Receive-Job $job -ErrorAction SilentlyContinue)
    Remove-JobQuietly $job
    foreach ($line in $jobOutput) { Write-Host "  $line" }
    if ($null -ne $Server) { $serverLines += $Server.ReadNewOutputLines() }

    $outcome = 'FAIL'
    $resultLines = @()
    if (Test-Path -LiteralPath $resultFile -PathType Leaf) {
        $resultLines = @(Get-Content -LiteralPath $resultFile -Encoding UTF8)
        if ($resultLines.Count -gt 0) { $outcome = $resultLines[0] }
    }

    # Wrapped in @() so that they can be counted when there are none or exactly one.
    $crashReports = @(Get-NewCrashReports $launchTime)
    $clientLog = Join-Path $clientDir 'logs\latest.log'
    $expectedErrors = @(Get-ExpectedErrors $resultLines)
    $logErrors = @(Get-ClientLogErrors @($clientLog) $expectedErrors)
    # Vanilla says this when a disconnect is handed to it a second time. It does so on every tick that
    # the game goes on after the real server went away, which in the sandbox is as long as the player
    # stays. One line is vanilla's own; more mean the sandbox does not keep that to itself.
    $disconnectWarnings = @(Get-Content -LiteralPath $clientLog -Encoding UTF8 |
        Where-Object { $_ -match 'handleDisconnection\(\) called twice' }).Count
    return @{
        Outcome = $outcome
        ResultLines = $resultLines
        TimedOut = $timedOut
        CrashReports = $crashReports
        LogErrors = $logErrors
        ExpectedErrors = $expectedErrors
        DisconnectWarnings = $disconnectWarnings
        ServerLog = $serverLines
        PositionBefore = $positionBefore
        PositionAfter = $positionAfter
        GradleLog = $gradleLog
        ClientLog = $clientLog
        ResultFile = $resultFile
    }
}

$serverMajor = if ($Scenario -eq 'via26') { '25' } else { $javaMajorByMinecraft[$minecraftVersion] }
if ($Scenario -eq 'via26' -and !$ServerJar) { throw 'Explicit verified official 26.2 server JAR required' }
$javaPath = Find-ServerJava $JavaExe $serverMajor
if (-not $ServerJar) {
    $ServerJar = Join-Path $env:USERPROFILE ".gradle\caches\fabric-loom\$minecraftVersion\minecraft-server.jar"
}
if (-not (Test-Path -LiteralPath $ServerJar -PathType Leaf)) {
    throw "No server jar at '$ServerJar'. Build once so that Loom caches it, or pass -ServerJar."
}

$exitCode = 1
$server = $null
try {
    Write-Log "Oleland self-test: scenario '$Scenario', Minecraft $minecraftVersion"
    if ($Scenario -eq 'dimension') {
        # This scenario always owns a new, GUID-scoped world; never replace other datapacks.
        $source = Join-Path $PSScriptRoot 'datapacks/oleland-layout-test'
        $target = Join-Path $serverDir 'world/datapacks/oleland-layout-test'
        if (Test-Path -LiteralPath $target) { throw "Unexpected existing dimension fixture: $target" }
        Copy-Item -LiteralPath $source -Destination $target -Recurse
        & (Join-Path $PSScriptRoot 'materialize-layout-type.ps1') -FixturePack $target -ServerJar $ServerJar -GameVersion $minecraftVersion
    }
    if ($Scenario -eq 'soak') { Install-SoakDataPack }
    if ($Scenario -eq 'sandbox' -or $Scenario -eq 'soak' -or $Scenario -eq 'sync') { Install-RegistryTestDataPack }
    if ($Scenario -notin @('singleplayer','integratedarchive','platformterrainui','paperactiveui','customcoreui') -or $ServerOnly) {
        $server = Start-TestServer $ServerJar $javaPath
    }

    if ($Scenario -eq 'dimension') {
        $server.Send('datapack list enabled')
        [void]$server.WaitForOutput('oleland-layout-test', 30)
        Write-Log "The isolated test server selected the source dimension datapack."
    }

    if ($Scenario -eq 'soak') {
        # The pack has to be on: otherwise the soak would compare vanilla's tags with vanilla's.
        $Server.Send('datapack list enabled')
        [void]$Server.WaitForOutput('oleland-self-test', 30)
        Write-Log "The test server has the data pack with the soak's tags on."
    }

    if ($ServerOnly) {
        Write-Log 'The server side of the harness works (no client was launched).'
        $exitCode = 0
    }
    else {
        $client = Invoke-Client $server

        foreach ($line in $client.ResultLines) { Write-Host "  $line" }
        if ($client.Outcome -ne 'PASS') {
            Show-LogTail @($client.GradleLog)
        }
        $joined = @($client.ServerLog | Where-Object { $_ -match "$playerName joined the game" }).Count -gt 0
        $left = @($client.ServerLog | Where-Object { $_ -match "$playerName left the game|lost connection" }).Count -gt 0
        Write-Log "Server log: player joined the game = $joined, player left the game = $left"
        foreach ($report in $client.CrashReports) {
            Write-Warning "A crash report was written during the run: $($report.FullName)"
        }
        foreach ($line in $client.LogErrors) {
            Write-Warning "Error in the client log: $line"
        }
        foreach ($text in $client.ExpectedErrors) {
            Write-Log "An error the self-test provoked on purpose and looked for is in the client log: $text"
        }
        Write-Log "Result file: $($client.ResultFile)"
        Write-Log "Client log:  $($client.ClientLog)"
        Write-Log "Gradle log:  $($client.GradleLog)"
        if ($null -ne $server) { Write-Log "Server log:  $($server.LogPath)" }

        $bodyMoved = $false
        if ($Scenario -eq 'sandbox' -or $Scenario -eq 'soak') {
            if ($null -eq $client.PositionBefore -or $null -eq $client.PositionAfter) {
                $bodyMoved = $true
                Write-Log 'The server-side position of the player was not read before and after the sandboxes.' Yellow
            }
            else {
                $before = $client.PositionBefore
                $after = $client.PositionAfter
                $distance = [Math]::Abs($before.X - $after.X) + [Math]::Abs($before.Y - $after.Y) +
                    [Math]::Abs($before.Z - $after.Z)
                $bodyMoved = $distance -gt 0.001
                Write-Log ("Server-side position of the player's body: unchanged = {0} (moved {1:N4} in total)." -f (-not $bodyMoved), $distance)
            }
        }

        $joinedTwice = $true
        if ($Scenario -eq 'soak') {
            # Following the transfer means leaving the test server and joining it again.
            $joinedTwice = @($client.ServerLog | Where-Object { $_ -match "$playerName joined the game" }).Count -ge 2
            if (-not $joinedTwice) { Write-Log 'The test server did not report the player as joined a second time.' Yellow }
        }

        $disconnectSeenOnce = $client.DisconnectWarnings -le 1
        if (-not $disconnectSeenOnce) {
            Write-Log ("The client log says {0} times that a disconnect was handled twice; one is vanilla's own, the rest are one for every tick the player stayed in the sandbox after the real server went away." -f $client.DisconnectWarnings) Yellow
        }

        if ($client.Outcome -eq 'PASS' -and -not $client.TimedOut -and -not $bodyMoved -and $joinedTwice -and $disconnectSeenOnce -and
            $client.CrashReports.Count -eq 0 -and $client.LogErrors.Count -eq 0) {
            Write-Log 'SELF-TEST PASSED' Green
            $exitCode = 0
        }
        else {
            Write-Log 'SELF-TEST FAILED' Red
            $exitCode = 1
        }
    }
}
catch {
    Write-Log "SELF-TEST ABORTED: $($_.Exception.Message)" Red
    $exitCode = 1
}
finally {
    if ($null -ne $server) { $server.Stop() }
    # Every scenario uses the same test world, which is not to keep the soak's tags.
    if ($Scenario -eq 'soak') { Remove-SoakDataPack }
    if ($Scenario -eq 'sandbox' -or $Scenario -eq 'soak' -or $Scenario -eq 'sync') { Remove-RegistryTestDataPack }
}
exit $exitCode
