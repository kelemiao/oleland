
plugins {
    id("com.gradleup.shadow") version "9.6.1"
    // Picks net.fabricmc.fabric-loom-remap for obfuscated Minecraft (< 26.1) and net.fabricmc.fabric-loom
    // for unobfuscated Minecraft (>= 26.1), and aliases mod* configurations for the latter.
    id("dev.kikugie.loom-back-compat")
}

// DO NOT set group = ...! It is managed from mod.group in stonecutter.properties.toml.
version = "${sc.properties["mod.version"]}+${sc.current.version}"
base.archivesName = sc.properties["mod.id"]

// Self-test wiring. `selftest/java` is compiled into the dev mod, and its client entrypoint is added,
// only when Gradle is started with -Poleland.selftest=<scenario>. Release jars never contain it.
// See selftest/README.md.
val selftest = providers.gradleProperty("oleland.selftest")
// Optional random id from the launcher, put on the game JVM's command line so that the launcher can
// recognise the game process it started.
val selftestRunId = providers.gradleProperty("oleland.selftestRunId")
val selftestPlayer = "OlelandSelfTest"

val requiredJava: JavaVersion = when {
    sc.current.parsed >= "26.1" -> JavaVersion.VERSION_25
    else -> JavaVersion.VERSION_21
}

repositories {
    /**
     * Restricts dependency search of the given [groups] to the [maven URL][url], improving setup speed.
     */
    fun strictMaven(url: String, alias: String, vararg groups: String) = exclusiveContent {
        forRepository { maven(url) { name = alias } }
        filter { groups.forEach(::includeGroup) }
    }
    strictMaven("https://api.modrinth.com/maven", "Modrinth", "maven.modrinth")
    mavenCentral()
}

// Scope the text engine to Oleland. No changes to Minecraft's fonts or other mods' Modern UI.
val textEngine = configurations.create("textEngine")
configurations.implementation { extendsFrom(textEngine) }

dependencies {
    textEngine("dev.icyllis:modernui-core:3.13.0") { isTransitive = false }
    textEngine("dev.icyllis:arc3d-core:2026.2.0") { isTransitive = false }
    textEngine("dev.icyllis:arc3d-sketch:2026.2.0") { isTransitive = false }
    minecraft("com.mojang:minecraft:${sc.current.version}")
    // Mojang names everywhere; a no-op on unobfuscated versions.
    loomx.applyMojangMappings()

    // `modImplementation` works on both Loom variants.
    modImplementation("net.fabricmc:fabric-loader:${sc.properties["deps.fabric_loader"]}")

    // The whole Fabric API, as players install it, not single modules: its other modules mix into the
    // very things the sandbox kernel swaps (levels, entities, rendering), so the development client
    // should have all of them.
    modImplementation("net.fabricmc.fabric-api:fabric-api:${sc.properties["deps.fabric_api"]}")

    // ModMenu is optional at run time (listed under "suggests"); its API is needed only to compile
    // the entrypoint that adds Oleland's settings screen to ModMenu's mod list.
    modCompileOnly("maven.modrinth:modmenu:${sc.properties["deps.modmenu"]}")

    // Carpet is only a development and self-test dependency: it stands in for a player who has
    // installed Carpet themselves. It is deliberately NOT included in Oleland's jar.
    // The installed Carpet attaches itself to the sandbox's IntegratedServer exactly as it does to
    // a singleplayer world.
    modImplementation("maven.modrinth:carpet:${sc.properties["deps.carpet"]}")
}

loom {
    fabricModJsonPath = rootProject.file("src/main/resources/fabric.mod.json")

    runConfigs.all {
        preferGradleTask = true
        generateRunConfig = true
        runDirectory = rootProject.file(if (selftest.isPresent) "run-selftest/client" else "run")
        if (selftest.isPresent) programArguments.addAll("--username", selftestPlayer)
        if (selftest.isPresent && providers.gradleProperty("olelandLogicProbe").orNull == "1") {
            jvmArguments.add("-Doleland.serverLogic=oleland")
        }
        if (selftestRunId.isPresent) {
            require(selftestRunId.get().matches(Regex("[0-9a-f]{32}"))) { "oleland.selftestRunId must be 32 hex digits" }
            jvmArguments.add("-Doleland.selftest.runId=${selftestRunId.get()}")
        }
    }
}

if (selftest.isPresent) {
    // Written for the active Minecraft version only, so it bypasses the Stonecutter preprocessor.
    sourceSets.main { java.srcDir(rootProject.file("selftest/java")) }
}

