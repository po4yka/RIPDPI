import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import javax.inject.Inject

plugins {
    id("ripdpi.android.coverage")
    id("ripdpi.android.library")
    id("ripdpi.android.quality")
    id("ripdpi.android.rust-native")
}

extensions.configure<LibraryExtension> {
    namespace = "com.poyka.ripdpi.core.enginenative"

    flavorDimensions += "runtimeEdition"
    productFlavors {
        create("standard") { dimension = "runtimeEdition" }
        create("extended") { dimension = "runtimeEdition" }
    }

    val strategyAssets = rootProject.file("native/rust/crates/dpi/ripdpi-strategy-config/assets")
    sourceSets["main"].assets.directories.add(strategyAssets.resolve("shared").absolutePath)
    sourceSets["standard"].assets.directories.add(strategyAssets.resolve("standard").absolutePath)
    sourceSets["extended"].assets.directories.add(strategyAssets.resolve("extended").absolutePath)
}

object RustNotices {
    const val FILE = "rust-crates.json"
}

abstract class GenerateRustNoticesTask
    @Inject
    constructor(
        private val execOperations: ExecOperations,
    ) : DefaultTask() {
        @get:InputFile
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val cargoLock: RegularFileProperty

        @get:InputFile
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val aboutConfig: RegularFileProperty

        @get:InputFiles
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val cargoManifests: ConfigurableFileCollection

        @get:InputFile
        @get:Optional
        @get:PathSensitive(PathSensitivity.NONE)
        abstract val cargoAbout: RegularFileProperty

        @get:InputFile
        @get:Optional
        @get:PathSensitive(PathSensitivity.NONE)
        abstract val prebuiltNotices: RegularFileProperty

        @get:Input
        abstract val cargoAboutVersion: Property<String>

        @get:Input
        abstract val required: Property<Boolean>

        @get:OutputDirectory
        abstract val outputDir: DirectoryProperty

        init {
            outputs.upToDateWhen { cargoAbout.isPresent || prebuiltNotices.isPresent }
        }

        @TaskAction
        fun generate() {
            val noticesDir = outputDir.get().asFile.resolve("notices")
            noticesDir.deleteRecursively()
            noticesDir.mkdirs()
            val target = noticesDir.resolve(RustNotices.FILE)
            if (prebuiltNotices.isPresent) {
                prebuiltNotices.get().asFile.copyTo(target)
                return
            }
            val version = cargoAboutVersion.get()
            val install =
                "cargo-about $version (cargo install cargo-about@$version --locked --features cli), " +
                    "or -Pripdpi.prebuiltRustNoticesDir with prebuilt jniLibs"
            if (!cargoAbout.isPresent) {
                val message = "Rust third-party notices need $install."
                if (required.get()) throw GradleException(message)
                logger.warn("$message The open-source licenses screen omits Rust crates in this build.")
                return
            }
            val executable = cargoAbout.get().asFile.absolutePath
            val versionOutput = ByteArrayOutputStream()
            execOperations.exec {
                commandLine(executable, "--version")
                standardOutput = versionOutput
            }
            val installed = versionOutput.toString().trim()
            if (installed.substringAfterLast(' ') != version) {
                throw GradleException("$executable reports '$installed'; Rust third-party notices need $install.")
            }
            val rawJson = temporaryDir.resolve("cargo-about.json")
            val config = aboutConfig.get().asFile
            execOperations.exec {
                workingDir = config.parentFile
                commandLine(
                    executable,
                    "generate",
                    "--locked",
                    "--format",
                    "json",
                    "-c",
                    config.absolutePath,
                    "-o",
                    rawJson.absolutePath,
                )
            }
            target.writeText(compact(rawJson.readText()))
        }

        @Suppress("UNCHECKED_CAST")
        private fun compact(rawJson: String): String {
            val model = JsonSlurper().parseText(rawJson) as Map<String, Any?>
            val licenses =
                (model.getValue("licenses") as List<Map<String, Any?>>).filter { it["id"] != "AGPL-3.0-only" }
            val crates = sortedMapOf<String, Map<String, Any?>>()
            val crateLicenses = mutableMapOf<String, MutableList<Int>>()
            licenses.forEachIndexed { index, license ->
                (license.getValue("used_by") as List<Map<String, Any?>>).forEach { use ->
                    val crate = use.getValue("crate") as Map<String, Any?>
                    val key = "${crate["name"]}@${crate["version"]}"
                    crates[key] = crate
                    crateLicenses.getOrPut(key) { mutableListOf() } += index
                }
            }
            return JsonOutput.toJson(
                mapOf(
                    "licenses" to licenses.map { mapOf("id" to it["id"], "text" to it["text"]) },
                    "packages" to
                        crates.map { (key, crate) ->
                            mapOf(
                                "name" to crate["name"],
                                "version" to crate["version"],
                                "license" to (crate["license"] ?: ""),
                                "note" to noticeText(crate.getValue("manifest_path") as String),
                                "licenses" to crateLicenses.getValue(key),
                            )
                        },
                ),
            )
        }

        private fun noticeText(manifestPath: String): String =
            File(manifestPath)
                .parentFile
                .listFiles { file -> file.isFile && file.name.uppercase().startsWith("NOTICE") }
                .orEmpty()
                .sortedBy(File::getName)
                .joinToString("\n\n") { it.readText().trim() }
    }

