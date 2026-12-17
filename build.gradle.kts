import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask

@UntrackedTask(because = "Rewrites Loom's included Carpet jar in place before the release jar is remapped")
abstract class PatchIncludedCarpet : DefaultTask() {
    @get:Input
    abstract val carpetVersion: Property<String>

    @get:Internal
    abstract val buildDirectory: DirectoryProperty

    @TaskAction
    fun patch() {
        val jar = buildDirectory.file("processIncludeJars/carpet-${carpetVersion.get()}.jar").get().asFile
        if (!jar.isFile) {
            return
        }
        val temporary = File(jar.parentFile, "${jar.name}.tmp")
        ZipFile(jar).use { input ->
            ZipOutputStream(temporary.outputStream()).use { output ->
                var markerFound = false
                for (entry in input.entries()) {
                    if (entry.name == "oleland/carpet-compat.marker") {
                        markerFound = true
                    }
                    var bytes = input.getInputStream(entry).use { it.readAllBytes() }
                    if (entry.name == "carpet.mixins.json") {
                        val original = String(bytes, Charsets.UTF_8)
                        bytes = original
                                .replace(Regex("(?m)^\\s*\"StructureBlockEntity_limitsMixin\",?\\s*\\r?\\n"), "")
                                .toByteArray(Charsets.UTF_8)
                    }
                    val copied = ZipEntry(entry.name)
                    if (entry.time >= 0) {
                        copied.time = entry.time
                    }
                    output.putNextEntry(copied)
                    output.write(bytes)
                    output.closeEntry()
                }
                if (!markerFound) {
                    output.putNextEntry(ZipEntry("oleland/carpet-compat.marker"))
                    output.write(byteArrayOf(49))
                    output.closeEntry()
                }
            }
        }
        Files.move(temporary.toPath(), jar.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

plugins {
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
}

dependencies {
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

    // Carpet is embedded so the sandbox server has the complete singleplayer Carpet command and rule
    // set even when the player is connected to a server that does not have Carpet installed.
    modImplementation("maven.modrinth:carpet:${sc.properties["deps.carpet"]}")
    include("maven.modrinth:carpet:${sc.properties["deps.carpet"]}")
}

val includedCarpetVersion = sc.properties["deps.carpet"]
val patchIncludedCarpet = tasks.register<PatchIncludedCarpet>("patchIncludedCarpet") {
    dependsOn(tasks.matching { it.name == "processIncludeJars" })
    carpetVersion.set(includedCarpetVersion)
    buildDirectory.set(layout.buildDirectory)
}

loom {
    fabricModJsonPath = rootProject.file("src/main/resources/fabric.mod.json")

    runConfigs.all {
        preferGradleTask = true
        generateRunConfig = true
        runDirectory = rootProject.file(if (selftest.isPresent) "run-selftest/client" else "run")
        if (selftest.isPresent) programArguments.addAll("--username", selftestPlayer)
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

java {
    withSourcesJar()
    sourceCompatibility = requiredJava
    targetCompatibility = requiredJava

    toolchain {
        languageVersion = JavaLanguageVersion.of(requiredJava.majorVersion)
    }
}

tasks {
    processResources {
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
                    if (line.contains("\"$mainEntrypoint\"")) {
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

    matching { it.name == "remapJar" }.configureEach {
        dependsOn(patchIncludedCarpet)
    }
}
