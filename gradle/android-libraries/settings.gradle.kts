pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

apply(from = "gradle/repositories.settings.gradle.kts")
apply(from = "gradle/native-archives.settings.gradle.kts")

rootProject.name = "ripdpi-android-libraries"
include(":core:engine", ":core:engine-api")
include(":core:data:model", ":core:data:settings", ":core:data:catalog", ":core:data:runtime-state")
include(":quality:detekt-rules")
