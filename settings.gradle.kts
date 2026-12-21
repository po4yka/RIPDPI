pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        if (providers.environmentVariable("GITHUB_ACTIONS").orNull == "true") {
            maven {
                name = "MavenCentralMirror"
                url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
    // Since 0.14 only the settings plugin makes every project contribute its module edges.
    id("dev.iurysouza.modulegraph.settings") version "0.16.0"
}

apply(from = "gradle/repositories.settings.gradle.kts")

val androidLibraries = file(providers.gradleProperty("ripdpi.androidLibrariesDir").get())
val networkWorkspace = file(providers.gradleProperty("ripdpi.nativeNetworkWorkspaceDir").get())
check(androidLibraries.resolve("gradle.properties").isFile && networkWorkspace.resolve("Cargo.toml").isFile) {
    "Run `just setup` to initialize the pinned Android and Rust dependencies."
}

rootProject.name = "RipDpi"
include(":app")
include(":core:data")
include(":core:diagnostics")
include(":core:diagnostics-data")
include(":core:detection")
include(":core:engine-native")
include(":core:pcap-export")
include(":core:service")
include(":quality:detekt-rules")
include(":xray-protos")
include(":baselineprofile")
include(":testing:socket-bind-probe")
include(":testing:awg-interop")

listOf(
    ":core:data:catalog",
    ":core:data:model",
    ":core:data:runtime-state",
    ":core:data:settings",
    ":core:engine",
    ":core:engine-api",
    ":core:engine-model",
).forEach { path ->
    include(path)
    project(path).projectDir = androidLibraries.resolve(path.removePrefix(":").replace(':', '/'))
}