// Actual owned-process and cancellation lifecycle proof. Only synthetic JDK children,
// no Minecraft world or network connection. Every run gets its own fresh directory.
if (selftest.isPresent && sc.current.version == "1.21.11") {
    val lifecycleProofId = providers.gradleProperty("oleland.lifecycleProofId")
    tasks.register<JavaExec>("nativeLifecycleProof") {
        group = "verification"
        description = "Exercise actual owned JDK process retirement and physical preparation."
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("io.github.kelemiao.oleland.kernel.execution.LifecycleRetirementTest")
        javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
        val proofDir = layout.buildDirectory.dir(lifecycleProofId.map { id ->
            require(id.matches(Regex("[0-9a-f]{32}"))) { "oleland.lifecycleProofId must be 32 hex digits" }
            "native-lifecycle-proof/$id"
        })
        workingDir(proofDir)
        doFirst {
            val dir = proofDir.get().asFile
            require(!dir.exists() && dir.mkdirs()) { "Native lifecycle proof directory must be fresh" }
        }
        jvmArgs("-Xms128m", "-Xmx512m", "-XX:ActiveProcessorCount=2")
    }
}
// Independent native snapshot component test. No client window or server connection.
if (selftest.isPresent && sc.current.version == "1.21.11") {
    tasks.register<JavaExec>("nativeSnapshotProof") {
        group = "verification"
        description = "Check native immutable snapshot isolation and compare section capture allocation."
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("io.github.kelemiao.oleland.snapshot.NativeSnapshotProof")
        val proofDir = layout.buildDirectory.dir("native-snapshot-component")
        workingDir(proofDir)
        doFirst { proofDir.get().asFile.mkdirs() }
        jvmArgs("-Xms128m", "-Xmx512m", "-XX:ActiveProcessorCount=2")
    }
}

java {
    withSourcesJar()
    sourceCompatibility = requiredJava
    targetCompatibility = requiredJava

    toolchain {
        languageVersion = JavaLanguageVersion.of(requiredJava.majorVersion)
    }
}

tasks {
    val bundled = named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
        configurations = listOf(textEngine)
        destinationDirectory.set(layout.buildDirectory.dir("shadow"))
        archiveClassifier.set("ui")
        relocate("icyllis.modernui", "io.github.kelemiao.oleland.libs.modernui")
        relocate("icyllis.arc3d", "io.github.kelemiao.oleland.libs.arc3d")
    }
    if (sc.current.parsed < "26.1") {
        named<net.fabricmc.loom.task.RemapJarTask>("remapJar") {
            inputFile.set(bundled.flatMap { it.archiveFile })
        }
    }

    processResources {
        // These flattened artwork masters are retained in Git and the sources artifact.
        // FieldCanvas draws the animated numbered layers; exit-dark, the one still-used
        // flat texture, is deliberately retained. No wildcard or source-set deletion.
        val fieldMasters = listOf(
            "aperture", "exit-light", "plate-guard", "plate-sandbox", "plate-sync",
            "settings-dark", "settings-light", "sync-dark", "sync-light", "trace-dark", "trace-light"
        )
        exclude(fieldMasters.flatMap { master ->
            listOf("assets/oleland/textures/gui/field/${master}.png",
                "assets/oleland/textures/gui/field/${master}.png.mcmeta")
        })

        fun MutableMap<String, String>.register(key: String, value: String) {
            inputs.property(key, value)
            set(key, value)
        }

        val props = buildMap {
            register("id", sc.properties["mod.id"])
            register("name", sc.properties["mod.name"])
            register("version", sc.properties["mod.version"])
            register("minecraft", sc.properties["mod.mc_compat"])
            register("loader", Regex("\\d+\\.\\d+").find(sc.properties["deps.fabric_loader"])!!.value)
            register("java_major", requiredJava.majorVersion)
        }

        // Locals only inside the copy actions below: anything reaching back into the script breaks the
        // configuration cache.
        val mainEntrypoint = "io.github.kelemiao.oleland.OlelandClient"
        val harnessEntrypoint = "io.github.kelemiao.oleland.selftest.SelfTest"
        val selftestEnabled = selftest.isPresent

        // Self-test builds add the harness entrypoint next to the real one. The source file must stay valid
        // JSON because Loom reads it, so the entrypoint can only be added here, while copying.
        if (selftestEnabled) inputs.property("selftest_entrypoint", harnessEntrypoint)

        filesMatching("fabric.mod.json") {
            expand(props)

            if (selftestEnabled) {
                filter { line ->
                    if (line.contains("\"entrypoints\"")) {
                        line + "\n    \"oleland_server_logic\": [\"io.github.kelemiao.oleland.selftest.LogicProbe\"],"
                    } else if (line.contains("\"$mainEntrypoint\"")) {
                        line.replace("\"$mainEntrypoint\"", "\"$mainEntrypoint\",\n      \"$harnessEntrypoint\"")
                    } else {
                        line
                    }
                }
            }
        }

        val mixinJava = "JAVA_${requiredJava.majorVersion}"
        filesMatching("*.mixins.json") { expand("java" to mixinJava) }
    }

    // Ships the licence and the third-party notices inside every jar.
    withType<Jar> {
        val name = sc.properties["mod.id"]
        inputs.property("mod_id", name)
        from("../../LICENSE") { rename { "$it-$name" } }
        from("../../THIRD_PARTY_NOTICES.md") { rename { "$it-$name" } }
    }

    // Builds only this node's jar and copies it to build/libs/<mod version>/ at the repository root.
    // Run it per node:  gradlew :<minecraft>:buildAndCollect
    register<Copy>("buildAndCollect") {
        group = "build"
        description = "Builds mod jars and copies results to `build/libs/{mod version}/`"

        inputs.property("version", sc.properties["mod.version"])
        from(loomx.modJar.flatMap { it.archiveFile }, loomx.modSourcesJar.flatMap { it.archiveFile })
        into(rootProject.layout.buildDirectory.file("libs/${sc.properties["mod.version"]}"))
    }

}

