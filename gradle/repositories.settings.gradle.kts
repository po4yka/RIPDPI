dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        val mavenCentralMirror = "https://maven-central.storage-download.googleapis.com/maven2/"
        val onGitHubActions = providers.environmentVariable("GITHUB_ACTIONS").orNull == "true"
        google()
        if (onGitHubActions) {
            maven {
                name = "MavenCentralMirror"
                url = uri(mavenCentralMirror)
            }
        }
        mavenCentral()
        if (!onGitHubActions) {
            exclusiveContent {
                forRepository {
                    maven {
                        name = "RobolectricArtifactsMirror"
                        url = uri(mavenCentralMirror)
                    }
                }
                filter {
                    includeModule("org.robolectric", "android-all-instrumented")
                    includeModule("org.robolectric", "nativeruntime-dist-compat")
                }
            }
        }
    }
}
