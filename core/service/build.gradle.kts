import com.android.build.api.dsl.LibraryExtension
import com.poyka.ripdpi.buildlogic.SharedPriorsBuildProperty
import com.poyka.ripdpi.buildlogic.SharedPriorsKey
import java.util.Properties

plugins {
    id("ripdpi.android.coverage")
    id("ripdpi.android.library")
    id("ripdpi.android.hilt")
    id("ripdpi.android.quality")
    id("ripdpi.android.serialization")
}

val localProps =
    Properties().apply {
        rootProject
            .file("local.properties")
            .takeIf { it.exists() }
            ?.inputStream()
            ?.use(::load)
    }

fun localOrEnv(
    propKey: String,
    envKey: String,
): String? = localProps.getProperty(propKey) ?: providers.environmentVariable(envKey).orNull

fun buildConfigString(value: String?): String =
    "\"" +
        value
            .orEmpty()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"") +
        "\""

val masquePrivacyPassProviderUrl =
    localOrEnv(
        "masque.privacyPassProviderUrl",
        "RIPDPI_MASQUE_PRIVACY_PASS_PROVIDER_URL",
    )
val masquePrivacyPassProviderAuthToken =
    localOrEnv(
        "masque.privacyPassProviderAuthToken",
        "RIPDPI_MASQUE_PRIVACY_PASS_PROVIDER_AUTH_TOKEN",
    )
val sharedPriorsManifestUrl =
    SharedPriorsBuildProperty
        .resolve(project, "sharedPriors.manifestUrl", "RIPDPI_SHARED_PRIORS_MANIFEST_URL")
        .get()
val sharedPriorsPriorsUrl =
    SharedPriorsBuildProperty
        .resolve(project, "sharedPriors.priorsUrl", "RIPDPI_SHARED_PRIORS_PRIORS_URL")
        .get()
// Same resolver as the rust-native convention plugin: native and BuildConfig cannot disagree.
val sharedPriorsPublicKeyConfigured = SharedPriorsKey.resolve(project).get().isNotEmpty()

val relayTransportDescriptors =
    rootProject.layout.projectDirectory
        .dir(providers.gradleProperty("ripdpi.nativeNetworkWorkspaceDir").get())
        .file("contract-fixtures/relay_transport_descriptors.json")

tasks.withType<Test>().configureEach {
    inputs.file(relayTransportDescriptors).withPathSensitivity(PathSensitivity.NONE)
    systemProperty("ripdpi.relayTransportDescriptors", relayTransportDescriptors.asFile.path)
}

extensions.configure<LibraryExtension> {
    namespace = "com.poyka.ripdpi.core.service"

    flavorDimensions += "runtimeEdition"
    productFlavors {
        create("standard") { dimension = "runtimeEdition" }
        create("extended") { dimension = "runtimeEdition" }
    }

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        buildConfigField(
            "String",
            "MASQUE_PRIVACY_PASS_PROVIDER_URL",
            buildConfigString(masquePrivacyPassProviderUrl),
        )
        buildConfigField(
            "String",
            "MASQUE_PRIVACY_PASS_PROVIDER_AUTH_TOKEN",
            buildConfigString(masquePrivacyPassProviderAuthToken),
        )
        buildConfigField(
            "String",
            "SHARED_PRIORS_MANIFEST_URL",
            buildConfigString(sharedPriorsManifestUrl),
        )
        buildConfigField(
            "String",
            "SHARED_PRIORS_PRIORS_URL",
            buildConfigString(sharedPriorsPriorsUrl),
        )
        buildConfigField(
            "boolean",
            "SHARED_PRIORS_PUBLIC_KEY_CONFIGURED",
            sharedPriorsPublicKeyConfigured.toString(),
        )
    }

    testFixtures {
        enable = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":core:engine"))
    implementation(project(":core:engine-api"))
    implementation(project(":core:pcap-export"))
    implementation(project(":core:data"))
    implementation(project(":core:diagnostics-data"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kermit)
    implementation(libs.okhttp)
    implementation(libs.okhttp.coroutines)
    implementation(libs.retrofit)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.security.crypto)
    implementation(libs.tink.android)
    ksp(libs.androidx.hilt.compiler)

    testFixturesImplementation(project(":core:engine"))
    testFixturesImplementation(project(":core:engine-api"))
    testFixturesApi(project(":core:data"))
    testFixturesApi(libs.kotlinx.coroutines.core)
    testFixturesImplementation(libs.okhttp)
    testFixturesImplementation(libs.okhttp.tls)
    testImplementation(testFixtures(project(":core:data")))
    testImplementation(testFixtures(project(":core:data:settings")))
    testImplementation(testFixtures(project(":core:data:runtime-state")))

    testImplementation(libs.bundles.unit.test)
    testImplementation(testFixtures(project(":core:engine-api")))
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
}