// The sandbox server is a separate Fabric target. Its classpath never includes a client jar,
// the UI engine, the client mixins, or any self-test entrypoint.
if (sc.current.version == "1.21.11") {
    val bridgeVersion = sc.properties["mod.version"]
    val gameClasspath = sourceSets.main.get().compileClasspath
    val compiler = javaToolchains.compilerFor { languageVersion.set(JavaLanguageVersion.of(21)) }
    val protocolSources = rootProject.fileTree("src/main/java/io/github/kelemiao/oleland/kernel/execution") {
        include("ClockBridge.java", "ChunkBatch.java", "ChunkSnapshot.java", "PlayerSnapshot.java", "FrozenSession.java", "WorldContext.java", "TickCommand.java", "SignalTrace.java")
    }
    val serverClasses = tasks.register<JavaCompile>("compileFabricBridge") {
        javaCompiler.set(compiler)
        options.encoding = "UTF-8"
        options.release.set(21)
        source(rootProject.file("bridge/src/main/java"), protocolSources, rootProject.file("src/main/java/io/github/kelemiao/oleland/kernel/nativeplay/NativeNamedRandomPhase.java"), rootProject.file("src/main/java/io/github/kelemiao/oleland/kernel/nativeplay/NativePhaseWire.java"), rootProject.file("src/main/java/io/github/kelemiao/oleland/kernel/nativeplay/NativeRailPhase.java"), rootProject.file("src/main/java/io/github/kelemiao/oleland/kernel/nativeplay/NativeScheduledPhase.java"), rootProject.file("src/main/java/io/github/kelemiao/oleland/kernel/nativeplay/NativePlayerData.java"), rootProject.file("src/main/java/io/github/kelemiao/oleland/kernel/nativeplay/NativeWorldContext.java"), rootProject.file("src/main/java/io/github/kelemiao/oleland/kernel/nativeplay/NativeWeatherAccess.java"))
        classpath = gameClasspath
        destinationDirectory.set(layout.buildDirectory.dir("classes/bridge"))
    }
    val fixtureClasses = tasks.register<JavaCompile>("compileBridgeFixture") {
        javaCompiler.set(compiler)
        options.encoding = "UTF-8"
        options.release.set(21)
        source(rootProject.file("bridge/src/fixture/java"))
        classpath = gameClasspath + files(serverClasses.flatMap { it.destinationDirectory })
        destinationDirectory.set(layout.buildDirectory.dir("classes/bridgeFixture"))
    }
    fun bridgeJar(task: String, baseName: String, source: String, classes: TaskProvider<JavaCompile>) {
        val namedJar = tasks.register<Jar>("${task}Dev") {
            archiveBaseName.set(baseName)
            archiveClassifier.set("dev")
            destinationDirectory.set(layout.buildDirectory.dir("bridge"))
            from(classes.flatMap { it.destinationDirectory })
            from(rootProject.file("bridge/src/$source/resources")) {
                filesMatching("fabric.mod.json") { expand(mapOf("version" to bridgeVersion)) }
            }
        }
        tasks.register<net.fabricmc.loom.task.RemapJarTask>(task) {
            group = "build"
            inputFile.set(namedJar.flatMap { it.archiveFile })
            archiveBaseName.set(baseName)
            archiveClassifier.set("")
            addNestedDependencies.set(false)
            classpath.from(gameClasspath)
            if (source == "fixture") {
                classpath.from(serverClasses.flatMap { it.destinationDirectory })
                destinationDirectory.set(layout.buildDirectory.dir("bridge-test"))
            } else {
                destinationDirectory.set(rootProject.layout.buildDirectory.dir("libs/$bridgeVersion/bridge"))
            }
        }
    }
    bridgeJar("fabricBridge", "oleland-fabric-bridge", "main", serverClasses)
    bridgeJar("bridgeFixture", "oleland-bridge-fixture", "fixture", fixtureClasses)
}
