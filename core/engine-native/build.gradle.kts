import com.android.build.api.dsl.LibraryExtension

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
