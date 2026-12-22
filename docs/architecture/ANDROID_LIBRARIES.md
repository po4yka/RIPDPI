# Build the Android engine libraries outside the application

## Inputs

Use the library revision pinned by the application that produces the native archives.
The producer builds `:core:engine-native` from Rust and the pinned helper sources.
It includes the JNI libraries, edition assets and Rust notices in each AAR.
Keep the commit and the checksums of the AARs with your build inputs.
Do not commit the AARs, local SDK paths, signing keys or Gradle caches.

In the application checkout, install the toolchain and native prerequisites from the
contributor setup guide. Use the pinned cargo-about version from `gradle/libs.versions.toml`.
Run these commands at the root of a clean checkout on an ARM64 host.

```sh
out=$(mktemp -d)
python3 scripts/ci/library_sources.py checkout android "$out/libraries"
./gradlew :core:engine-native:assembleStandardDebug :core:engine-native:assembleExtendedDebug \
  -Pripdpi.requireRustNotices=true -Pripdpi.nativeAbisOverride=arm64-v8a
archives="$PWD/core/engine-native/build/outputs/aar"
```

The command verifies the source trees and extracts the pinned upstream commit.
It includes the sample consumer and standalone build files.

## Update a library

The application uses two Git submodules. Cargo resolves the portable runtime from
[`native/rust/network`](https://github.com/po4yka/ripdpi-network).
Gradle reads the engine, its API, the shared engine models and four data modules from
[`external/android-libraries`](https://github.com/po4yka/ripdpi-android-libraries).
Gradle project names stay the same. The application builds `:core:engine-native`.

Run `just setup` after cloning or switching to a revision with different dependencies.
The first setup needs Git access to both repositories. GitHub source archives omit
submodules. Use a Git clone for builds. After setup, local checks use the pinned
sources without fetching them again.

Make source changes in the library repository. Set its version in `Cargo.toml`
or `gradle.properties` and tag the release on its main branch as `vX.Y.Z`.
Update one library at a time. Supply its version without the leading `v`.
Review and commit each update before you start the next one. Both commands
require a clean `gradle/library-sources.json` file.

```sh
python3 scripts/ci/library_sources.py update network "$network_version"
python3 scripts/ci/library_sources.py check --remote
git diff --cached --submodule=short
```

After you commit the network update, you can update the Android library.

```sh
python3 scripts/ci/library_sources.py update android "$android_version"
python3 scripts/ci/library_sources.py check --remote
git diff --cached --submodule=short
```

The update checks the tag, its commit on upstream main and the version in the
library manifest. It stages the Git submodule and
[`gradle/library-sources.json`](../../gradle/library-sources.json) together.
For a network update, start with clean Cargo manifests and lock files. The
command updates shared workspace dependencies and local patches, resolves the
application and fuzz workspaces offline, and checks each locked graph. It stages
both sets of Cargo files with the pin. A failure restores the previous files and
checkout. Cache any new registry dependencies before the update.

For a separate Cargo client, supply the checked-out network release and the
client workspace root. The command updates paths to network crates in
`[workspace.dependencies]` and applies the required patches. It keeps the
client's versions and features. Review the manifest and lock file before commit.

```sh
python3 scripts/ci/sync_cargo_consumer.py native/rust/network "$client"
```

The local hook checks both working trees and the index. CI also verifies each
version against its upstream tag.

## Consumer

Set `ANDROID_HOME` and use JDK 21. Supply an absolute path in `ripdpi.nativeAarDir`.
The local Ivy repository resolves only `com.poyka.ripdpi:engine-native`.
Its file names are `engine-native-<edition>-<buildType>.aar`. The edition is
`standard` or `extended`. The build type is `debug` or `release`.
Keep each archive with the `.aar.json` file that the producer writes next to it.
Set `ripdpi.nativeAbisOverride` to the ABIs that the application needs.
Before packaging, Gradle checks the engine version, Kotlin JNI sources, edition,
build type, native libraries, CPU architectures and SHA-256 digest. The manifest
also records the network commit. Obtain both files from a trusted build.
The application checkout uses the Gradle project directly.

The sample in `consumer` is a separate Gradle build. It uses `includeBuild` and depends
on `com.poyka.ripdpi:engine`. For an API-only client use `com.poyka.ripdpi:engine-api`.
An application must select a matching `runtimeEdition`, restrict ABIs to those in the
archive and set `packaging.jniLibs.useLegacyPackaging = true` so the system extracts
executable helpers into `nativeLibraryDir`.

For a local debug check without Xray, run the following from the application checkout.

```sh
"$out/libraries/gradlew" -p "$out/libraries/consumer" assembleStandardDebug assembleExtendedDebug \
  -Pripdpi.nativeAarDir="$archives" -Pripdpi.nativeAbisOverride=arm64-v8a -Pripdpi.requireLibXray=false
python3 scripts/ci/check_android_consumer.py "$out/libraries/consumer/build/outputs/apk" arm64-v8a
```

The sample instrumentation test starts the native proxy, waits for readiness,
checks a SOCKS5 greeting on loopback and stops the proxy. It repeats the test
on the same port and engine instance. Application CI runs this test on API 35.
The debug check uses the Xray stub if no verified AAR is present.
CI supplies the verified Xray directory through `ripdpi.prebuiltXrayAarDir` and checks
the Go library and notices with `--require-xray`. Release builds require verified
Xray artifacts for all supported ABIs. Gradle verifies the release manifest before packaging.

From the exported library root, run the library and build plugin tests.

```sh
./gradlew :build-logic:convention:test testDebugUnitTest testStandardDebugUnitTest testExtendedDebugUnitTest \
  -Pripdpi.nativeAarDir="$archives" -Pripdpi.nativeAbisOverride=arm64-v8a -Pripdpi.requireLibXray=false
```
