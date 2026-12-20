import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.provider.Property
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.api.tasks.testing.Test
import java.io.File

plugins {
    id("ripdpi.android.coverage")
    id("ripdpi.android.library")
    id("ripdpi.android.hilt")
    id("ripdpi.android.quality")
    id("ripdpi.android.serialization")
}

// Real libXray is required for packaging. Native-less validation may compile the explicit stub.
// Source-patched AARs live in an ignored producer directory and are verified before use.
val xrayArtifactDir =
    providers
        .gradleProperty("ripdpi.prebuiltXrayAarDir")
        .map(::File)
        .orElse(
            rootProject.layout.projectDirectory
                .dir("native/xray/artifacts")
                .asFile,
        )

val xrayAarFile = xrayArtifactDir.get().resolve("libxray.aar")
val hasXrayAar =
    providers
        .of(XrayAarPresenceValueSource::class.java) {
            parameters.aarPath.set(xrayAarFile.absolutePath)
        }.get()
val linkXrayOptIn =
    providers
        .gradleProperty("ripdpi.linkXray")
        .orNull
        ?.toBooleanStrictOrNull()
        ?: false
// The stub is allowed when the AAR is absent and libXray is not required. Required defaults to
// true on CI and can be forced with -Pripdpi.requireLibXray=true. Release verification is always strict.
val nativeLessValidation = providers.gradleProperty("ripdpi.skipNativeBuild").orNull == "true"
val requireLibXray =
    providers.gradleProperty("ripdpi.requireLibXray").orNull?.toBooleanStrictOrNull()
        ?: !providers.environmentVariable("CI").orNull.isNullOrBlank()
val linkXray = hasXrayAar || linkXrayOptIn || !(nativeLessValidation || !requireLibXray)
if (!linkXray && !requireLibXray) {
    logger.warn(
        "WARNING: libXray AAR not found at ${xrayAarFile.path}; building with the Xray stub. " +
            "Xray-provider features are unavailable. Run scripts/native/build-libxray.sh to enable them.",
    )
}

// Config-cache-correct AAR presence check. A raw File.isFile() at configuration
// time is NOT tracked by the configuration cache, so a cached linking decision
// could go stale when the gitignored artifact appears/disappears between builds.
// A ValueSource is re-evaluated every build, so toggling the artifact invalidates
// the cache and re-selects the correct source set.
abstract class XrayAarPresenceValueSource : ValueSource<Boolean, XrayAarPresenceValueSource.Params> {
    interface Params : ValueSourceParameters {
        val aarPath: Property<String>
    }

    override fun obtain(): Boolean = File(parameters.aarPath.get()).isFile
}

extensions.configure<LibraryExtension> {
    namespace = "com.poyka.ripdpi.core.engine"

    flavorDimensions += "runtimeEdition"
    productFlavors {
        create("standard") { dimension = "runtimeEdition" }
        create("extended") { dimension = "runtimeEdition" }
    }

    buildFeatures {
        buildConfig = true
    }

    // Exactly ONE of xrayLinked / xrayStub is added to `main`, so the FQN
    // com.poyka.ripdpi.core.XrayNativeBridgeLibXrayImpl is defined once. The
    // engine-api throwing stub was removed in the same change to avoid a
    // duplicate-FQN collision.
    if (linkXray) {
        sourceSets
            .getByName("main")
            .kotlin.directories
            .add("src/xrayLinked/kotlin")
        // The verified artifact carries the notices of the Go modules linked into libXray.
        sourceSets
            .getByName("main")
            .assets.directories
            .add(xrayArtifactDir.get().resolve("assets").path)
        // Gated unit tests for the real impl's pure logic (CallResponse parsing,
        // protect adapter). They need libXray.DialerController on the unit-test
        // classpath but must NEVER classload libXray.LibXray (gojni). AGP's
        // built-in Kotlin compiles unit tests from the `test` source set's
        // kotlin directories.
        sourceSets
            .getByName("test")
            .kotlin.directories
            .add("src/testXrayLinked/kotlin")
    } else {
        sourceSets
            .getByName("main")
            .kotlin.directories
            .add("src/xrayStub/kotlin")
        sourceSets
            .getByName("test")
            .kotlin.directories
            .add("src/testXrayStub/kotlin")
    }
}

