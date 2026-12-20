plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.jvm) apply false
}

android {
    namespace = "com.poyka.example"
    packaging.jniLibs.useLegacyPackaging = true
    compileSdk = providers.gradleProperty("ripdpi.compileSdk").get().toInt()
    compileSdkMinor = providers.gradleProperty("ripdpi.compileSdkMinor").get().toInt()
    defaultConfig {
        ndk.abiFilters += "arm64-v8a"
        minSdk = providers.gradleProperty("ripdpi.minSdk").get().toInt()
    }
    flavorDimensions += "runtimeEdition"
    productFlavors {
        create("standard") { dimension = "runtimeEdition" }
        create("extended") { dimension = "runtimeEdition" }
    }
}

dependencies {
    implementation("com.poyka.ripdpi:engine")
}
