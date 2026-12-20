pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

includeBuild("..")
apply(from = "gradle/repositories.settings.gradle.kts")
apply(from = "gradle/native-archives.settings.gradle.kts")
rootProject.name = "engine-consumer"
