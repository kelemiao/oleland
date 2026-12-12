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
real world each time.

.PARAMETER Iterations
"sandbox": how often the sandbox is opened and closed. 20 by default.

.PARAMETER TimeoutSeconds
How long to wait for the client after launching it. The harness in the client gives up by itself
two minutes earlier, so that the game can still close on its own.

.PARAMETER StartupTimeoutSeconds
How long Gradle may take to start the game. If no game process has appeared by then, the run is a
failure and what Gradle printed so far is shown.

.PARAMETER StaySeconds
"smoke": how long the client stays in the world before it finishes.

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
#>
[CmdletBinding()]
param(
    [ValidateSet('smoke', 'sandbox', 'soak', 'singleplayer', 'export', 'litematica')]
    [string]$Scenario = 'smoke',

    [ValidateRange(60, 7200)]
    [int]$TimeoutSeconds = 900,

    [ValidateRange(30, 1800)]
    [int]$StartupTimeoutSeconds = 300,

    [ValidateRange(0, 3600)]
    [int]$StaySeconds = 10,

    [ValidateRange(1, 1000)]
    [int]$Iterations = 20,

    [switch]$ServerOnly,

    [string]$ServerJar = '',

    [string]$JavaExe = ''
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'

# The scenarios that exist so far. Later milestones extend this table.
$implementedScenarios = @('smoke', 'sandbox')
if ($implementedScenarios -notcontains $Scenario) {
    throw "Scenario '$Scenario' does not exist yet. Available: $($implementedScenarios -join ', ')."
}

$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$workDir = Join-Path $root 'run-selftest'
$serverDir = Join-Path $workDir 'server'
$clientDir = Join-Path $workDir 'client'
$logDir = Join-Path $workDir 'logs'
$artifactDir = Join-Path (Join-Path $root 'build') 'selftest'
$playerName = 'OlelandSelfTest'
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
# FATAL level. Each client start writes a new latest.log, so the file holds this run only.
function Get-ClientLogErrors {
    param([string[]]$Paths)
    $errors = @()
    foreach ($path in $Paths) {
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { continue }
        $errors += @(Get-Content -LiteralPath $path -Encoding UTF8 |
            Where-Object { $_ -match '/FATAL\]' -or $_ -match '/ERROR\] \((Oleland|OlelandSelfTest)[)/]' })
    }
    return $errors
}

# A vanilla dedicated server, driven through its standard input. Its console output is read as it is
# written: the server's own logs/latest.log only reaches the disk in batches, about a minute late.
class TestServer {
    [string]$Directory
    [int]$Port
    [string]$LogPath
    [System.Diagnostics.Process]$Process
    hidden [System.Collections.Concurrent.ConcurrentQueue[string]]$output = [System.Collections.Concurrent.ConcurrentQueue[string]]::new()
    hidden [System.Management.Automation.PowerShell[]]$readers = @()

    TestServer([string]$directory, [int]$port) {
        $this.Directory = $directory
        $this.Port = $port
        $this.LogPath = Join-Path $directory 'logs\latest.log'
    }

    [void] Start([string]$javaExe, [string]$serverJar) {
        New-Item -ItemType Directory -Force -Path $this.Directory | Out-Null
        Set-Content -LiteralPath (Join-Path $this.Directory 'eula.txt') -Encoding Ascii -Value @(
            '# Accepted for the Oleland self-test server, which listens on 127.0.0.1 only.',
            'eula=true'
        )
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
            'view-distance=6',
            'simulation-distance=6',
            'max-players=5',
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
        $this.Process.StandardInput.AutoFlush = $true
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
        $this.Process.StandardInput.WriteLine($Command)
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
    $server = [TestServer]::new($serverDir, (Get-FreeTcpPort))
    Write-Log "Starting the test server on 127.0.0.1:$($server.Port) with $JavaPath"
    try {
        $server.Start($JavaPath, $ServerJarPath)
        [void]$server.WaitForOutput('Done \([0-9.,]+s\)!', 300)

        # The answer proves that console commands are carried out and that their output arrives here.
        $server.Send('list')
        [void]$server.WaitForOutput('players online', 30)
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

function Invoke-Client {
    param($Server)
    New-Item -ItemType Directory -Force -Path $clientDir, $artifactDir, $logDir | Out-Null
    $resultFile = Join-Path $artifactDir 'result.txt'
    $statusFile = Join-Path $artifactDir 'status.txt'
    $ackFile = Join-Path $artifactDir 'launcher-done.txt'
    $gradleLog = Join-Path $logDir 'gradle-client.log'
    foreach ($stale in @($resultFile, $statusFile, $ackFile, $gradleLog)) {
        if (Test-Path -LiteralPath $stale) { Remove-Item -LiteralPath $stale }
    }

    $runId = [Guid]::NewGuid().ToString('N')
    Set-Content -LiteralPath (Join-Path $clientDir 'oleland-selftest.properties') -Encoding Ascii -Value @(
        "scenario=$Scenario",
        'host=127.0.0.1',
        "port=$($Server.Port)",
        "result=$resultFile",
        "status=$statusFile",
        "ack=$ackFile",
        "iterations=$Iterations",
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
            $serverLines += $Server.ReadNewOutputLines()
            foreach ($line in (Read-NewStatusLines $statusFile ([ref]$seenStatusLines))) {
                Write-Host "  $line"
                if ($line -match '^STATE IN_WORLD markerX=(-?\d+) markerY=(-?\d+) markerZ=(-?\d+)') {
                    $marker = @{ X = [int]$Matches[1]; Y = [int]$Matches[2]; Z = [int]$Matches[3] }
                    if ($line -match ' clearMinX=(-?\d+) clearMaxX=(-?\d+)') {
                        $markerSpots = @{ MinX = [int]$Matches[1]; MaxX = [int]$Matches[2]; Y = $marker.Y; Z = $marker.Z }
                    }

                    # The test player needs operator rights for the command it sends later. It is made an
                    # operator now that it is online: looking the name up before the first login asks Mojang
                    # for it and yields the wrong profile. The client only sends its command after the gold
                    # block has arrived, so the order is guaranteed.
                    $Server.Send("op $playerName")
                    $serverLines += $Server.WaitForOutput('operator', 30)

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
                            $Server.Send("setblock $($Matches[1]) $($Matches[2]) $($Matches[3]) minecraft:air")
                            $serverLines += $Server.WaitForOutput('Changed the block at|attempting to set that block', 30)
                            $Server.Send("setblock $($Matches[1]) $($Matches[2]) $($Matches[3]) minecraft:${name}_block")
                            $serverLines += $Server.WaitForOutput('Changed the block at', 30)
                        }
                    }

                    # Where the server has the player's body before any sandbox was opened. A sandbox
                    # must not move it: the body stays where it is on the server's side.
                    if ($Scenario -eq 'sandbox') {
                        $query = Get-ServerPlayerPosition $Server
                        $serverLines += $query.Lines
                        $positionBefore = $query.Position
                        Write-Log ("The server has the player at {0}, {1}, {2} before the first sandbox." -f `
                            $positionBefore.X, $positionBefore.Y, $positionBefore.Z)
                    }
                }
                elseif ($Scenario -eq 'sandbox' -and $line -match '^STATE SANDBOX_DONE') {
                    # The player has to be in the server for this: the client waits for the acknowledgement
                    # file instead of closing the game as soon as the last sandbox is gone.
                    $query = Get-ServerPlayerPosition $Server
                    $serverLines += $query.Lines
                    $positionAfter = $query.Position
                    Write-Log ("The server has the player at {0}, {1}, {2} after the last sandbox." -f `
                        $positionAfter.X, $positionAfter.Y, $positionAfter.Z)
                    Set-Content -LiteralPath $ackFile -Encoding Ascii -Value 'position read'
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
    $serverLines += $Server.ReadNewOutputLines()

    $outcome = 'FAIL'
    $resultLines = @()
    if (Test-Path -LiteralPath $resultFile -PathType Leaf) {
        $resultLines = @(Get-Content -LiteralPath $resultFile -Encoding UTF8)
        if ($resultLines.Count -gt 0) { $outcome = $resultLines[0] }
    }

    # Wrapped in @() so that they can be counted when there are none or exactly one.
    $crashReports = @(Get-NewCrashReports $launchTime)
    $clientLog = Join-Path $clientDir 'logs\latest.log'
    $logErrors = @(Get-ClientLogErrors @($clientLog))
    return @{
        Outcome = $outcome
        ResultLines = $resultLines
        TimedOut = $timedOut
        CrashReports = $crashReports
        LogErrors = $logErrors
        ServerLog = $serverLines
        PositionBefore = $positionBefore
        PositionAfter = $positionAfter
        GradleLog = $gradleLog
        ClientLog = $clientLog
        ResultFile = $resultFile
    }
}

$javaPath = Find-ServerJava $JavaExe $javaMajorByMinecraft[$minecraftVersion]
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
    $server = Start-TestServer $ServerJar $javaPath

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
        Write-Log "Result file: $($client.ResultFile)"
        Write-Log "Client log:  $($client.ClientLog)"
        Write-Log "Gradle log:  $($client.GradleLog)"
        Write-Log "Server log:  $($server.LogPath)"

        $bodyMoved = $false
        if ($Scenario -eq 'sandbox') {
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

        if ($client.Outcome -eq 'PASS' -and -not $client.TimedOut -and -not $bodyMoved -and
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
}
exit $exitCode
