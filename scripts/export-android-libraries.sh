#!/usr/bin/env bash
set -euo pipefail

destination=${1:?usage: export-android-libraries.sh NEW_DIRECTORY [REVISION]}
root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel)
revision=$(git -C "$root" rev-parse --verify --end-of-options "${2:-HEAD}^{tree}")
mkdir -- "$destination"
git -C "$root" archive "$revision" -- \
    docs/architecture/ANDROID_LIBRARIES.md .editorconfig .gitignore LICENSE LICENSES gradle gradlew gradlew.bat gradle.properties \
    build-logic/settings.gradle.kts build-logic/convention/build.gradle.kts \
    build-logic/convention/src/main/kotlin/ripdpi.android.{coverage,detekt,hilt,jacoco,ktlint,library,lint,native,protobuf,quality,serialization}.gradle.kts \
    build-logic/convention/src/main/kotlin/{KspExecutionLock,NativeBuildPolicy,RipDpiRobolectric,RobolectricNativeResources}.kt \
    build-logic/convention/src/test/kotlin/{NativeBuildPolicy,RobolectricNativeResources}Test.kt \
    config/detekt quality/detekt-rules lint.xml contract-fixtures \
    core/engine core/engine-api core/data/{model,catalog,runtime-state,settings} \
    native/rust/crates/runtime/ripdpi-geo/proto native/xray/patches \
    scripts/native/{build-libxray.sh,verify-libxray-artifacts.sh,libxray_artifacts.py} \
    scripts/native/{prepare-libxray.py,test-libxray-protection.py} scripts/tests/libxray \
    | tar -x -C "$destination"
cd -- "$destination"
mv docs/architecture/ANDROID_LIBRARIES.md README.md
rmdir docs/architecture docs
mv gradle/android-libraries/{settings,build}.gradle.kts .
mv gradle/android-libraries/native-archives.settings.gradle.kts gradle/
mv gradle/android-libraries/consumer .
printf "\n/native/aar/\n" >> .gitignore
cp gradle.properties consumer/
mkdir consumer/gradle
cp gradle/{gradle-daemon-jvm.properties,libs.versions.toml,*.settings.gradle.kts} consumer/gradle/
rmdir gradle/android-libraries
