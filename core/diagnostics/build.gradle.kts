import com.android.build.api.dsl.LibraryExtension

plugins {
    id("ripdpi.diagnostics.catalog")
    id("ripdpi.android.coverage")
    id("ripdpi.android.library")
    id("ripdpi.android.hilt")
    id("ripdpi.android.quality")
    id("ripdpi.android.serialization")
}

abstract class PackageBlockpageCatalog : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val catalog: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun copyCatalog() {
        val destination = outputDirectory.file("ripdpi/blockpage_fingerprints.csv").get().asFile
        catalog.get().asFile.copyTo(destination, overwrite = true)
    }
}

val blockpageCatalog =
    tasks.register<PackageBlockpageCatalog>("packageBlockpageCatalog") {
        catalog.set(
            rootProject.layout.projectDirectory
                .dir(providers.gradleProperty("ripdpi.nativeNetworkWorkspaceDir").get())
                .file("crates/foundation/ripdpi-failure-classifier/blockpage_fingerprints.csv"),
        )
    }

androidComponents.onVariants { variant ->
    variant.sources.resources?.addGeneratedSourceDirectory(blockpageCatalog, PackageBlockpageCatalog::outputDirectory)
}

extensions.configure<LibraryExtension> {
    namespace = "com.poyka.ripdpi.core.diagnostics"
    flavorDimensions += "runtimeEdition"
    productFlavors {
        create("standard") { dimension = "runtimeEdition" }
        create("extended") { dimension = "runtimeEdition" }
    }

    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation(project(":core:data"))
    implementation(project(":core:detection"))
    implementation(project(":core:diagnostics-data"))
    implementation(project(":core:engine"))
    implementation(project(":core:engine-api"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kermit)
    implementation(libs.okhttp)
    implementation(libs.okhttp.coroutines)
    implementation(libs.brotli.dec)
    implementation(libs.zstd.jni)

    testImplementation(libs.bundles.unit.test)
    testImplementation(testFixtures(project(":core:engine-api")))
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
}
