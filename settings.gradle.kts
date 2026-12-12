pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.fabricmc.net/")
        maven("https://maven.kikugie.dev/releases") { name = "KikuGie Releases" }
        maven("https://maven.kikugie.dev/snapshots") { name = "KikuGie Snapshots" }
    }
}

plugins {
    // Multi-version management: one source tree, one node per Minecraft version under versions/.
    id("dev.kikugie.stonecutter") version "0.10.1"

    // Applies the right Fabric Loom variant for each node (obfuscated before 26.1, unobfuscated from 26.1 on).
    id("dev.kikugie.loom-back-compat") version "0.4.3"

    // Downloads a JDK toolchain only when no suitable one is installed locally.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

stonecutter {
    create(rootProject) {
        versions("1.21.11", "26.2", "26.3")

        // The version whose sources are committed in src/. Only develop and commit while it is the active version.
        vcsVersion = "1.21.11"
    }
}

rootProject.name = "oleland"
