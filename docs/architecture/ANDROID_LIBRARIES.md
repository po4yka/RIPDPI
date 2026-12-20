# Build the Android engine libraries outside the application

## Inputs

Use a new directory and one source revision for the libraries and their native archives.
The producer builds `:core:engine-native` from Rust and the pinned helper sources.
It includes the JNI libraries, edition assets and Rust notices in each AAR.
Keep the commit and the checksums of the AARs with your build inputs.
Do not commit the AARs, local SDK paths, signing keys or Gradle caches.

In the application checkout, install the toolchain and native prerequisites from the
contributor setup guide. Use the pinned cargo-about version from `gradle/libs.versions.toml`.
Run these commands at the root of a clean checkout on an ARM64 host.

```sh
out=$(mktemp -d)
bash scripts/export-android-libraries.sh "$out/libraries"
./gradlew :core:engine-native:assembleStandardDebug :core:engine-native:assembleExtendedDebug \
  -Pripdpi.requireRustNotices=true -Pripdpi.nativeAbisOverride=arm64-v8a
archives="$PWD/core/engine-native/build/outputs/aar"
```

The exporter reads tracked files at HEAD. An optional second argument selects a Git revision.
It includes the four data libraries, engine API, Kotlin engine, GeoSite schema, contract fixtures,
build plugins, quality rules and Xray build inputs. It omits the app and the Rust source tree.
Keep the module paths in this directory when you move it into its own repository.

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
