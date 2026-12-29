package io.github.kelemiao.oleland.kernel.execution;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Development backend for an explicitly staged vanilla/Fabric 1.21.11 server.
 * The caller owns the disposable installation. It is never selected by a player
 * session, never accepts a EULA and has no bridge for importing a player or world.
 */
public final class DedicatedBackend implements ExecutionBackend<DedicatedBackend.ConsoleHost> {
    private static final Profile PROFILE = new Profile("dedicated-probe", Deployment.PROCESS, Scheduling.SINGLE,
            Set.of(Capability.GLOBAL_CLOCK));
    private final Path java, directory;
    private final Consumer<String> log;
    private final ServerInstallation.Stage stage;

    public DedicatedBackend(Path java, Path directory, Consumer<String> log) {
        this(java, directory, log, null);
    }

    public DedicatedBackend(ServerInstallation.Stage stage, Consumer<String> log) {
        this(stage.profile().executable(), stage.directory(), log, stage);
        if(stage.profile().kind().platform())
            throw new IllegalArgumentException("Use the negotiated platform backend");
    }

    static DedicatedBackend platformChild(ServerInstallation.Stage stage, Consumer<String> log) {
        if(!stage.profile().kind().platform())
            throw new IllegalArgumentException("Expected a platform installation");
        return new DedicatedBackend(stage.profile().executable(),stage.directory(),log,stage);
    }

    private DedicatedBackend(Path java, Path directory, Consumer<String> log, ServerInstallation.Stage stage) {
        this.stage = stage;
        this.java = java.toAbsolutePath().normalize();
        this.directory = directory.toAbsolutePath().normalize();
        this.log = Objects.requireNonNull(log);
    }

    @Override public Profile profile() { return PROFILE; }

    private Properties read(String filename) throws IOException {
        var values = new Properties();
        try (var in = Files.newInputStream(directory.resolve(filename))) {
            values.load(in);
        }
        return values;
    }

    int configuredPort() throws IOException {
        try {
            int port = Integer.parseInt(read("server.properties").getProperty("server-port"));
            if (port < 1 || port > 65535) throw new IOException("Invalid staged server port");
            return port;
        } catch (NumberFormatException invalid) {
            throw new IOException("Missing staged server port", invalid);
        }
    }

    @Override public void prepare() throws IOException {
        if (!Files.isRegularFile(java) || !Files.isRegularFile(directory.resolve(stage!=null&&stage.profile().kind()==ServerInstallation.Kind.NEOFORGE?NeoForgeRelease.args():"server.jar")))
            throw new IOException("Missing Java or staged server.jar");
        if (!"true".equals(read("eula.txt").getProperty("eula"))) throw new IOException("Existing EULA acceptance required");
        var settings = read("server.properties");
        if (!"127.0.0.1".equals(settings.getProperty("server-ip"))
                || Boolean.parseBoolean(settings.getProperty("enable-query"))
                || Boolean.parseBoolean(settings.getProperty("enable-rcon"))
                || Boolean.parseBoolean(settings.getProperty("management-server-enabled")))
            throw new IOException("A loopback-only test server with remote consoles disabled is required");
        if (!"world".equals(settings.getProperty("level-name", "world")) || (Files.exists(directory.resolve("world"), LinkOption.NOFOLLOW_LINKS)&&(stage==null||(stage.terrain().isEmpty()&&stage.active()==null&&!stage.savedWorld()))))
            throw new IOException("Expected an unused test directory without a world");
    }

    @Override public ConsoleHost launch() throws IOException {
        return launch(null);
    }

    ConsoleHost launch(String ticket) throws IOException {
        return launch(ClockBridge.ENV, ticket);
    }

