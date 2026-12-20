val nativeArchives = providers.gradleProperty("ripdpi.nativeAarDir")

dependencyResolutionManagement.repositories {
    exclusiveContent {
        forRepository {
            ivy {
                name = "RIPDPINative"
                url = file(nativeArchives.orNull ?: "native/aar").toURI()
                patternLayout { artifact("[artifact]-[revision].[ext]") }
                metadataSources { artifact() }
            }
        }
        filter { includeModule("com.poyka.ripdpi", "engine-native") }
    }
}
