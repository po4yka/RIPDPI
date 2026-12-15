pluginManagement {
    repositories {
        if (providers.environmentVariable("GITHUB_ACTIONS").orNull == "true") {
            maven {
                name = "MavenCentralMirror"
                url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            }
        }
        mavenCentral()
        exclusiveContent {
            forRepositories(gradlePluginPortal())
            filter {
                includeGroup("org.gradle.kotlin.kotlin-dsl")
                includeModule("org.gradle.kotlin", "gradle-kotlin-dsl-plugins")
            }
        }
    }
}

dependencyResolutionManagement {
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
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"
include(":convention")