abstract class CopyRustNoticesTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val notices: ConfigurableFileCollection

    @get:Input
    abstract val required: Property<Boolean>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val target = outputDir.get().asFile
        target.deleteRecursively()
        notices.files.filter(File::isDirectory).forEach { it.copyRecursively(target) }
        if (required.get() && !target.resolve("notices/${RustNotices.FILE}").isFile) {
            throw GradleException("$name: release builds need notices/${RustNotices.FILE}; install cargo-about.")
        }
    }
}

val nativeLessValidation = providers.gradleProperty("ripdpi.skipNativeBuild").orNull == "true"

val generateRustNotices =
    tasks.register<GenerateRustNoticesTask>("generateRustNotices") {
        group = "build"
        description = "Generates the Rust third-party notices asset with cargo-about."
        val rustWorkspace = rootProject.layout.projectDirectory.dir("native/rust")
        cargoLock.set(rustWorkspace.file("Cargo.lock"))
        aboutConfig.set(rustWorkspace.file("about.toml"))
        cargoManifests.from(
            fileTree(rustWorkspace) {
                include("**/Cargo.toml")
                exclude("**/target/**")
            },
        )
        val cargoHome =
            providers
                .environmentVariable("CARGO_HOME")
                .orElse(providers.systemProperty("user.home").map { "$it/.cargo" })
        val installedCargoAbout =
            providers
                .gradleProperty("ripdpi.cargoAbout")
                .orElse(cargoHome.map { "$it/bin/cargo-about" })
                .map(::File)
                .filter(File::canExecute)
        cargoAbout.fileProvider(installedCargoAbout)
        cargoAboutVersion.set(libs.versions.cargo.about)
        prebuiltNotices.fileProvider(
            providers
                .gradleProperty("ripdpi.prebuiltRustNoticesDir")
                .filter(String::isNotBlank)
                .map { File(it, RustNotices.FILE) },
        )
        val ciRequiresNotices = !nativeLessValidation
        required.set(
            providers
                .gradleProperty("ripdpi.requireRustNotices")
                .map(String::toBoolean)
                .orElse(providers.environmentVariable("CI").map { ciRequiresNotices })
                .orElse(false),
        )
        outputDir.set(layout.buildDirectory.dir("generated/rustNotices"))
    }

val runtimeAbis =
    extensions
        .getByType<LibraryExtension>()
        .defaultConfig.ndk.abiFilters
        .sorted()
        .joinToString(",")

fun verifyPrebuiltRuntime(
    taskName: String,
    property: String,
    edition: String,
) {
    val directory =
        providers
            .gradleProperty(property)
            .orNull
            ?.takeIf(String::isNotBlank)
            ?.let(::file) ?: return
    val verify =
        tasks.register<Exec>("verify${edition.replaceFirstChar { it.uppercase() }}NativeShard") {
            val script = rootProject.file("scripts/ci/native_shard.py")
            inputs.dir(directory)
            commandLine("python3", script, "verify", directory, edition)
            args(runtimeAbis.split(","))
        }
    tasks.named(taskName) { dependsOn(verify) }
}

verifyPrebuiltRuntime("buildRustNativeLibs", "ripdpi.prebuiltJniLibsDir", "extended")
verifyPrebuiltRuntime("buildPlayRustNativeLibs", "ripdpi.prebuiltPlayJniLibsDir", "standard")

extensions.configure<LibraryAndroidComponentsExtension> {
    onVariants(selector().all()) { variant ->
        if (!nativeLessValidation) {
            val archive = variant.artifacts.get(SingleArtifact.AAR)
            val edition = variant.productFlavors.toMap().getValue("runtimeEdition")
            val build = requireNotNull(variant.buildType)
            val contract =
                tasks.register<Exec>(variant.computeTaskName("write", "NativeContract")) {
                    val sdk = rootProject.file("external/android-libraries")
                    val script = sdk.resolve("scripts/native/runtime_archive.py")
                    val crates = rootProject.file("native/rust/crates")
                    val assets = crates.resolve("dpi/ripdpi-strategy-config/assets")
                    inputs.file(archive)
                    inputs.files(script, sdk.resolve("gradle.properties"))
                    inputs.files(rootProject.file("gradle/library-sources.json"))
                    inputs.dir(sdk.resolve("core/engine/src/main"))
                    inputs.file(rootProject.file(".github/scripts/check-jni-symbols.sh"))
                    inputs.files(fileTree(crates.resolve("android")) { include("*/jni-symbols.baseline") })
                    inputs.file(assets.resolve("$edition/lua/lua-manifest.json"))
                    inputs.property("abis", runtimeAbis)
                    outputs.file(archive.map { it.asFile.resolveSibling(it.asFile.name + ".json") })
                    commandLine(
                        "python3",
                        script,
                        archive.get().asFile,
                        edition,
                        build,
                        runtimeAbis,
                        "--producer",
                        rootProject.rootDir,
                    )
                }
            val assemble = "assemble${variant.name.replaceFirstChar { it.uppercase() }}"
            tasks.matching { it.name == assemble }.configureEach {
                dependsOn(contract)
            }
        }
        val copyRustNotices =
            tasks.register<CopyRustNoticesTask>(variant.computeTaskName("copy", "RustNotices")) {
                notices.from(generateRustNotices.flatMap(GenerateRustNoticesTask::outputDir))
                required.set(variant.buildType == "release" && !nativeLessValidation)
            }
        variant.sources.assets?.addGeneratedSourceDirectory(copyRustNotices, CopyRustNoticesTask::outputDir)
    }
}
