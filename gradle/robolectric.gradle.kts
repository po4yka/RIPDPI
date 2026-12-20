val versionCatalog = extensions.getByType<VersionCatalogsExtension>().named("libs")
val robolectricSdkConfigurations =
    versionCatalog.versionAliases.filter { it.startsWith("robolectric.sdk.") }.map { alias ->
        val version = versionCatalog.findVersion(alias).orElseThrow().requiredVersion
        val sdk = dependencies.create("org.robolectric:android-all-instrumented:$version")
        configurations.detachedConfiguration(sdk).apply { isTransitive = false }
    }
check(robolectricSdkConfigurations.isNotEmpty()) { "No Robolectric SDK versions in the version catalog" }
tasks.register<Sync>("prepareRobolectricSdks") {
    from(robolectricSdkConfigurations)
    into(layout.buildDirectory.dir("robolectric-sdks"))
}