    ConsoleHost launch(String bridgeEnvironment, String ticket) throws IOException {
        if (!Set.of(ClockBridge.ENV, PlatformWire.ENV).contains(bridgeEnvironment))
            throw new IllegalArgumentException("Unknown bridge environment");
        // Preparation may run early and wait behind another host. Recheck the installation at launch.
        prepare();
        if (stage != null) stage.claimForLaunch();
        int heap = stage == null ? 2048 : stage.profile().heapMiB();
        boolean neo=stage!=null&&stage.profile().kind()==ServerInstallation.Kind.NEOFORGE;
        var command=new ArrayList<>(List.of(java.toString(),"-Xms256M","-Xmx"+heap+"M",
                "-Dfile.encoding=UTF-8","-Dstdout.encoding=UTF-8","-Dstderr.encoding=UTF-8"));
        Path isolatedHome=null,isolatedTmp=null;
        if(neo){
            isolatedHome=Files.createDirectory(directory.resolve("isolated-home"));
            isolatedTmp=Files.createDirectory(directory.resolve("isolated-tmp"));
            command.add("-Duser.home="+isolatedHome);command.add("-Djava.io.tmpdir="+isolatedTmp);
            command.add("@"+NeoForgeRelease.args());
        }else{command.add("-jar");command.add("server.jar");}
        command.add("nogui");
        ProcessBuilder builder=new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true);
        if (stage != null || ticket != null) {
            // A bridge probe can also start from a manually staged disposable directory.
            // Do not forward the controller classpath, launcher tokens or JVM injection variables.
            var allowed = Set.of("SYSTEMROOT", "WINDIR", "OS", "TEMP", "TMP", "TMPDIR", "LANG", "LC_ALL", "TZ");
            builder.environment().keySet().removeIf(key -> !allowed.contains(key.toUpperCase(Locale.ROOT)));
        }
        if(neo){
            for(String name:List.of("HOME","USERPROFILE","APPDATA","LOCALAPPDATA"))builder.environment().put(name,isolatedHome.toString());
            for(String name:List.of("TEMP","TMP","TMPDIR"))builder.environment().put(name,isolatedTmp.toString());
        }
        builder.environment().remove(ClockBridge.ENV);
        builder.environment().remove(PlatformWire.ENV);
        if (ticket != null) builder.environment().put(bridgeEnvironment, ticket);
        Process process = builder.start();
        try {
            return new ConsoleHost(process, log, ticket == null);
        } catch (RuntimeException | Error failure) {
            process.destroyForcibly().onExit().join();
            throw failure;
        }
    }

    // The caller keeps the test world and logs for inspection. Never delete a supplied installation.
    @Override public void dispose() {}

    public static final class ConsoleHost implements Host {
        private final Process process;
        private final CompletableFuture<Process> exited = new CompletableFuture<>();
        private final AtomicBoolean stopping = new AtomicBoolean();
        private final ArrayBlockingQueue<String> outbox = new ArrayBlockingQueue<>(32);
        private volatile boolean ready;

        private ConsoleHost(Process process, Consumer<String> log, boolean consoleProbe) {
            this.process = process;
            // Process.onExit continuations may be dispatched by the JDK's small native
            // process-reaper stack (observed overflowing in the real game client,
            // leaving the execution lane permanently occupied). Publish termination
            // from our own daemon with a normal stack, after the child actually exits.
            Thread.ofPlatform().daemon(true).name("Oleland dedicated retirement").start(() -> {
                for (;;) {
                    try { process.waitFor(); break; }
                    catch (InterruptedException ignored) { /* The child still owns its resources. */ }
                }
                exited.complete(process);
            });
            Thread.ofVirtual().name("Oleland dedicated output").start(() -> readOutput(log, consoleProbe));
            Thread.ofVirtual().name("Oleland dedicated input").start(this::writeInput);
            if (consoleProbe) Thread.ofVirtual().name("Oleland dedicated startup deadline").start(() -> {
                if (!waitFor(120) && !ready) requestStop();
            });
        }

        private void readOutput(Consumer<String> log, boolean consoleProbe) {
            try (var reader = process.inputReader(StandardCharsets.UTF_8)) {
                boolean compatible = false;
                for (String line; (line = reader.readLine()) != null;) {
                    if (consoleProbe && line.endsWith("Starting minecraft server version 1.21.11")) compatible = true;
                    if (compatible && line.contains("Done (") && line.contains("For help,")) ready = true;
                    log.accept(line);
                }
            } catch (IOException ignored) {
                // A closed pipe cannot be used for further probes.
            } finally {
                requestStop();
            }
        }

        private void writeInput() {
            try (var writer = process.outputWriter(StandardCharsets.UTF_8)) {
                while (process.isAlive()) {
                    String line = outbox.poll(1, TimeUnit.SECONDS);
                    if (line == null) continue;
                    if (stopping.get()) line = "stop";
                    writer.write(line);
                    writer.newLine();
                    writer.flush();
                    if ("stop".equals(line)) break;
                }
            } catch (IOException ignored) {
                requestStop();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                requestStop();
            }
        }

        private boolean waitFor(int seconds) {
            try {
                return process.waitFor(seconds, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return !process.isAlive();
            }
        }

        @Override public boolean readyForLogin() { return ready && !stopping.get() && process.isAlive(); }
        @Override public CompletionStage<?> termination() { return exited.minimalCompletionStage(); }

        @Override public void requestStop() {
            if (!stopping.compareAndSet(false, true) || !process.isAlive()) return;
            outbox.clear();
            outbox.offer("stop");
            Thread.ofVirtual().name("Oleland dedicated stop deadline").start(() -> {
                if (!waitFor(15)) process.destroy();
                if (!waitFor(5)) process.destroyForcibly();
            });
        }

        public boolean queryGameTime() { return readyForLogin() && outbox.offer("time query gametime"); }

        @Override public boolean control(TickCommand command) {
            if (!readyForLogin()) return false;
            return outbox.offer(switch (command.kind()) {
                case PAUSE -> "tick freeze";
                case RESUME -> "tick unfreeze";
                case STEP -> "tick freeze\ntick step " + command.value();
                case RATE -> "tick rate " + command.value();
            });
        }
    }
}
