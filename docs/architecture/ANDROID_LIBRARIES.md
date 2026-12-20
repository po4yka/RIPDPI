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

Use [ripdpi-network](https://github.com/po4yka/ripdpi-network) for `native/rust/network`.
Use [ripdpi-android-libraries](https://github.com/po4yka/ripdpi-android-libraries) for
`core/engine`, `core/engine-api` and the four data modules `catalog`, `model`, `runtime-state`
and `settings`. Change these files upstream. Each project sets its own version in
`Cargo.toml` or `gradle.properties`. Increment it there for a release.

The application keeps the source trees in Git so that a source archive builds offline
with cached dependencies. The application owns the native AAR producer and the
application build configuration. It pins the version, commit and Git tree IDs in
[`gradle/library-sources.json`](../../gradle/library-sources.json).
Use the full commit SHA from the upstream main branch. Run the update for the
library that changed, then review the staged diff.

```sh
python3 scripts/ci/library_sources.py update network "$network_sha"
python3 scripts/ci/library_sources.py update android "$android_sha"
python3 scripts/ci/library_sources.py check --remote
git diff --cached --stat
```

Commit the source change and its pin together. Update the application and fuzz
Cargo lock files if the network packages change. The local hook checks the index
and working files offline. CI also checks the version and trees against GitHub.

## Consumer

Set `ANDROID_HOME` and use JDK 21. Supply an absolute path in `ripdpi.nativeAarDir`.
The local Ivy repository resolves only `com.poyka.ripdpi:engine-native`.
Its file names are `engine-native-<edition>-<buildType>.aar`. The edition is
`standard` or `extended`. The build type is `debug` or `release`.
Gradle resolves the matching archive at runtime. The application checkout uses
the Gradle project directly.

The sample in `consumer` is a separate Gradle build. It uses `includeBuild` and depends
on `com.poyka.ripdpi:engine`. For an API-only client use `com.poyka.ripdpi:engine-api`.
An application must select a matching `runtimeEdition`, restrict ABIs to those in the
archive and set `packaging.jniLibs.useLegacyPackaging = true` so the system extracts
executable helpers into `nativeLibraryDir`.

For a local debug check without Xray, run the following from the application checkout.

```sh
"$out/libraries/gradlew" -p "$out/libraries/consumer" assembleStandardDebug assembleExtendedDebug \
  -Pripdpi.nativeAarDir="$archives" -Pripdpi.requireLibXray=false
python3 scripts/ci/check_android_consumer.py "$out/libraries/consumer/build/outputs/apk" arm64-v8a
```

The sample compiles the public proxy API and packages the runtime. It does not start a service.
The debug check uses the Xray stub if no verified AAR is present.
CI supplies the verified Xray directory through `ripdpi.prebuiltXrayAarDir` and checks
the Go library and notices with `--require-xray`. Release builds require verified
Xray artifacts for all supported ABIs. Gradle selects the release file by name. Compare its SHA-256 digest with the producer record before use.

From the exported library root, run the library and build plugin tests.

```sh
./gradlew :build-logic:convention:test testDebugUnitTest testStandardDebugUnitTest testExtendedDebugUnitTest \
  -Pripdpi.nativeAarDir="$archives" -Pripdpi.requireLibXray=false
```