val packagedXrayAbis =
    extensions
        .getByType<LibraryExtension>()
        .defaultConfig.ndk.abiFilters
        .sorted()
        .joinToString(",")

fun registerXrayVerifier(
    taskName: String,
    release: Boolean,
) = tasks.register<Exec>(taskName) {
    group = "verification"
    description = "Verifies linked Xray API, ELF and content-bound source/build provenance."
    val verifyScript =
        rootProject.layout.projectDirectory
            .file("scripts/native/verify-libxray-artifacts.sh")
            .asFile
    inputs.files(
        verifyScript,
        rootProject.file("scripts/native/libxray_artifacts.py"),
        rootProject.file("scripts/native/build-libxray.sh"),
        rootProject.file("gradle.properties"),
        rootProject.file("gradle/libs.versions.toml"),
    )
    inputs.dir(rootProject.file("native/xray/patches"))
    inputs.dir(xrayArtifactDir).optional(true).withPropertyName("xrayArtifactDir")
    inputs.property("linkXray", linkXray)
    inputs.property("selectedAbis", packagedXrayAbis)
    inputs.property("release", release)
    // Debug packaging may use the stub only when libXray is not required; release never may.
    val strict = release || requireLibXray
    val linked = linkXray
    onlyIf { linked || strict }
    doFirst {
        check(inputs.properties["linkXray"] == true) { "APK/AAB packaging requires the real libXray runtime" }
    }
    environment("RIPDPI_XRAY_AAR_DIR", xrayArtifactDir.get().absolutePath)
    commandLine("bash", verifyScript.absolutePath)
    if (release) args("--release") else args("--abis", packagedXrayAbis)
}

registerXrayVerifier("verifyLibXrayArtifacts", release = false)
registerXrayVerifier("verifyLibXrayReleaseArtifacts", release = true)

if (providers.gradleProperty("ripdpi.exportRelayWire").orNull == "true") {
    tasks.withType<Test>().configureEach {
        outputs.file(layout.buildDirectory.file("reports/relay-native-wire.json"))
    }
}

if (findProject(":core:engine-native") != null) {
    dependencies { runtimeOnly(project(":core:engine-native")) }
} else {
    extensions.configure<LibraryAndroidComponentsExtension> {
        onVariants(selector().all()) { variant ->
            val edition = variant.productFlavors.toMap().getValue("runtimeEdition")
            val archive = "com.poyka.ripdpi:engine-native:$edition-${variant.buildType}@aar"
            dependencies.add("${variant.name}RuntimeOnly", archive)
            if (variant.buildType == "release") {
                val preBuild = "pre${variant.name.replaceFirstChar { it.uppercase() }}Build"
                tasks.matching { it.name == preBuild }.configureEach {
                    dependsOn("verifyLibXrayReleaseArtifacts")
                }
            }
        }
    }
}

dependencies {
    api(project(":core:engine-api"))
    implementation(project(":core:data:catalog"))
    implementation(project(":core:data:runtime-state"))
    implementation(project(":core:data:settings"))
    implementation(libs.androidx.datastore)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kermit)

    testImplementation(libs.bundles.unit.test)
    testImplementation(testFixtures(project(":core:engine-api")))

    // When linking is ON, put the gomobile AAR on both the main and unit-test
    // classpaths. AGP unpacks the .aar: classes.jar onto the classpath and merges
    // jni/<abi>/*.so into consumers. testImplementation exposes the pure
    // libXray.DialerController interface to the gated tests (which never touch
    // libXray.LibXray). When OFF, neither is added so offline builds need no AAR.
    if (linkXray) {
        implementation(files(xrayAarFile))
        testImplementation(files(xrayAarFile))
    }
}

// Attach the verification gate to the build ONLY when linking. A missing /
// drifted / oversized / incomplete artifact then FAILS THE BUILD via preBuild.
// With -Pripdpi.linkXray=true but no artifact, the verify script exits non-zero
// and the build fails (intended hard error). Offline (linking OFF) leaves the
// gate detached so native-less builds keep working.
if (linkXray) {
    tasks.named("preBuild") {
        dependsOn("verifyLibXrayArtifacts")
    }
}
